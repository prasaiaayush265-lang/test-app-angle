package com.example.domain

import android.graphics.Bitmap
import android.util.Log
import com.example.data.AiTrackingProfile
import com.example.data.MAX_TRACKED_OBJECTS
import com.example.data.MatchedPoint
import com.example.data.ObjectRole
import com.example.data.TargetRange
import com.example.data.TrackedObjectEntry
import com.example.data.VisualMatchState
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt

private const val TAG = "AiTrackingEngine"
private const val PRIMARY_TIMEOUT_MS = 90_000L
private const val FALLBACK_TIMEOUT_MS = 120_000L

private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
    "unavailable",
    "overloaded",
    "high demand",
    "resource exhausted",
    "resource_exhausted",
    "quota",
    "rate limit",
    "too many requests",
    "deadline exceeded",
)

data class FileTrainingDetection(
    val frameIndex: Int,
    val headXNorm: Float,
    val headYNorm: Float,
    val bodyXNorm: Float,
    val bodyYNorm: Float,
    val blockXNorm: Float? = null,
    val blockYNorm: Float? = null,
    val boxSizeNorm: Float,
    val activityLabel: String,
    val confidence: Float
)

data class FileTrainingResult(
    val charactersSummary: String,
    val headSitAndLandAnalysis: String,
    val shootAndTriggerAnalysis: String,
    val engineProcessingModel: String,
    val learnedTrackPrompt: String,
    val learnedBlockPrompt: String,
    val skinInvariantCues: String,
    val recommendedSwipeMode: String,
    val headAboveBodyOffsetRatio: Float,
    val detections: List<FileTrainingDetection>
)

object AiTrackingEngine {

    private val profileSchema = Schema.obj(
        properties = mapOf(
            "trackSummary" to Schema.string(description = "Semantic description of aim targets across short, mid, long, and zoomed scope ranges regardless of skin/color"),
            "blockSummary" to Schema.string(description = "Semantic description of all objects/regions to block all time"),
            "skinInvariantCues" to Schema.string(description = "Shape, silhouette, and scope-invariant proportions that bypass skin or zoom changes"),
            "recommendedSwipeMode" to Schema.enumeration(
                values = listOf("DIRECT_HEAD", "LONG_SWIPE", "START_TO_END"),
                description = "Recommended drag swipe style"
            ),
            "headAboveBodyOffsetRatio" to Schema.double(description = "Estimated vertical screen height ratio (0.04 to 0.30) from body center to head center")
        )
    )

    private val multiPointSchema = Schema.obj(
        properties = mapOf(
            "label" to Schema.string(description = "Matched object label"),
            "xNorm" to Schema.double(description = "Normalized 0..1000 X center"),
            "yNorm" to Schema.double(description = "Normalized 0..1000 Y center"),
            "confidence" to Schema.double(description = "Confidence 0.0..1.0")
        )
    )

    private val screenLocateSchema = Schema.obj(
        properties = mapOf(
            "found" to Schema.boolean(description = "Whether at least one requested target object was found on the screen"),
            "detectedRange" to Schema.enumeration(
                values = listOf("SHORT_RANGE", "MID_RANGE", "LONG_RANGE", "SCOPED_ZOOM"),
                description = "Detected camera range or zoom scope state on screen"
            ),
            "startXNorm" to Schema.double(description = "Normalized 0..1000 X center of primary Start/Body origin"),
            "startYNorm" to Schema.double(description = "Normalized 0..1000 Y center of primary Start/Body origin"),
            "endXNorm" to Schema.double(description = "Normalized 0..1000 X center of primary End/Head target to aim at"),
            "endYNorm" to Schema.double(description = "Normalized 0..1000 Y center of primary End/Head target to aim at"),
            "blockedXNorm" to Schema.double(description = "Normalized 0..1000 X center of primary blocked object if visible", nullable = true),
            "blockedYNorm" to Schema.double(description = "Normalized 0..1000 Y center of primary blocked object if visible", nullable = true),
            "aimTargets" to Schema.array(
                items = multiPointSchema,
                description = "Up to 80 detected unblocked aim targets on screen",
                nullable = true
            ),
            "blockedZones" to Schema.array(
                items = multiPointSchema,
                description = "Detected blocked targets or HUD/leg zones to avoid all time",
                nullable = true
            ),
            "confidence" to Schema.double(description = "Detection confidence 0.0 to 1.0"),
            "note" to Schema.string(description = "Brief explanation of range/scope, locked aim target, and blocked zones")
        ),
        optionalProperties = listOf("blockedXNorm", "blockedYNorm", "aimTargets", "blockedZones")
    )

