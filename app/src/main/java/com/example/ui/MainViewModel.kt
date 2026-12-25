package com.example.ui

import android.Manifest
import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.hardware.display.DisplayManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.text.TextUtils
import android.util.Log
import android.view.Display
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.AngleDragApplication
import com.example.data.AiPromptUiState
import com.example.data.AiTrackingProfile
import com.example.data.AimOriginMode
import com.example.data.AngleDragConfig
import com.example.data.FileTrainingUiState
import com.example.data.ObjectRole
import com.example.data.RuntimeStatus
import com.example.data.SnapTargetMode
import com.example.data.TargetRange
import com.example.data.TemplateSlot
import com.example.data.TrainedFileRecord
import com.example.data.VisualMatchState
import com.example.domain.AiTrackingEngine
import com.example.domain.FileInspectionResult
import com.example.domain.FileTrainingProcessor
import com.example.domain.LiveTargetTracker
import com.example.domain.TemplateMatcher
import com.example.service.AngleDragAccessibilityService
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private const val TAG = "MainViewModel"

data class PendingCropRequest(
    val slot: TemplateSlot,
    val bitmap: Bitmap
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = (application as AngleDragApplication).repository
    private val simTracker = LiveTargetTracker()

    val config: StateFlow<AngleDragConfig> = repository.config
    val runtime: StateFlow<RuntimeStatus> = repository.runtime
    val startTemplateBitmap: StateFlow<Bitmap?> = repository.startTemplateBitmap
    val endTemplateBitmap: StateFlow<Bitmap?> = repository.endTemplateBitmap
    val blockTemplateBitmap: StateFlow<Bitmap?> = repository.blockTemplateBitmap
    val objectBankBitmaps: StateFlow<Map<String, Bitmap>> = repository.objectBankBitmaps

    private val _pendingCrop = MutableStateFlow<PendingCropRequest?>(null)
    val pendingCrop: StateFlow<PendingCropRequest?> = _pendingCrop.asStateFlow()

    private val _aiPromptState = MutableStateFlow<AiPromptUiState>(AiPromptUiState.Idle)
    val aiPromptState: StateFlow<AiPromptUiState> = _aiPromptState.asStateFlow()

    private val _fileTrainingState = MutableStateFlow<FileTrainingUiState>(FileTrainingUiState.Idle)
    val fileTrainingState: StateFlow<FileTrainingUiState> = _fileTrainingState.asStateFlow()

    private val _sandboxSimulationMatch = MutableStateFlow<VisualMatchState?>(null)
    val sandboxSimulationMatch: StateFlow<VisualMatchState?> = _sandboxSimulationMatch.asStateFlow()

    private val _statusBannerMessage = MutableStateFlow<String?>(null)
    val statusBannerMessage: StateFlow<String?> = _statusBannerMessage.asStateFlow()

    fun refreshSystemPermissions() {
        val ctx = getApplication<Application>()
        val overlayGranted = Settings.canDrawOverlays(ctx)
        val accEnabled = isAccessibilityServiceEnabled(ctx) || AngleDragAccessibilityService.instance != null
        val notificationsGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
        repository.updatePermissions(
            accessibilityEnabled = accEnabled,
            overlayGranted = overlayGranted,
            notificationsGranted = notificationsGranted
        )
        val dm = ctx.getSystemService(DisplayManager::class.java)
        val hz = dm?.getDisplay(Display.DEFAULT_DISPLAY)?.mode?.refreshRate?.roundToInt() ?: 60
        repository.updateDisplayRefreshHz(hz)
    }

    private fun isAccessibilityServiceEnabled(context: Context): Boolean {
        val expectedComponent = ComponentName(context, AngleDragAccessibilityService::class.java)
        val enabledServices = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false
        val splitter = TextUtils.SimpleStringSplitter(':')
        splitter.setString(enabledServices)
        while (splitter.hasNext()) {
            val component = ComponentName.unflattenFromString(splitter.next())
            if (component == expectedComponent) return true
        }
        return false
    }

    fun setDragDuration(ms: Long) = viewModelScope.launch { repository.setDragDuration(ms) }
    fun setDistanceMultiplier(mult: Float) = viewModelScope.launch { repository.setDistanceMultiplier(mult) }
    fun setLongSwipeEnabled(enabled: Boolean) = viewModelScope.launch { repository.setLongSwipeEnabled(enabled) }
    fun setLongSwipeDistanceDp(dp: Float) = viewModelScope.launch { repository.setLongSwipeDistanceDp(dp) }
    fun setLittleSwipeThresholdPx(px: Float) = viewModelScope.launch { repository.setLittleSwipeThresholdPx(px) }
    fun setStrictPackageFilter(strict: Boolean) = viewModelScope.launch { repository.setStrictPackageFilter(strict) }

    fun setActiveRange(range: TargetRange) = viewModelScope.launch { repository.setActiveRange(range) }
    fun setAutoScopeZoomAdapt(adapt: Boolean) = viewModelScope.launch { repository.setAutoScopeZoomAdapt(adapt) }
    fun setScopeSensitivityScale(scale: Float) = viewModelScope.launch { repository.setScopeSensitivityScale(scale) }
    fun setAimOriginMode(mode: AimOriginMode) = viewModelScope.launch { repository.setAimOriginMode(mode) }

    fun setCustomAiDirective(directive: String) = viewModelScope.launch {
        repository.setCustomAiDirective(directive)
        _statusBannerMessage.value = "Always-on AI Aim & Block directive updated"
    }

    fun addTargetPackage(packageName: String, label: String = "") = viewModelScope.launch {
        val cleaned = packageName.trim()
        if (!cleaned.contains('.') || cleaned.contains(' ')) {
            _statusBannerMessage.value = "Enter a valid Android package name (e.g. com.dts.freefireth)"
            return@launch
        }
        repository.addTargetPackage(cleaned, label)
        _statusBannerMessage.value = "Added target package: $cleaned"
    }

    fun toggleTargetPackage(packageName: String, enabled: Boolean) = viewModelScope.launch {
        repository.toggleTargetPackage(packageName, enabled)
    }

    fun removeTargetPackage(packageName: String) = viewModelScope.launch {
        repository.removeTargetPackage(packageName)
    }

    fun addBatchObjectPhotos(
        uris: List<Uri>,
        role: ObjectRole,
        range: TargetRange,
        customRule: String
    ) = viewModelScope.launch {
        val added = repository.addBatchObjectPhotos(uris, role, range, customRule)
        val total = repository.config.value.objectBank.size
        _statusBannerMessage.value = if (added > 0) {
            "Added $added object(s) — $total / 80 active in bank"
        } else {
            "Could not add photos (max 80 objects reached)"
        }
    }

    fun addRuleOnlyObject(
        label: String,
        role: ObjectRole,
        range: TargetRange,
        customRule: String
    ) = viewModelScope.launch {
        val ok = repository.addObjectEntry(label, role, range, customRule, null)
        _statusBannerMessage.value = if (ok) {
            "Added AI rule object: $label (${repository.config.value.objectBank.size}/80)"
        } else {
            "Bank full (80/80 objects)"
        }
    }

    fun toggleObjectEnabled(id: String, enabled: Boolean) = viewModelScope.launch {
        repository.toggleObjectEnabled(id, enabled)
    }

    fun removeObjectEntry(id: String) = viewModelScope.launch {
        repository.removeObjectEntry(id)
    }

    fun clearAllObjects() = viewModelScope.launch {
        repository.clearAllObjects()
        _statusBannerMessage.value = "Cleared object bank"
    }

    fun testDirectAimGestureNow() {
        val acc = AngleDragAccessibilityService.instance
        if (acc == null) {
            _statusBannerMessage.value = "Accessibility Gesture Engine is OFF — enable it in Circle & Apps tab to move aim"
            return
        }
        val dm = getApplication<Application>().resources.displayMetrics
        val cx = dm.widthPixels / 2f
        val cy = dm.heightPixels / 2f
        val accepted = acc.dispatchDrag(
            startX = cx,
            startY = cy + 60f,
            endX = cx + 18f,
            endY = cy - 90f,
            durationMs = config.value.dragDurationMs,
            summary = "Aim Test ${config.value.dragDurationMs}ms OK"
        ) { ok ->
            _statusBannerMessage.value = if (ok) {
                "Direct Aim dispatch verified (moved aim cleanly!)"
            } else {
                "Gesture cancelled by OS — check Accessibility permission"
            }
        }
        if (!accepted) {
            _statusBannerMessage.value = "Gesture rejected — re-toggle Accessibility Service"
        }
    }

    fun startPhotoCropFromUri(slot: TemplateSlot, uri: Uri) = viewModelScope.launch {
        val bmp = repository.decodeUriBitmapForCrop(uri)
        if (bmp != null) {
            _pendingCrop.value = PendingCropRequest(slot, bmp)
        } else {
            _statusBannerMessage.value = "Could not load selected screenshot"
        }
    }

    fun confirmCroppedTemplateWithPrompts(
        slot: TemplateSlot,
        croppedBitmap: Bitmap,
        trackPrompt: String,
        blockPrompt: String,
        swipePrompt: String
    ) = viewModelScope.launch {
        repository.setAiPrompts(trackPrompt, blockPrompt, swipePrompt)
        val ok = repository.saveCroppedTemplateBitmap(slot, croppedBitmap)
        _pendingCrop.value = null
        _statusBannerMessage.value = if (ok) {
            when (slot) {
                TemplateSlot.START -> "Start point photo & prompt saved"
                TemplateSlot.END -> "End point (Head) photo & prompt saved"
                TemplateSlot.BLOCK -> "Blocked part photo & prompt saved"
            }
        } else {
            "Failed to save cropped part"
        }
    }

    fun cancelCrop() {
        _pendingCrop.value = null
    }

    fun clearTemplatePhoto(slot: TemplateSlot) = viewModelScope.launch {
        repository.clearTemplatePhoto(slot)
    }

    fun setVisionThreshold(threshold: Float) = viewModelScope.launch { repository.setVisionThreshold(threshold) }
    fun setNearMeRadiusDp(radiusDp: Float) = viewModelScope.launch { repository.setNearMeRadiusDp(radiusDp) }
    fun setAutoTriggerOnMatch(auto: Boolean) = viewModelScope.launch { repository.setAutoTriggerOnMatch(auto) }
    fun setSkipBodyToHead(skip: Boolean) = viewModelScope.launch { repository.setSkipBodyToHead(skip) }
    fun setEnforceEndAboveStart(enforce: Boolean) = viewModelScope.launch { repository.setEnforceEndAboveStart(enforce) }
    fun setBlockLowerZoneRatio(ratio: Float) = viewModelScope.launch { repository.setBlockLowerZoneRatio(ratio) }
    fun setEnableGuessCorrection(enable: Boolean) = viewModelScope.launch { repository.setEnableGuessCorrection(enable) }
    fun setBypassAllSkins(enable: Boolean) = viewModelScope.launch { repository.setBypassAllSkins(enable) }
    fun setAiSemanticTrackingEnabled(enable: Boolean) = viewModelScope.launch { repository.setAiSemanticTrackingEnabled(enable) }
    fun setAiPrompts(track: String, block: String, swipe: String) = viewModelScope.launch {
        repository.setAiPrompts(track, block, swipe)
    }
    fun setTriggerCooldownMs(ms: Long) = viewModelScope.launch { repository.setTriggerCooldownMs(ms) }
    fun setOverlayPadSizeDp(dp: Float) = viewModelScope.launch { repository.setOverlayPadSizeDp(dp) }
    fun setOverlayPadOpacity(opacity: Float) = viewModelScope.launch { repository.setOverlayPadOpacity(opacity) }
    fun setOverlayInvisibleMode(invisible: Boolean) = viewModelScope.launch { repository.setOverlayInvisibleMode(invisible) }
    fun setOverlayPassThroughMode(passThrough: Boolean) = viewModelScope.launch { repository.setOverlayPassThroughMode(passThrough) }
    fun setCircleTriggerShape(circle: Boolean) = viewModelScope.launch { repository.setCircleTriggerShape(circle) }
    fun setInstantSnapOnCircleDrag(snap: Boolean) = viewModelScope.launch { repository.setInstantSnapOnCircleDrag(snap) }
    fun setSnapOnFireTap(enabled: Boolean) = viewModelScope.launch { repository.setSnapOnFireTap(enabled) }
    fun setBlockBodyAndLegsAlways(block: Boolean) = viewModelScope.launch { repository.setBlockBodyAndLegsAlways(block) }
    fun setBlockAllRegionsAsideTarget(block: Boolean) = viewModelScope.launch { repository.setBlockAllRegionsAsideTarget(block) }
    fun setSnapTargetMode(mode: SnapTargetMode) = viewModelScope.launch { repository.setSnapTargetMode(mode) }

    fun analyzePhotosAndPromptWithAi(
        trackPrompt: String,
        blockPrompt: String,
        swipePrompt: String,
        customDirective: String
    ) {
        viewModelScope.launch {
            repository.setAiPrompts(trackPrompt, blockPrompt, swipePrompt)
            repository.setCustomAiDirective(customDirective)
            _aiPromptState.value = AiPromptUiState.Loading
            try {
                val profile = AiTrackingEngine.analyzePhotoAndPrompt(
                    startPhoto = startTemplateBitmap.value,
                    endPhoto = endTemplateBitmap.value,
                    blockPhoto = blockTemplateBitmap.value,
                    trackPrompt = trackPrompt,
                    blockPrompt = blockPrompt,
                    swipePrompt = swipePrompt,
                    customAiDirective = customDirective,
                    objectBank = config.value.objectBank,
                    onStreamText = { partial ->
                        _aiPromptState.value = AiPromptUiState.Streaming(partial)
                    }
                )
                repository.savePortableAiProfile(profile)
                when (profile.recommendedSwipeMode) {
                    "LONG_SWIPE" -> repository.setLongSwipeEnabled(true)
                    "START_TO_END" -> repository.setSnapTargetMode(SnapTargetMode.START_TO_END)
                    else -> repository.setSnapTargetMode(SnapTargetMode.SKIP_BODY_TO_HEAD)
                }
                _aiPromptState.value = AiPromptUiState.Success(profile)
                _statusBannerMessage.value = "Portable AI rules & ${config.value.objectBank.size} object profile(s) saved"
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "AI analysis timed out", e)
                _aiPromptState.value = AiPromptUiState.Error("AI calibration timed out. Please try again.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "AI analysis failed", e)
                _aiPromptState.value = AiPromptUiState.Error(
                    e.localizedMessage ?: "AI calibration failed."
                )
            }
        }
    }

    fun trainAiFromFiles(
        uris: List<Uri>,
        pastedCode: String,
        userFocusHint: String,
        selectedPackage: String,
        customPrompt: String,
        hookRule: String,
        blockRule: String,
        speedMult: Float
    ) {
        if (uris.isEmpty() && pastedCode.isBlank()) {
            _fileTrainingState.value = FileTrainingUiState.Error(
                "Pick files/ZIPs (up to 1 GB) or paste your code first."
            )
            return
        }
        viewModelScope.launch {
            val budget = FileTrainingProcessor.getProcessorBudget()
            _fileTrainingState.value = FileTrainingUiState.Processing(
                "Using ${budget.cpuCores} CPU cores (${budget.maxHeapMb}MB heap) to read inputs..."
            )
            val extracted = FileTrainingProcessor.extract(
                context = getApplication(),
                uris = uris,
                pastedCode = pastedCode,
                onProgress = { msg -> _fileTrainingState.value = FileTrainingUiState.Processing(msg) }
            )
            when (extracted) {
                is FileInspectionResult.Error -> {
                    _fileTrainingState.value = FileTrainingUiState.Error(extracted.message)
                    return@launch
                }
                is FileInspectionResult.Success -> {
                    val bundles = extracted.bundles
                    val allFrames = bundles.flatMap { it.frames }
                    val frameOwners = mutableListOf<Int>()
                    bundles.forEachIndexed { bIdx, bundle ->
                        repeat(bundle.frames.size) { frameOwners.add(bIdx) }
                    }
                    try {
                        val cleanPkg = selectedPackage.trim().lowercase()
                        _fileTrainingState.value = FileTrainingUiState.Processing(
                            "AI scanning ${allFrames.size} frames & ${bundles.sumOf { it.textNotes.length }} code/engine chars..."
                        )
                        val cfg = config.value
                        val result = AiTrackingEngine.trainFromExtractedFiles(
                            bundles = bundles,
                            userFocusHint = userFocusHint,
                            targetPackage = cleanPkg,
                            existingTrackPrompt = cfg.aiTrackPrompt,
                            existingBlockPrompt = cfg.aiBlockPrompt,
                            onStreamText = { partial ->
                                _fileTrainingState.value = FileTrainingUiState.Streaming(partial)
                            }
                        )

                        val cropsToAdd = mutableListOf<Triple<String, ObjectRole, Bitmap>>()
                        var bestHeadCrop: Bitmap? = null
                        var bestBodyCrop: Bitmap? = null
                        var headsCount = 0
                        var bodiesCount = 0
                        var blocksCount = 0
                        val perBundleHeads = IntArray(bundles.size)
                        val perBundleBodies = IntArray(bundles.size)
                        val perBundleBlocks = IntArray(bundles.size)

                        withContext(Dispatchers.Default) {
                            val topDetections = result.detections
                                .sortedByDescending { it.confidence }
                                .take(12)
                            for (det in topDetections) {
                                val frame = allFrames.getOrNull(det.frameIndex) ?: continue
                                val ownerIdx = frameOwners.getOrNull(det.frameIndex) ?: 0
                                val headBmp = cropNormalizedPatch(
                                    frame = frame,
                                    normX = det.headXNorm,
                                    normY = det.headYNorm,
                                    boxSizeNorm = det.boxSizeNorm
                                )
                                if (headBmp != null) {
                                    cropsToAdd.add(Triple("Head (${det.activityLabel})", ObjectRole.AIM_HEAD, headBmp))
                                    headsCount++
                                    if (ownerIdx in perBundleHeads.indices) perBundleHeads[ownerIdx]++
                                    if (bestHeadCrop == null) bestHeadCrop = headBmp
                                }
                                val bodyBmp = cropNormalizedPatch(
                                    frame = frame,
                                    normX = det.bodyXNorm,
                                    normY = det.bodyYNorm,
                                    boxSizeNorm = (det.boxSizeNorm * 1.15f).coerceAtMost(0.32f)
                                )
                                if (bodyBmp != null) {
                                    cropsToAdd.add(Triple("Body (${det.activityLabel})", ObjectRole.AIM_BODY, bodyBmp))
                                    bodiesCount++
                                    if (ownerIdx in perBundleBodies.indices) perBundleBodies[ownerIdx]++
                                    if (bestBodyCrop == null) bestBodyCrop = bodyBmp
                                }
                                val bx = det.blockXNorm
                                val by = det.blockYNorm
                                if (bx != null && by != null) {
                                    val blkBmp = cropNormalizedPatch(
                                        frame = frame,
                                        normX = bx,
                                        normY = by,
                                        boxSizeNorm = (det.boxSizeNorm * 1.1f).coerceAtMost(0.32f)
                                    )
                                    if (blkBmp != null) {
                                        cropsToAdd.add(Triple("Block (${det.activityLabel})", ObjectRole.BLOCK, blkBmp))
                                        blocksCount++
                                        if (ownerIdx in perBundleBlocks.indices) perBundleBlocks[ownerIdx]++
                                    }
                                }
                            }
                        }

                        if (startTemplateBitmap.value == null && bestBodyCrop != null) {
                            repository.saveCroppedTemplateBitmap(TemplateSlot.START, bestBodyCrop!!)
                        }
                        if (endTemplateBitmap.value == null && bestHeadCrop != null) {
                            repository.saveCroppedTemplateBitmap(TemplateSlot.END, bestHeadCrop!!)
                        }

                        val addedToBank = if (cropsToAdd.isNotEmpty()) {
                            repository.addTrainedCropsToBank(cropsToAdd)
                        } else {
                            0
                        }
                        cropsToAdd.forEach { (_, _, bmp) ->
                            if (!bmp.isRecycled) bmp.recycle()
                        }

                        if (cleanPkg.isNotBlank() && cleanPkg.contains('.')) {
                            repository.addTargetPackage(cleanPkg)
                        }

                        val combinedDirective = buildString {
                            if (cleanPkg.isNotBlank()) append("Package[$cleanPkg] ")
                            if (result.headSitAndLandAnalysis.isNotBlank()) {
                                append("Head Sit/Land: ${result.headSitAndLandAnalysis}. ")
                            }
                            if (result.shootAndTriggerAnalysis.isNotBlank()) {
                                append("Shoot Logic: ${result.shootAndTriggerAnalysis}. ")
                            }
                            if (result.engineProcessingModel.isNotBlank()) {
                                append("Engine: ${result.engineProcessingModel}.")
                            }
                        }.trim()

                        repository.setDistanceMultiplier(speedMult)
                        val updatedProfile = AiTrackingProfile(
                            trackSummary = hookRule.ifBlank { result.learnedTrackPrompt.ifBlank { result.charactersSummary } },
                            blockSummary = blockRule.ifBlank { result.learnedBlockPrompt.ifBlank { cfg.aiBlockPrompt } },
                            skinInvariantCues = result.skinInvariantCues.ifBlank {
                                cfg.savedAiProfile?.skinInvariantCues.orEmpty()
                            },
                            recommendedSwipeMode = result.recommendedSwipeMode,
                            headAboveBodyOffsetRatio = result.headAboveBodyOffsetRatio
                        )
                        repository.savePortableAiProfile(updatedProfile)
                        repository.setAiPrompts(
                            trackPrompt = hookRule.ifBlank { result.learnedTrackPrompt.ifBlank { cfg.aiTrackPrompt } },
                            blockPrompt = blockRule.ifBlank { result.learnedBlockPrompt.ifBlank { cfg.aiBlockPrompt } },
                            swipePrompt = customPrompt.ifBlank { cfg.aiSwipePrompt }
                        )
                        val finalDirective = buildString {
                            if (cleanPkg.isNotBlank()) append("Package[$cleanPkg] ")
                            if (customPrompt.isNotBlank()) append("Goal: $customPrompt. ")
                            if (hookRule.isNotBlank()) append("Hook: $hookRule. ")
                            if (blockRule.isNotBlank()) append("Block: $blockRule. ")
                            if (combinedDirective.isNotBlank()) append(combinedDirective)
                        }.trim()
                        if (finalDirective.isNotBlank()) {
                            repository.setCustomAiDirective(finalDirective)
                        }

                        val appliedLabel = cleanPkg.ifBlank { "All Active Packages" }
                        val nowMs = System.currentTimeMillis()
                        bundles.forEachIndexed { idx, bundle ->
                            repository.recordTrainedFile(
                                TrainedFileRecord(
                                    id = UUID.randomUUID().toString().take(10),
                                    fileName = bundle.fileName,
                                    sizeBytes = bundle.sizeBytes,
                                    mimeType = bundle.mimeType,
                                    headsFound = perBundleHeads.getOrElse(idx) { 0 },
                                    bodiesFound = perBundleBodies.getOrElse(idx) { 0 },
                                    blocksFound = perBundleBlocks.getOrElse(idx) { 0 },
                                    charactersSummary = result.charactersSummary,
                                    headSitAndLandSummary = result.headSitAndLandAnalysis,
                                    shootTriggerSummary = result.shootAndTriggerAnalysis,
                                    engineBehaviorSummary = result.engineProcessingModel,
                                    appliedPackage = appliedLabel,
                                    trainedAtMs = nowMs
                                )
                            )
                        }

                        _fileTrainingState.value = FileTrainingUiState.Success(
                            summary = "${result.charactersSummary} ($addedToBank crops saved)",
                            headsFound = headsCount,
                            bodiesFound = bodiesCount,
                            blocksFound = blocksCount,
                            headSitAndLand = result.headSitAndLandAnalysis,
                            shootSummary = result.shootAndTriggerAnalysis,
                            engineSummary = result.engineProcessingModel,
                            appliedPackage = appliedLabel
                        )
                        _statusBannerMessage.value =
                            "AI trained & applied to $appliedLabel ($headsCount Heads, $bodiesCount Bodies, $blocksCount Blocks)"
                    } catch (e: TimeoutCancellationException) {
                        Log.e(TAG, "File AI training timed out", e)
                        _fileTrainingState.value = FileTrainingUiState.Error(
                            "AI training timed out. Try a smaller code slice or clip."
                        )
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.e(TAG, "File AI training failed", e)
                        _fileTrainingState.value = FileTrainingUiState.Error(
                            e.localizedMessage ?: "AI file/code training failed."
                        )
                    } finally {
                        FileTrainingProcessor.recycleBundles(bundles)
                    }
                }
            }
        }
    }

    fun removeTrainedFile(id: String) = viewModelScope.launch {
        repository.removeTrainedFile(id)
    }

    fun clearTrainedFiles() = viewModelScope.launch {
        repository.clearTrainedFiles()
        _fileTrainingState.value = FileTrainingUiState.Idle
    }

    private fun cropNormalizedPatch(
        frame: Bitmap,
        normX: Float,
        normY: Float,
        boxSizeNorm: Float
    ): Bitmap? {
        if (frame.isRecycled || frame.width < 24 || frame.height < 24) return null
        val dim = (minOf(frame.width, frame.height) * boxSizeNorm).roundToInt().coerceIn(24, minOf(frame.width, frame.height))
        val cx = (normX * frame.width).roundToInt()
        val cy = (normY * frame.height).roundToInt()
        val left = (cx - dim / 2).coerceIn(0, (frame.width - dim).coerceAtLeast(0))
        val top = (cy - dim / 2).coerceIn(0, (frame.height - dim).coerceAtLeast(0))
        return runCatching {
            Bitmap.createBitmap(frame, left, top, dim, dim)
        }.getOrNull()
    }

    fun dismissBanner() {
        _statusBannerMessage.value = null
    }

    fun runInAppVisionFrameTest(
        arenaWidthPx: Int,
        arenaHeightPx: Int,
        startCenterNormX: Float,
        startCenterNormY: Float,
        endCenterNormX: Float,
        endCenterNormY: Float
    ) {
        val startBmp = startTemplateBitmap.value ?: return
        val endBmp = endTemplateBitmap.value ?: return
        val blockBmp = blockTemplateBitmap.value
        val cfg = config.value
        val objBitmaps = objectBankBitmaps.value
        if (arenaWidthPx < 100 || arenaHeightPx < 100) return

        viewModelScope.launch {
            val match = withContext(Dispatchers.Default) {
                val scene = Bitmap.createBitmap(arenaWidthPx, arenaHeightPx, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(scene)
                canvas.drawColor(Color.parseColor("#0B0E14"))

                val gridPaint = Paint().apply {
                    color = Color.parseColor("#182132")
                    strokeWidth = 2f
                }
                var gx = 0
                while (gx < arenaWidthPx) {
                    canvas.drawLine(gx.toFloat(), 0f, gx.toFloat(), arenaHeightPx.toFloat(), gridPaint)
                    gx += 48
                }
                var gy = 0
                while (gy < arenaHeightPx) {
                    canvas.drawLine(0f, gy.toFloat(), arenaWidthPx.toFloat(), gy.toFloat(), gridPaint)
                    gy += 48
                }

                // Scale simulated target size according to selected range (tiny long-range vs huge scoped zoom!)
                val sizeFraction = when (cfg.activeRange) {
                    TargetRange.LONG_RANGE -> 0.075f
                    TargetRange.MID_RANGE -> 0.12f
                    TargetRange.SHORT_RANGE, TargetRange.SCOPED_ZOOM -> 0.22f
                    TargetRange.ALL_RANGES -> 0.14f
                }
                val targetDim = (arenaWidthPx * sizeFraction).roundToInt().coerceIn(22, 128)
                val scaledStart = Bitmap.createScaledBitmap(startBmp, targetDim, targetDim, true)
                val scaledEnd = Bitmap.createScaledBitmap(endBmp, targetDim, targetDim, true)

                val sx = (startCenterNormX * arenaWidthPx - targetDim / 2f)
                    .coerceIn(0f, (arenaWidthPx - targetDim).toFloat())
                val sy = (startCenterNormY * arenaHeightPx - targetDim / 2f)
                    .coerceIn(0f, (arenaHeightPx - targetDim).toFloat())
                val ex = (endCenterNormX * arenaWidthPx - targetDim / 2f)
                    .coerceIn(0f, (arenaWidthPx - targetDim).toFloat())
                val ey = (endCenterNormY * arenaHeightPx - targetDim / 2f)
                    .coerceIn(0f, (arenaHeightPx - targetDim).toFloat())

                canvas.drawBitmap(scaledStart, sx, sy, null)
                canvas.drawBitmap(scaledEnd, ex, ey, null)

                if (blockBmp != null) {
                    val scaledBlock = Bitmap.createScaledBitmap(blockBmp, targetDim, targetDim, true)
                    val bx = sx
                    val by = (sy + targetDim * 1.15f).coerceIn(0f, (arenaHeightPx - targetDim).toFloat())
                    canvas.drawBitmap(scaledBlock, bx, by, null)
                    scaledBlock.recycle()
                }

                scaledStart.recycle()
                scaledEnd.recycle()

                simTracker.seedPortableRatio(
                    frameWidth = arenaWidthPx,
                    frameHeight = arenaHeightPx,
                    offsetXRatio = cfg.learnedHeadOffsetXRatio,
                    offsetYRatio = cfg.learnedHeadOffsetYRatio
                )
                val density = getApplication<Application>().resources.displayMetrics.density
                val nearRadiusPx = cfg.nearMeRadiusDp * density
                val raw = TemplateMatcher.matchWithExclusions(
                    frameBitmap = scene,
                    startTemplate = startBmp,
                    endTemplate = endBmp,
                    blockTemplate = blockBmp,
                    objectBank = cfg.objectBank,
                    objectBitmaps = objBitmaps,
                    activeRange = cfg.activeRange,
                    threshold = cfg.visionMatchThreshold,
                    nearMeRadiusPx = nearRadiusPx,
                    enforceEndAboveStart = cfg.enforceEndAboveStart,
                    blockLowerZoneRatio = cfg.blockLowerZoneRatio,
                    blockBodyAndLegsAlways = cfg.blockBodyAndLegsAlways,
                    blockAllRegionsAsideTarget = cfg.blockAllRegionsAsideTarget,
                    skinInvariantMode = cfg.bypassAllSkins
                )
                val refined = simTracker.refine(
                    raw = raw,
                    enableGuessCorrection = cfg.enableGuessCorrection,
                    enforceEndAboveStart = cfg.enforceEndAboveStart,
                    nearMeRadiusPx = nearRadiusPx
                )
                scene.recycle()
                refined
            }
            _sandboxSimulationMatch.value = match
        }
    }

    fun clearSimulationMatch() {
        simTracker.reset()
        _sandboxSimulationMatch.value = null
    }
}