    private val fileDetectionSchema = Schema.obj(
        properties = mapOf(
            "frameIndex" to Schema.integer(description = "0-based index of the attached extracted frame where this character appears"),
            "headXNorm" to Schema.double(description = "Normalized 0..1000 X center where Head sits/lands"),
            "headYNorm" to Schema.double(description = "Normalized 0..1000 Y center where Head sits/lands"),
            "bodyXNorm" to Schema.double(description = "Normalized 0..1000 X center of character Body/Torso"),
            "bodyYNorm" to Schema.double(description = "Normalized 0..1000 Y center of character Body/Torso"),
            "blockXNorm" to Schema.double(description = "Optional normalized 0..1000 X of leg/HUD/side region to block", nullable = true),
            "blockYNorm" to Schema.double(description = "Optional normalized 0..1000 Y of leg/HUD/side region to block", nullable = true),
            "boxSizeNorm" to Schema.double(description = "Normalized crop box size (45..240 out of 1000) covering Head/Body patch"),
            "activityLabel" to Schema.string(description = "Pose/activity e.g. jumping, landing, crouching, shooting, running, standing"),
            "confidence" to Schema.double(description = "Detection confidence 0.0..1.0")
        ),
        optionalProperties = listOf("blockXNorm", "blockYNorm")
    )

    private val fileTrainingSchema = Schema.obj(
        properties = mapOf(
            "charactersSummary" to Schema.string(description = "Summary of characters, blocks, animations, and assets learned"),
            "headSitAndLandAnalysis" to Schema.string(description = "Exact analysis of where character Head sits (standing/crouching/scoped) and where Head lands (jump apex, landing, recovery)"),
            "shootAndTriggerAnalysis" to Schema.string(description = "Exact analysis of where shoot/fire happens, trigger/reticle origin, and fire-to-head pull timing"),
            "engineProcessingModel" to Schema.string(description = "How the target app/game engine processes hitboxes, bone/head offsets, camera pitch, and drag movement"),
            "learnedTrackPrompt" to Schema.string(description = "Updated tracking directive optimized for this package's engine, head sit/land poses, and ranges"),
            "learnedBlockPrompt" to Schema.string(description = "Updated block directive excluding chest, body, legs, and aside regions"),
            "skinInvariantCues" to Schema.string(description = "Pose, bone, and silhouette cues that identify Heads and Bodies regardless of skin or outfit"),
            "recommendedSwipeMode" to Schema.enumeration(
                values = listOf("DIRECT_HEAD", "LONG_SWIPE", "START_TO_END"),
                description = "Recommended drag swipe style"
            ),
            "headAboveBodyOffsetRatio" to Schema.double(description = "Estimated vertical screen ratio (0.04 to 0.30) between Body and Head"),
            "detections" to Schema.array(
                items = fileDetectionSchema,
                description = "Detected moving/jumping/landing/crouching/shooting character Heads, Bodies, and Block zones in extracted frames"
            )
        )
    )

    private fun buildModel(
        modelName: String,
        level: ThinkingLevel,
        schema: Schema,
        maxTokens: Int = 4096
    ): GenerativeModel = Firebase.ai.generativeModel(
        modelName = modelName,
        generationConfig = generationConfig {
            responseMimeType = "application/json"
            responseSchema = schema
            maxOutputTokens = maxTokens
            thinkingConfig = thinkingConfig {
                thinkingLevel = level
            }
        }
    )

    private val primaryProfileModel by lazy {
        buildModel("gemini-4-hydrogen", ThinkingLevel.LOW, profileSchema, 4096)
    }

    private val fallbackProfileModel by lazy {
        buildModel("gemini-3.5-flash-lite", ThinkingLevel.MINIMAL, profileSchema, 4096)
    }

    // Real-time continuous live screen scanning uses ultra-fast Flash-Lite MINIMAL first
    // with automatic fallback to gemini-4-hydrogen LOW and 8192 output tokens for multi-object lists.
    private val primaryLiveLocateModel by lazy {
        buildModel("gemini-3.5-flash-lite", ThinkingLevel.MINIMAL, screenLocateSchema, 8192)
    }

    private val fallbackLiveLocateModel by lazy {
        buildModel("gemini-4-hydrogen", ThinkingLevel.LOW, screenLocateSchema, 8192)
    }

    private val primaryFileTrainModel by lazy {
        buildModel("gemini-4-hydrogen", ThinkingLevel.LOW, fileTrainingSchema, 8192)
    }

    private val fallbackFileTrainModel by lazy {
        buildModel("gemini-3.5-flash-lite", ThinkingLevel.MINIMAL, fileTrainingSchema, 8192)
    }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) return true
        if (e is ServerException) {
            val message = e.message.orEmpty().lowercase()
            if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
                return false
            }
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { phrase -> phrase in message }
        }
        return false
    }

    private suspend fun <T> runWithFallback(
        primary: GenerativeModel,
        fallback: GenerativeModel,
        primaryTimeoutMs: Long = PRIMARY_TIMEOUT_MS,
        fallbackTimeoutMs: Long = FALLBACK_TIMEOUT_MS,
        block: suspend (GenerativeModel) -> T
    ): T {
        try {
            return withTimeout(primaryTimeoutMs) { block(primary) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model timed out after ${primaryTimeoutMs}ms; falling back", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) throw e
            Log.w(TAG, "Primary model hit transient error; falling back", e)
        }
        return withTimeout(fallbackTimeoutMs) { block(fallback) }
    }

    suspend fun analyzePhotoAndPrompt(
        startPhoto: Bitmap?,
        endPhoto: Bitmap?,
        blockPhoto: Bitmap?,
        trackPrompt: String,
        blockPrompt: String,
        swipePrompt: String,
        customAiDirective: String = "",
        objectBank: List<TrackedObjectEntry> = emptyList(),
        onStreamText: (String) -> Unit = {}
    ): AiTrackingProfile {
        val enabledBank = objectBank.filter { it.enabled }.take(MAX_TRACKED_OBJECTS)
        val bankManifest = if (enabledBank.isNotEmpty()) {
            enabledBank.joinToString("; ") { obj ->
                "${obj.label} [${obj.role.name}/${obj.range.name}${if (obj.customRule.isNotBlank()) ": ${obj.customRule}" else ""}]"
            }
        } else {
            "Single Start/End template pair"
        }

        val promptContent = content {
            text(
                """
                You are calibrating an all-range, scope-aware visual target tracker (supports short/close range, mid range, long range, zoomed 2x/4x/6x/8x scopes, and up to 80 objects at once).
                Targets may change skins, outfits, or colors, and may shrink at long range or grow huge inside zoomed scopes.
                ALWAYS-ON CUSTOM AI DIRECTIVE: $customAiDirective
                User Track Prompt: $trackPrompt
                User Block Prompt (ALWAYS BLOCK): $blockPrompt
                User Drag/Swipe Rule: $swipePrompt
                Registered Objects (${enabledBank.size}): $bankManifest
                Analyze the reference photos and rules, then return the structured tracking profile JSON.
                """.trimIndent()
            )
            startPhoto?.let {
                text("Reference 1 (Drag Start / Body part):")
                image(downscaleForPayload(it, 512))
            }
            endPhoto?.let {
                text("Reference 2 (Drag End / Head target part):")
                image(downscaleForPayload(it, 512))
            }
            blockPhoto?.let {
                text("Reference 3 (Blocked / Ignore ALWAYS):")
                image(downscaleForPayload(it, 512))
            }
        }

        val jsonText = runWithFallback(primaryProfileModel, fallbackProfileModel) { model ->
            val sb = StringBuilder()
            model.generateContentStream(promptContent).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    sb.append(delta)
                    onStreamText(sb.toString())
                }
            }
            sb.toString()
        }

        val obj = JSONObject(jsonText)
        return AiTrackingProfile(
            trackSummary = obj.getString("trackSummary"),
            blockSummary = obj.getString("blockSummary"),
            skinInvariantCues = obj.getString("skinInvariantCues"),
            recommendedSwipeMode = obj.optString("recommendedSwipeMode", "DIRECT_HEAD"),
            headAboveBodyOffsetRatio = obj.optDouble("headAboveBodyOffsetRatio", 0.14).toFloat().coerceIn(0.04f, 0.30f)
        )
    }

    suspend fun trainFromExtractedFiles(
        bundles: List<ExtractedTrainingBundle>,
        userFocusHint: String,
        targetPackage: String,
        existingTrackPrompt: String,
        existingBlockPrompt: String,
        onStreamText: (String) -> Unit = {}
    ): FileTrainingResult {
        val allFrames = bundles.flatMap { it.frames }
        val fileManifest = bundles.joinToString("\n") { b ->
            val zipNote = if (b.zipManifestCount > 0) ", ZIP=${b.zipManifestCount} entries" else ""
            "- ${b.fileName} (${FileTrainingProcessor.formatFileSize(b.sizeBytes)}, ${b.frames.size} frames$zipNote" +
                if (b.textNotes.isNotBlank()) ", ${b.textNotes.length} code/text chars)" else ")"
        }
        val combinedTextNotes = bundles
            .filter { it.textNotes.isNotBlank() }
            .joinToString("\n\n") { "--- ${it.fileName} ---\n${it.textNotes}" }
            .take(28_000)

        val pkgLabel = targetPackage.ifBlank { "All Active Packages" }

        val promptContent = content {
            text(
                """
                You are self-training a continuous character Head & Body tracker for target package "$pkgLabel" from user-supplied files (up to 1 GB each: gameplay videos, ZIP source/asset archives, pasted code, PDFs, or screenshots).
                Search EVERY attached frame (${if (allFrames.isNotEmpty()) "0-based frameIndex from 0 to ${allFrames.size - 1}" else "no image frames attached — set detections=[] and analyze code/text notes deeply"}) AND every extracted code/config/engine block for:
                1. HEAD SIT & LAND BLOCKS: Where the character's Head sits (standing, crouching, prone, scoped) AND where the Head lands (jump arc, landing recovery, bounce) relative to Body/Torso.
                2. SHOOT / FIRE EVENTS: Where shoot/fire happens, trigger/reticle placement, and how aim responds during fire.
                3. ENGINE PROCESSING MODEL: How the engine processes hitboxes, bone/head offsets, camera drag/pitch sensitivity, velocity, and coordinate transforms.
                4. BLOCK REGIONS: Chest/body/legs/aside zones that must ALWAYS be blocked so aim locks only on Head.
                For visible characters in frames, emit normalized 0..1000 headXNorm/headYNorm, bodyXNorm/bodyYNorm, and optional blockXNorm/blockYNorm.
                Synthesize upgraded rules tailored to package "$pkgLabel" so live 60/120 FPS tracking applies what you learned immediately.
                User focus hint: ${userFocusHint.ifBlank { "Find Head sit/landing zones, shoot trigger logic, block areas, and how the engine processes them" }}
                Current Track rule: $existingTrackPrompt
                Current Block rule: $existingBlockPrompt
                Inputs (${bundles.size}):
                $fileManifest
                """.trimIndent()
            )
            if (combinedTextNotes.isNotBlank()) {
                text("Extracted source code / ZIP contents / engine notes:\n$combinedTextNotes")
            }
            allFrames.forEachIndexed { idx, frame ->
                text("Frame $idx:")
                image(downscaleForPayload(frame, 800))
            }
        }

        val jsonText = runWithFallback(
            primary = primaryFileTrainModel,
            fallback = fallbackFileTrainModel,
            primaryTimeoutMs = 55_000L,
            fallbackTimeoutMs = 70_000L
        ) { model ->
            val sb = StringBuilder()
            model.generateContentStream(promptContent).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    sb.append(delta)
                    onStreamText(sb.toString())
                }
            }
            sb.toString()
        }

        if (jsonText.isBlank()) {
            throw IllegalStateException("AI returned an empty training response.")
        }
        return parseFileTrainingResult(jsonText, allFrames.size)
    }

    fun parseFileTrainingResult(jsonText: String, frameCount: Int): FileTrainingResult {
        val obj = JSONObject(jsonText)
        val detections = mutableListOf<FileTrainingDetection>()
        val arr = obj.optJSONArray("detections")
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val frameIdx = item.optInt("frameIndex", 0)
                if (frameCount > 0 && frameIdx !in 0 until frameCount) continue
                val hx = (item.optDouble("headXNorm", -1.0).toFloat() / 1000f)
                val hy = (item.optDouble("headYNorm", -1.0).toFloat() / 1000f)
                val bx = (item.optDouble("bodyXNorm", -1.0).toFloat() / 1000f)
                val by = (item.optDouble("bodyYNorm", -1.0).toFloat() / 1000f)
                val rawBlkX = if (!item.isNull("blockXNorm")) (item.optDouble("blockXNorm", -1.0).toFloat() / 1000f) else -1f
                val rawBlkY = if (!item.isNull("blockYNorm")) (item.optDouble("blockYNorm", -1.0).toFloat() / 1000f) else -1f
                if (hx in 0.01f..0.99f && hy in 0.01f..0.99f) {
                    val safeBx = if (bx in 0.01f..0.99f) bx else hx
                    val safeBy = if (by in 0.01f..0.99f) by else (hy + 0.12f).coerceAtMost(0.98f)
                    val box = (item.optDouble("boxSizeNorm", 95.0).toFloat() / 1000f).coerceIn(0.045f, 0.28f)
                    detections.add(
                        FileTrainingDetection(
                            frameIndex = frameIdx,
                            headXNorm = hx,
                            headYNorm = hy,
                            bodyXNorm = safeBx,
                            bodyYNorm = safeBy,
                            blockXNorm = rawBlkX.takeIf { it in 0.01f..0.99f },
                            blockYNorm = rawBlkY.takeIf { it in 0.01f..0.99f },
                            boxSizeNorm = box,
                            activityLabel = item.optString("activityLabel", "moving").ifBlank { "moving" },
                            confidence = item.optDouble("confidence", 0.85).toFloat().coerceIn(0f, 1f)
                        )
                    )
                }
            }
        }
        return FileTrainingResult(
            charactersSummary = obj.optString("charactersSummary", "Trained character Heads, Bodies & engine logic."),
            headSitAndLandAnalysis = obj.optString("headSitAndLandAnalysis", ""),
            shootAndTriggerAnalysis = obj.optString("shootAndTriggerAnalysis", ""),
            engineProcessingModel = obj.optString("engineProcessingModel", ""),
            learnedTrackPrompt = obj.optString("learnedTrackPrompt", ""),
            learnedBlockPrompt = obj.optString("learnedBlockPrompt", ""),
            skinInvariantCues = obj.optString("skinInvariantCues", ""),
            recommendedSwipeMode = obj.optString("recommendedSwipeMode", "DIRECT_HEAD"),
            headAboveBodyOffsetRatio = obj.optDouble("headAboveBodyOffsetRatio", 0.14).toFloat().coerceIn(0.04f, 0.30f),
            detections = detections
        )
    }

    suspend fun locateTargetsOnWholeScreen(
        screenFrame: Bitmap,
        startReference: Bitmap?,
        endReference: Bitmap?,
        trackPrompt: String,
        blockPrompt: String,
        customAiDirective: String,
        activeRange: TargetRange,
        autoScopeZoomAdapt: Boolean,
        objectBank: List<TrackedObjectEntry>,
        objectBitmaps: Map<String, Bitmap>,
        enforceEndAboveStart: Boolean,
        blockBodyAndLegsAlways: Boolean = true,
        blockAllRegionsAsideTarget: Boolean = true,
        nearMeRadiusPx: Float
    ): VisualMatchState {
        val origW = screenFrame.width
        val origH = screenFrame.height
        // High-resolution payload so moving, jumping, and crouching character heads stay sharp even in landscape
        val payloadMaxDim = when (activeRange) {
            TargetRange.LONG_RANGE, TargetRange.SCOPED_ZOOM, TargetRange.ALL_RANGES -> 960
            else -> 800
        }
        val compactScreen = downscaleForPayload(screenFrame, payloadMaxDim)

        val enabledBank = objectBank.filter { it.enabled }.take(MAX_TRACKED_OBJECTS)
        val aimBankSummary = enabledBank
            .filter { it.role != ObjectRole.BLOCK }
            .joinToString(" | ") { o ->
                "${o.label}(${o.range.name}${if (o.customRule.isNotBlank()) ":${o.customRule}" else ""})"
            }
            .take(1800)
        val blockBankSummary = enabledBank
            .filter { it.role == ObjectRole.BLOCK }
            .joinToString(" | ") { o ->
                "${o.label}${if (o.customRule.isNotBlank()) "(${o.customRule})" else ""}"
            }
            .take(1000)

        val promptContent = content {
            text(
                """
                AGGRESSIVE UNCOMPROMISING CONTINUOUS HEAD LOCK & NATIVE MULTI-OBJECT TRACKING:
                Continuously and aggressively lock onto enemy heads with 100% force and zero fallback, regardless of user position, enemy position, distance, angle, or movement.
                Using learned memory from files, ZIPs, and custom directives, instantly track ALL enemies on screen (up to 80 concurrent targets, moving, jumping, or stationary/camping/prone/non-moving).
                CRITICAL SCOPED ZOOM & GUN VIEW SUPPORT: Instantly acquire and lock onto magnified enemy heads inside scope lenses, gun sights, and reticles during SCOPED_ZOOM mode.
                ALWAYS MOVE CROSSHAIR TO HEAD: Instantly target the exact Head center (top/face/helmet) in endXNorm/endYNorm with zero delay or fallback, ignoring body/torso pull.
                ALWAYS-ON CUSTOM AI RULE: $customAiDirective
                TRACK & AIM RULES: $trackPrompt
                BLOCK ALL TIME (NEVER AIM HERE): $blockPrompt
                Strict Body+Leg Block=$blockBodyAndLegsAlways | Block All Regions Aside Target=$blockAllRegionsAsideTarget | HeadAboveBody=$enforceEndAboveStart
                CRITICAL: Strictly block Body, Chest, Torso, Legs, Feet, and surrounding clutter aside from the exact Head target.
                Active Range Mode: ${activeRange.name} (AutoScopeAdapt=$autoScopeZoomAdapt)
                Multi-Object Aim Bank (${enabledBank.count { it.role != ObjectRole.BLOCK }} active): $aimBankSummary
                Multi-Object Block Bank (${enabledBank.count { it.role == ObjectRole.BLOCK }} active): $blockBankSummary
                """.trimIndent()
            )
            startReference?.let {
                text("Start/Body Ref:")
                image(downscaleForPayload(it, 128))
            }
            endReference?.let {
                text("End/Head Ref:")
                image(downscaleForPayload(it, 128))
            }
            // Attach up to 5 representative visual bank thumbnails so multi-object visual context stays crisp & fast
            var attached = 0
            for (entry in enabledBank) {
                if (attached >= 5) break
                val bmp = objectBitmaps[entry.id] ?: continue
                text("Obj(${entry.role.name}:${entry.label}):")
                image(downscaleForPayload(bmp, 96))
                attached++
            }
            text("Live Screen Frame:")
            image(compactScreen)
        }

        val jsonText = runWithFallback(
            primary = primaryLiveLocateModel,
            fallback = fallbackLiveLocateModel,
            primaryTimeoutMs = 14_000L,
            fallbackTimeoutMs = 22_000L
        ) { model ->
            val sb = StringBuilder()
            model.generateContentStream(promptContent).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) sb.append(delta)
            }
            sb.toString()
        }
        if (compactScreen !== screenFrame) compactScreen.recycle()
        if (jsonText.isBlank()) {
            throw IllegalStateException("AI returned empty response for screen frame")
        }

        val obj = JSONObject(jsonText)
        val found = obj.optBoolean("found", false)
        val conf = obj.optDouble("confidence", 0.0).toFloat().coerceIn(0f, 1f)
        val note = obj.optString("note", "")
        val detectedRange = TargetRange.entries.firstOrNull {
            it.name == obj.optString("detectedRange")
        } ?: activeRange

        val boxSize = when (detectedRange) {
            TargetRange.SHORT_RANGE, TargetRange.SCOPED_ZOOM -> min(origW, origH) * 0.12f
            TargetRange.LONG_RANGE -> min(origW, origH) * 0.055f
            else -> min(origW, origH) * 0.085f
        }

        val aimHits = mutableListOf<MatchedPoint>()
        val aimArr = obj.optJSONArray("aimTargets")
        if (aimArr != null) {
            for (i in 0 until minOf(aimArr.length(), MAX_TRACKED_OBJECTS)) {
                val item = aimArr.optJSONObject(i) ?: continue
                val ax = (item.optDouble("xNorm", -1.0).toFloat() / 1000f)
                val ay = (item.optDouble("yNorm", -1.0).toFloat() / 1000f)
                if (ax in 0.01f..0.99f && ay in 0.01f..0.99f) {
                    aimHits.add(
                        MatchedPoint(
                            xPx = ax * origW,
                            yPx = ay * origH,
                            widthPx = boxSize * 0.85f,
                            heightPx = boxSize * 0.85f,
                            confidence = item.optDouble("confidence", conf.toDouble()).toFloat().coerceIn(0f, 1f),
                            isAiLocked = true,
                            label = item.optString("label", "Aim #${i + 1}")
                        )
                    )
                }
            }
        }

        val blockHits = mutableListOf<MatchedPoint>()
        val blkArr = obj.optJSONArray("blockedZones")
        if (blkArr != null) {
            for (i in 0 until minOf(blkArr.length(), MAX_TRACKED_OBJECTS)) {
                val item = blkArr.optJSONObject(i) ?: continue
                val bx = (item.optDouble("xNorm", -1.0).toFloat() / 1000f)
                val by = (item.optDouble("yNorm", -1.0).toFloat() / 1000f)
                if (bx in 0.01f..0.99f && by in 0.01f..0.99f) {
                    blockHits.add(
                        MatchedPoint(
                            xPx = bx * origW,
                            yPx = by * origH,
                            widthPx = boxSize,
                            heightPx = boxSize,
                            confidence = item.optDouble("confidence", conf.toDouble()).toFloat().coerceIn(0f, 1f),
                            isAiLocked = true,
                            label = item.optString("label", "Block #${i + 1}")
                        )
                    )
                }
            }
        }

        if (!found && aimHits.isEmpty()) {
            return VisualMatchState(
                allBlockHits = blockHits,
                activeObjectCount = enabledBank.size,
                detectedRange = detectedRange,
                frameWidth = origW,
                frameHeight = origH,
                aiStatusNote = note.ifBlank { "AI scanning whole screen (${detectedRange.label})..." },
                timestampMs = System.currentTimeMillis()
            )
        }

        val cx = origW / 2f
        val cy = origH / 2f
        val hasPrimaryFields = found && obj.has("endXNorm") && obj.has("endYNorm")
        val nearestAimHit = aimHits.minByOrNull { hypot(it.xPx - cx, it.yPx - cy) }

        val sx = (obj.optDouble("startXNorm", 500.0).toFloat() / 1000f).coerceIn(0.02f, 0.98f) * origW
        val sy = (obj.optDouble("startYNorm", 560.0).toFloat() / 1000f).coerceIn(0.02f, 0.98f) * origH
        val rawEx = if (hasPrimaryFields) {
            (obj.optDouble("endXNorm", 500.0).toFloat() / 1000f).coerceIn(0.02f, 0.98f) * origW
        } else {
            nearestAimHit?.xPx ?: (cx)
        }
        var rawEy = if (hasPrimaryFields) {
            (obj.optDouble("endYNorm", 420.0).toFloat() / 1000f).coerceIn(0.02f, 0.98f) * origH
        } else {
            nearestAimHit?.yPx ?: (cy * 0.84f)
        }
        val ex = rawEx
        var ey = rawEy
        if (enforceEndAboveStart && hasPrimaryFields && ey >= sy) {
            ey = (sy - origH * 0.035f).coerceAtLeast(8f)
        }

        val startPt = MatchedPoint(sx, sy, boxSize, boxSize, conf, isGuessCorrected = false, isAiLocked = true, label = "Body (Blocked)")
        val endPt = MatchedPoint(ex, ey, boxSize * 0.85f, boxSize * 0.85f, conf, isGuessCorrected = false, isAiLocked = true, label = "AI Head Lock")

        if (blockBodyAndLegsAlways) {
            blockHits.add(startPt.copy(label = "Body Block"))
            val legsY = (sy + boxSize * 1.35f).coerceAtMost(origH - 12f)
            blockHits.add(MatchedPoint(sx, legsY, boxSize * 1.1f, boxSize * 1.25f, conf, isAiLocked = true, label = "Legs Block"))
        }

        if (blockAllRegionsAsideTarget) {
            val sideOffset = maxOf(boxSize * 1.75f, origW * 0.14f)
            if (ex - sideOffset > 16f) {
                blockHits.add(MatchedPoint(ex - sideOffset, sy, boxSize * 1.1f, boxSize * 2.2f, conf, isAiLocked = true, label = "Aside Left"))
            }
            if (ex + sideOffset < origW - 16f) {
                blockHits.add(MatchedPoint(ex + sideOffset, sy, boxSize * 1.1f, boxSize * 2.2f, conf, isAiLocked = true, label = "Aside Right"))
            }
            aimHits.retainAll { hit ->
                val isPrimary = hypot(hit.xPx - endPt.xPx, hit.yPx - endPt.yPx) < boxSize * 0.55f
                val notOnBodyOrLegs = !blockBodyAndLegsAlways || hit.yPx < sy - boxSize * 0.15f
                val notInsideBlock = blockHits.none { b ->
                    kotlin.math.abs(hit.xPx - b.xPx) < b.widthPx * 0.5f &&
                        kotlin.math.abs(hit.yPx - b.yPx) < b.heightPx * 0.5f
                }
                isPrimary || (notOnBodyOrLegs && notInsideBlock)
            }
        }

        if (aimHits.none { hypot(it.xPx - endPt.xPx, it.yPx - endPt.yPx) < 16f }) {
            aimHits.add(0, endPt)
        }

        val blockedPt = if (!obj.isNull("blockedXNorm") && !obj.isNull("blockedYNorm")) {
            val rawBx = obj.optDouble("blockedXNorm")
            val rawBy = obj.optDouble("blockedYNorm")
            if (!rawBx.isNaN() && !rawBy.isNaN()) {
                val bx = (rawBx.toFloat() / 1000f).coerceIn(0.02f, 0.98f) * origW
                val by = (rawBy.toFloat() / 1000f).coerceIn(0.02f, 0.98f) * origH
                MatchedPoint(bx, by, boxSize, boxSize, conf, isGuessCorrected = false, isAiLocked = true, label = "Blocked")
            } else blockHits.firstOrNull()
        } else blockHits.firstOrNull()

        val distBetween = hypot(ex - sx, ey - sy)
        val isNearMe = min(hypot(sx - cx, sy - cy), hypot(ex - cx, ey - cy)) <= nearMeRadiusPx ||
            distBetween <= nearMeRadiusPx * 1.4f

        return VisualMatchState(
            startMatch = startPt,
            endMatch = endPt,
            blockedMatch = blockedPt,
            allAimHits = aimHits,
            allBlockHits = blockHits,
            activeObjectCount = enabledBank.size.coerceAtLeast(aimHits.size),
            detectedRange = detectedRange,
            distanceBetweenPx = distBetween,
            isNearMe = isNearMe,
            frameWidth = origW,
            frameHeight = origH,
            aiStatusNote = note,
            timestampMs = System.currentTimeMillis()
        )
    }

    private fun downscaleForPayload(bmp: Bitmap, maxDim: Int): Bitmap {
        val maxSide = maxOf(bmp.width, bmp.height)
        if (maxSide <= maxDim) return bmp
        val scale = maxDim.toFloat() / maxSide.toFloat()
        return Bitmap.createScaledBitmap(
            bmp,
            (bmp.width * scale).roundToInt().coerceAtLeast(16),
            (bmp.height * scale).roundToInt().coerceAtLeast(16),
            true
        )
    }
}
