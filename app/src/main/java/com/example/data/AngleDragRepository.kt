package com.example.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import kotlin.math.max
import kotlin.math.roundToInt

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "photo_ai_drag_prefs")

enum class TemplateSlot(val filePrefix: String) {
    START("start_part"),
    END("end_part"),
    BLOCK("block_part")
}

class AngleDragRepository(private val appContext: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _config = MutableStateFlow(AngleDragConfig())
    val config: StateFlow<AngleDragConfig> = _config.asStateFlow()

    private val _runtime = MutableStateFlow(RuntimeStatus())
    val runtime: StateFlow<RuntimeStatus> = _runtime.asStateFlow()

    private val _startTemplateBitmap = MutableStateFlow<Bitmap?>(null)
    val startTemplateBitmap: StateFlow<Bitmap?> = _startTemplateBitmap.asStateFlow()

    private val _endTemplateBitmap = MutableStateFlow<Bitmap?>(null)
    val endTemplateBitmap: StateFlow<Bitmap?> = _endTemplateBitmap.asStateFlow()

    private val _blockTemplateBitmap = MutableStateFlow<Bitmap?>(null)
    val blockTemplateBitmap: StateFlow<Bitmap?> = _blockTemplateBitmap.asStateFlow()

    private val _objectBankBitmaps = MutableStateFlow<Map<String, Bitmap>>(emptyMap())
    val objectBankBitmaps: StateFlow<Map<String, Bitmap>> = _objectBankBitmaps.asStateFlow()

    private object Keys {
        val DRAG_DURATION = longPreferencesKey("drag_duration")
        val DIST_MULTIPLIER = floatPreferencesKey("dist_multiplier")
        val LONG_SWIPE_ENABLED = booleanPreferencesKey("long_swipe_enabled")
        val LONG_SWIPE_DP = floatPreferencesKey("long_swipe_dp")
        val LITTLE_SWIPE_PX = floatPreferencesKey("little_swipe_px")
        val STRICT_PKG = booleanPreferencesKey("strict_pkg")
        val PACKAGES_SERIALIZED = stringPreferencesKey("packages_serialized")
        val START_PHOTO_PATH = stringPreferencesKey("start_photo_path")
        val END_PHOTO_PATH = stringPreferencesKey("end_photo_path")
        val BLOCK_PHOTO_PATH = stringPreferencesKey("block_photo_path")
        val OBJECT_BANK_JSON = stringPreferencesKey("object_bank_json")
        val ACTIVE_RANGE = stringPreferencesKey("active_range")
        val AUTO_SCOPE_ZOOM_ADAPT = booleanPreferencesKey("auto_scope_zoom_adapt")
        val SCOPE_SENSITIVITY_SCALE = floatPreferencesKey("scope_sensitivity_scale")
        val AIM_ORIGIN_MODE = stringPreferencesKey("aim_origin_mode")
        val VISION_THRESHOLD = floatPreferencesKey("vision_threshold")
        val NEAR_ME_RADIUS_DP = floatPreferencesKey("near_me_radius_dp")
        val AUTO_TRIGGER = booleanPreferencesKey("auto_trigger")
        val SNAP_ON_FIRE_TAP = booleanPreferencesKey("snap_on_fire_tap")
        val SKIP_BODY_TO_HEAD = booleanPreferencesKey("skip_body_to_head")
        val BLOCK_BODY_LEGS_ALWAYS = booleanPreferencesKey("block_body_legs_always")
        val BLOCK_ALL_ASIDE = booleanPreferencesKey("block_all_aside")
        val ENFORCE_END_ABOVE_START = booleanPreferencesKey("enforce_end_above_start")
        val BLOCK_LOWER_ZONE_RATIO = floatPreferencesKey("block_lower_zone_ratio")
        val ENABLE_GUESS_CORRECTION = booleanPreferencesKey("enable_guess_correction")
        val BYPASS_ALL_SKINS = booleanPreferencesKey("bypass_all_skins")
        val AI_SEMANTIC_TRACKING = booleanPreferencesKey("ai_semantic_tracking")
        val AI_TRACK_PROMPT = stringPreferencesKey("ai_track_prompt")
        val AI_BLOCK_PROMPT = stringPreferencesKey("ai_block_prompt")
        val AI_SWIPE_PROMPT = stringPreferencesKey("ai_swipe_prompt")
        val CUSTOM_AI_DIRECTIVE = stringPreferencesKey("custom_ai_directive")
        val SAVED_AI_PROFILE_JSON = stringPreferencesKey("saved_ai_profile_json")
        val LEARNED_HEAD_OFFSET_X = floatPreferencesKey("learned_head_offset_x")
        val LEARNED_HEAD_OFFSET_Y = floatPreferencesKey("learned_head_offset_y")
        val TRIGGER_COOLDOWN = longPreferencesKey("trigger_cooldown")
        val OVERLAY_PAD_SIZE = floatPreferencesKey("overlay_pad_size")
        val OVERLAY_PAD_OPACITY = floatPreferencesKey("overlay_pad_opacity")
        val OVERLAY_INVISIBLE = booleanPreferencesKey("overlay_invisible")
        val OVERLAY_PASS_THROUGH = booleanPreferencesKey("overlay_pass_through")
        val CIRCLE_SHAPE = booleanPreferencesKey("circle_shape")
        val INSTANT_SNAP_CIRCLE = booleanPreferencesKey("instant_snap_circle")
        val SNAP_TARGET_MODE = stringPreferencesKey("snap_target_mode")
        val TRAINED_FILES_JSON = stringPreferencesKey("trained_files_json")
    }

    init {
        scope.launch {
            appContext.dataStore.data.map { prefs ->
                val snapMode = prefs[Keys.SNAP_TARGET_MODE]?.let { name ->
                    SnapTargetMode.entries.firstOrNull { it.name == name }
                } ?: SnapTargetMode.SKIP_BODY_TO_HEAD

                val activeRange = prefs[Keys.ACTIVE_RANGE]?.let { name ->
                    TargetRange.entries.firstOrNull { it.name == name }
                } ?: TargetRange.ALL_RANGES

                val aimOriginMode = prefs[Keys.AIM_ORIGIN_MODE]?.let { name ->
                    AimOriginMode.entries.firstOrNull { it.name == name }
                } ?: AimOriginMode.SCREEN_CROSSHAIR

                AngleDragConfig(
                    dragDurationMs = (prefs[Keys.DRAG_DURATION] ?: 20L).coerceIn(8L, 300L),
                    distanceMultiplier = (prefs[Keys.DIST_MULTIPLIER] ?: 1.0f).coerceIn(0.5f, 2.5f),
                    longSwipeEnabled = prefs[Keys.LONG_SWIPE_ENABLED] ?: false,
                    longSwipeDistanceDp = (prefs[Keys.LONG_SWIPE_DP] ?: 220f).coerceIn(80f, 540f),
                    littleSwipeThresholdPx = (prefs[Keys.LITTLE_SWIPE_PX] ?: 5f).coerceIn(3f, 20f),
                    strictPackageFilter = prefs[Keys.STRICT_PKG] ?: true,
                    targetPackages = deserializePackages(prefs[Keys.PACKAGES_SERIALIZED]),
                    startPhotoPath = prefs[Keys.START_PHOTO_PATH],
                    endPhotoPath = prefs[Keys.END_PHOTO_PATH],
                    blockPhotoPath = prefs[Keys.BLOCK_PHOTO_PATH],
                    objectBank = deserializeObjectBank(prefs[Keys.OBJECT_BANK_JSON]),
                    activeRange = activeRange,
                    autoScopeZoomAdapt = prefs[Keys.AUTO_SCOPE_ZOOM_ADAPT] ?: true,
                    scopeSensitivityScale = (prefs[Keys.SCOPE_SENSITIVITY_SCALE] ?: 0.78f).coerceIn(0.25f, 2.0f),
                    aimOriginMode = aimOriginMode,
                    visionMatchThreshold = (prefs[Keys.VISION_THRESHOLD] ?: 0.56f).coerceIn(0.35f, 0.95f),
                    nearMeRadiusDp = (prefs[Keys.NEAR_ME_RADIUS_DP] ?: 420f).coerceIn(60f, 650f),
                    autoTriggerOnMatch = prefs[Keys.AUTO_TRIGGER] ?: true,
                    snapOnFireTap = prefs[Keys.SNAP_ON_FIRE_TAP] ?: true,
                    skipBodyToHead = prefs[Keys.SKIP_BODY_TO_HEAD] ?: true,
                    blockBodyAndLegsAlways = prefs[Keys.BLOCK_BODY_LEGS_ALWAYS] ?: true,
                    blockAllRegionsAsideTarget = prefs[Keys.BLOCK_ALL_ASIDE] ?: true,
                    enforceEndAboveStart = prefs[Keys.ENFORCE_END_ABOVE_START] ?: true,
                    blockLowerZoneRatio = (prefs[Keys.BLOCK_LOWER_ZONE_RATIO] ?: 0.25f).coerceIn(0f, 0.55f),
                    enableGuessCorrection = prefs[Keys.ENABLE_GUESS_CORRECTION] ?: true,
                    bypassAllSkins = prefs[Keys.BYPASS_ALL_SKINS] ?: true,
                    aiSemanticTrackingEnabled = prefs[Keys.AI_SEMANTIC_TRACKING] ?: true,
                    aiTrackPrompt = prefs[Keys.AI_TRACK_PROMPT]
                        ?: "Track ANY character's Head continuously across standing, running, jumping, crouching, prone, and all activities across short, mid, long, and zoomed scope ranges, bypassing any skin or outfit changes",
                    aiBlockPrompt = prefs[Keys.AI_BLOCK_PROMPT]
                        ?: "Strictly block Body, Chest, Legs, Feet, and ALL surrounding regions aside from the Head target all time",
                    aiSwipePrompt = prefs[Keys.AI_SWIPE_PROMPT]
                        ?: "Keep crosshair locked onto moving/jumping/crouching Head continuously, and snap straight to Head whenever firing",
                    customAiDirective = prefs[Keys.CUSTOM_AI_DIRECTIVE]
                        ?: "Always read whole screen, track every moving/jumping/crouching character's Head, steer crosshair directly onto nearest Head, and block Body, Legs, and side clutter all time.",
                    savedAiProfile = deserializeProfile(prefs[Keys.SAVED_AI_PROFILE_JSON]),
                    learnedHeadOffsetXRatio = (prefs[Keys.LEARNED_HEAD_OFFSET_X] ?: 0f).coerceIn(-0.4f, 0.4f),
                    learnedHeadOffsetYRatio = (prefs[Keys.LEARNED_HEAD_OFFSET_Y] ?: -0.14f).coerceIn(-0.5f, 0.25f),
                    triggerCooldownMs = (prefs[Keys.TRIGGER_COOLDOWN] ?: 55L).coerceIn(25L, 1500L),
                    overlayPadSizeDp = (prefs[Keys.OVERLAY_PAD_SIZE] ?: 136f).coerceIn(64f, 320f),
                    overlayPadOpacity = (prefs[Keys.OVERLAY_PAD_OPACITY] ?: 0.0f).coerceIn(0.0f, 0.65f),
                    overlayInvisibleMode = prefs[Keys.OVERLAY_INVISIBLE] ?: true,
                    overlayPassThroughMode = prefs[Keys.OVERLAY_PASS_THROUGH] ?: false,
                    circleTriggerShape = prefs[Keys.CIRCLE_SHAPE] ?: true,
                    instantSnapOnCircleDrag = prefs[Keys.INSTANT_SNAP_CIRCLE] ?: true,
                    snapTargetMode = snapMode,
                    trainedFiles = deserializeTrainedFiles(prefs[Keys.TRAINED_FILES_JSON])
                )
            }.collect { loaded ->
                _config.value = loaded
                refreshPackageMatchState()
                loadTemplatesFromDisk(loaded.startPhotoPath, loaded.endPhotoPath, loaded.blockPhotoPath)
                loadObjectBankBitmapsFromDisk(loaded.objectBank)
            }
        }
    }

    private fun loadTemplatesFromDisk(startPath: String?, endPath: String?, blockPath: String?) {
        _startTemplateBitmap.value = startPath?.let { path ->
            File(path).takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.absolutePath) }
        }
        _endTemplateBitmap.value = endPath?.let { path ->
            File(path).takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.absolutePath) }
        }
        _blockTemplateBitmap.value = blockPath?.let { path ->
            File(path).takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.absolutePath) }
        }
    }

    private fun loadObjectBankBitmapsFromDisk(bank: List<TrackedObjectEntry>) {
        val currentMap = _objectBankBitmaps.value
        val nextMap = LinkedHashMap<String, Bitmap>(bank.size)
        for (entry in bank.take(MAX_TRACKED_OBJECTS)) {
            val path = entry.photoPath ?: continue
            val existing = currentMap[entry.id]
            if (existing != null && !existing.isRecycled) {
                nextMap[entry.id] = existing
            } else {
                File(path).takeIf { it.exists() }?.let { file ->
                    BitmapFactory.decodeFile(file.absolutePath)?.let { bmp ->
                        nextMap[entry.id] = bmp
                    }
                }
            }
        }
        _objectBankBitmaps.value = nextMap
    }

    suspend fun setDragDuration(durationMs: Long) {
        appContext.dataStore.edit { it[Keys.DRAG_DURATION] = durationMs.coerceIn(8L, 300L) }
    }

    suspend fun setDistanceMultiplier(multiplier: Float) {
        appContext.dataStore.edit { it[Keys.DIST_MULTIPLIER] = multiplier.coerceIn(0.5f, 2.5f) }
    }

    suspend fun setLongSwipeEnabled(enabled: Boolean) {
        appContext.dataStore.edit { it[Keys.LONG_SWIPE_ENABLED] = enabled }
    }

    suspend fun setLongSwipeDistanceDp(dp: Float) {
        appContext.dataStore.edit { it[Keys.LONG_SWIPE_DP] = dp.coerceIn(80f, 540f) }
    }

    suspend fun setLittleSwipeThresholdPx(px: Float) {
        appContext.dataStore.edit { it[Keys.LITTLE_SWIPE_PX] = px.coerceIn(3f, 20f) }
    }

    suspend fun setStrictPackageFilter(strict: Boolean) {
        appContext.dataStore.edit { it[Keys.STRICT_PKG] = strict }
    }

    suspend fun addTargetPackage(packageName: String, label: String = "") {
        val cleanPkg = packageName.trim().lowercase()
        if (cleanPkg.isBlank() || !cleanPkg.contains('.')) return
        val cleanLabel = label.trim().ifBlank {
            cleanPkg.substringAfterLast('.').replaceFirstChar { it.uppercase() }
        }
        val current = _config.value.targetPackages.toMutableList()
        val existingIdx = current.indexOfFirst { it.packageName.equals(cleanPkg, ignoreCase = true) }
        if (existingIdx >= 0) {
            current[existingIdx] = current[existingIdx].copy(label = cleanLabel, enabled = true)
        } else {
            current.add(TargetPackageRule(cleanPkg, cleanLabel, enabled = true))
        }
        appContext.dataStore.edit { it[Keys.PACKAGES_SERIALIZED] = serializePackages(current) }
    }

    suspend fun toggleTargetPackage(packageName: String, enabled: Boolean) {
        val updated = _config.value.targetPackages.map {
            if (it.packageName == packageName) it.copy(enabled = enabled) else it
        }
        appContext.dataStore.edit { it[Keys.PACKAGES_SERIALIZED] = serializePackages(updated) }
    }

    suspend fun removeTargetPackage(packageName: String) {
        val updated = _config.value.targetPackages.filterNot { it.packageName == packageName }
        appContext.dataStore.edit { it[Keys.PACKAGES_SERIALIZED] = serializePackages(updated) }
    }

    suspend fun setActiveRange(range: TargetRange) {
        appContext.dataStore.edit { it[Keys.ACTIVE_RANGE] = range.name }
    }

    suspend fun setAutoScopeZoomAdapt(adapt: Boolean) {
        appContext.dataStore.edit { it[Keys.AUTO_SCOPE_ZOOM_ADAPT] = adapt }
    }

    suspend fun setScopeSensitivityScale(scale: Float) {
        appContext.dataStore.edit { it[Keys.SCOPE_SENSITIVITY_SCALE] = scale.coerceIn(0.25f, 2.0f) }
    }

    suspend fun setAimOriginMode(mode: AimOriginMode) {
        appContext.dataStore.edit { it[Keys.AIM_ORIGIN_MODE] = mode.name }
    }

    suspend fun setCustomAiDirective(directive: String) {
        appContext.dataStore.edit { it[Keys.CUSTOM_AI_DIRECTIVE] = directive }
    }

    suspend fun setVisionThreshold(threshold: Float) {
        appContext.dataStore.edit { it[Keys.VISION_THRESHOLD] = threshold.coerceIn(0.35f, 0.95f) }
    }

    suspend fun setNearMeRadiusDp(radiusDp: Float) {
        appContext.dataStore.edit { it[Keys.NEAR_ME_RADIUS_DP] = radiusDp.coerceIn(60f, 650f) }
    }

    suspend fun setAutoTriggerOnMatch(auto: Boolean) {
        appContext.dataStore.edit { it[Keys.AUTO_TRIGGER] = auto }
    }

    suspend fun setSnapOnFireTap(enabled: Boolean) {
        appContext.dataStore.edit { it[Keys.SNAP_ON_FIRE_TAP] = enabled }
    }

    suspend fun setSkipBodyToHead(skip: Boolean) {
        appContext.dataStore.edit {
            it[Keys.SKIP_BODY_TO_HEAD] = skip
            if (skip) {
                it[Keys.SNAP_TARGET_MODE] = SnapTargetMode.SKIP_BODY_TO_HEAD.name
            }
        }
    }

    suspend fun setBlockBodyAndLegsAlways(block: Boolean) {
        appContext.dataStore.edit { it[Keys.BLOCK_BODY_LEGS_ALWAYS] = block }
    }

    suspend fun setBlockAllRegionsAsideTarget(block: Boolean) {
        appContext.dataStore.edit { it[Keys.BLOCK_ALL_ASIDE] = block }
    }

    suspend fun setEnforceEndAboveStart(enforce: Boolean) {
        appContext.dataStore.edit { it[Keys.ENFORCE_END_ABOVE_START] = enforce }
    }

    suspend fun setBlockLowerZoneRatio(ratio: Float) {
        appContext.dataStore.edit { it[Keys.BLOCK_LOWER_ZONE_RATIO] = ratio.coerceIn(0f, 0.55f) }
    }

    suspend fun setEnableGuessCorrection(enable: Boolean) {
        appContext.dataStore.edit { it[Keys.ENABLE_GUESS_CORRECTION] = enable }
    }

    suspend fun setBypassAllSkins(enable: Boolean) {
        appContext.dataStore.edit { it[Keys.BYPASS_ALL_SKINS] = enable }
    }

    suspend fun setAiSemanticTrackingEnabled(enable: Boolean) {
        appContext.dataStore.edit { it[Keys.AI_SEMANTIC_TRACKING] = enable }
    }

    suspend fun setAiPrompts(trackPrompt: String, blockPrompt: String, swipePrompt: String) {
        appContext.dataStore.edit {
            it[Keys.AI_TRACK_PROMPT] = trackPrompt
            it[Keys.AI_BLOCK_PROMPT] = blockPrompt
            it[Keys.AI_SWIPE_PROMPT] = swipePrompt
        }
    }

    suspend fun savePortableAiProfile(profile: AiTrackingProfile) {
        val serialized = JSONObject().apply {
            put("trackSummary", profile.trackSummary)
            put("blockSummary", profile.blockSummary)
            put("skinInvariantCues", profile.skinInvariantCues)
            put("recommendedSwipeMode", profile.recommendedSwipeMode)
            put("headAboveBodyOffsetRatio", profile.headAboveBodyOffsetRatio.toDouble())
        }.toString()
        appContext.dataStore.edit {
            it[Keys.SAVED_AI_PROFILE_JSON] = serialized
            it[Keys.LEARNED_HEAD_OFFSET_Y] = (-profile.headAboveBodyOffsetRatio).coerceIn(-0.45f, -0.04f)
        }
    }

    fun updateLearnedHeadOffsetRatio(dxRatio: Float, dyRatio: Float) {
        val clampedX = dxRatio.coerceIn(-0.35f, 0.35f)
        val clampedY = dyRatio.coerceIn(-0.45f, -0.04f)
        val prev = _config.value
        val blendedX = prev.learnedHeadOffsetXRatio * 0.7f + clampedX * 0.3f
        val blendedY = prev.learnedHeadOffsetYRatio * 0.7f + clampedY * 0.3f
        scope.launch {
            appContext.dataStore.edit {
                it[Keys.LEARNED_HEAD_OFFSET_X] = blendedX
                it[Keys.LEARNED_HEAD_OFFSET_Y] = blendedY
            }
        }
    }

    // --- Multi-Object Reference Bank (Up to 80 Objects at Once) ---

    suspend fun addObjectEntry(
        label: String,
        role: ObjectRole,
        range: TargetRange,
        customRule: String,
        bitmap: Bitmap?
    ): Boolean = withContext(Dispatchers.IO) {
        val current = _config.value.objectBank
        if (current.size >= MAX_TRACKED_OBJECTS) return@withContext false

        val id = UUID.randomUUID().toString().take(10)
        val savedPath = bitmap?.let { saveObjectBitmapToFile(id, it) }
        val entry = TrackedObjectEntry(
            id = id,
            label = label.trim().ifBlank {
                when (role) {
                    ObjectRole.AIM_HEAD -> "Target Head #${current.size + 1}"
                    ObjectRole.AIM_BODY -> "Origin Body #${current.size + 1}"
                    ObjectRole.BLOCK -> "Blocked #${current.size + 1}"
                }
            },
            role = role,
            range = range,
            customRule = customRule.trim(),
            photoPath = savedPath,
            enabled = true,
            priority = if (role == ObjectRole.BLOCK) 10 else 1
        )
        val updated = current + entry
        appContext.dataStore.edit { it[Keys.OBJECT_BANK_JSON] = serializeObjectBank(updated) }
        true
    }

    suspend fun addBatchObjectPhotos(
        uris: List<Uri>,
        role: ObjectRole,
        range: TargetRange,
        customRule: String
    ): Int = withContext(Dispatchers.IO) {
        val current = _config.value.objectBank.toMutableList()
        var added = 0
        for (uri in uris) {
            if (current.size >= MAX_TRACKED_OBJECTS) break
            val decoded = decodeUriBitmapForCrop(uri) ?: continue
            val id = UUID.randomUUID().toString().take(10)
            val savedPath = saveObjectBitmapToFile(id, decoded)
            decoded.recycle()
            if (savedPath != null) {
                val indexNum = current.size + 1
                current.add(
                    TrackedObjectEntry(
                        id = id,
                        label = "${if (role == ObjectRole.BLOCK) "Block" else "Target"} #$indexNum",
                        role = role,
                        range = range,
                        customRule = customRule.trim(),
                        photoPath = savedPath,
                        enabled = true,
                        priority = if (role == ObjectRole.BLOCK) 10 else 1
                    )
                )
                added++
            }
        }
        if (added > 0) {
            appContext.dataStore.edit { it[Keys.OBJECT_BANK_JSON] = serializeObjectBank(current) }
        }
        added
    }

    suspend fun toggleObjectEnabled(id: String, enabled: Boolean) {
        val updated = _config.value.objectBank.map {
            if (it.id == id) it.copy(enabled = enabled) else it
        }
        appContext.dataStore.edit { it[Keys.OBJECT_BANK_JSON] = serializeObjectBank(updated) }
    }

    suspend fun updateObjectRoleAndRule(id: String, role: ObjectRole, range: TargetRange, rule: String) {
        val updated = _config.value.objectBank.map {
            if (it.id == id) it.copy(role = role, range = range, customRule = rule.trim()) else it
        }
        appContext.dataStore.edit { it[Keys.OBJECT_BANK_JSON] = serializeObjectBank(updated) }
    }

    suspend fun removeObjectEntry(id: String) {
        val target = _config.value.objectBank.firstOrNull { it.id == id }
        target?.photoPath?.let { runCatching { File(it).delete() } }
        val updated = _config.value.objectBank.filterNot { it.id == id }
        appContext.dataStore.edit { it[Keys.OBJECT_BANK_JSON] = serializeObjectBank(updated) }
    }

    suspend fun clearAllObjects() {
        _config.value.objectBank.forEach { entry ->
            entry.photoPath?.let { runCatching { File(it).delete() } }
        }
        appContext.dataStore.edit { it.remove(Keys.OBJECT_BANK_JSON) }
    }

    suspend fun addTrainedCropsToBank(
        crops: List<Triple<String, ObjectRole, Bitmap>>
    ): Int = withContext(Dispatchers.IO) {
        var added = 0
        appContext.dataStore.edit { prefs ->
            val current = deserializeObjectBank(prefs[Keys.OBJECT_BANK_JSON]).toMutableList()
            for ((label, role, bmp) in crops) {
                if (current.size >= MAX_TRACKED_OBJECTS) break
                val id = UUID.randomUUID().toString().take(10)
                val savedPath = saveObjectBitmapToFile(id, bmp)
                if (savedPath != null) {
                    current.add(
                        TrackedObjectEntry(
                            id = id,
                            label = label,
                            role = role,
                            range = TargetRange.ALL_RANGES,
                            customRule = "Self-trained from 1GB file/code (Head sit/land, shoot & engine)",
                            photoPath = savedPath,
                            enabled = true,
                            priority = 1
                        )
                    )
                    added++
                }
            }
            if (added > 0) {
                prefs[Keys.OBJECT_BANK_JSON] = serializeObjectBank(current)
            }
        }
        added
    }

    suspend fun recordTrainedFile(record: TrainedFileRecord) {
        appContext.dataStore.edit { prefs ->
            val current = deserializeTrainedFiles(prefs[Keys.TRAINED_FILES_JSON]).toMutableList()
            current.add(0, record)
            prefs[Keys.TRAINED_FILES_JSON] = serializeTrainedFiles(current.take(20))
        }
    }

    suspend fun removeTrainedFile(id: String) {
        appContext.dataStore.edit { prefs ->
            val updated = deserializeTrainedFiles(prefs[Keys.TRAINED_FILES_JSON])
                .filterNot { it.id == id }
            prefs[Keys.TRAINED_FILES_JSON] = serializeTrainedFiles(updated)
        }
    }

    suspend fun clearTrainedFiles() {
        appContext.dataStore.edit { it.remove(Keys.TRAINED_FILES_JSON) }
    }

    private fun saveObjectBitmapToFile(id: String, bmp: Bitmap): String? = runCatching {
        val dir = File(appContext.filesDir, "objects").apply { mkdirs() }
        val targetFile = File(dir, "$id.png")
        val maxDim = 160
        val scale = max(bmp.width, bmp.height).let {
            if (it > maxDim) maxDim.toFloat() / it.toFloat() else 1f
        }
        val normalized = if (scale < 1f) {
            Bitmap.createScaledBitmap(
                bmp,
                (bmp.width * scale).roundToInt().coerceAtLeast(16),
                (bmp.height * scale).roundToInt().coerceAtLeast(16),
                true
            )
        } else {
            bmp
        }
        FileOutputStream(targetFile).use { out ->
            normalized.compress(Bitmap.CompressFormat.PNG, 92, out)
        }
        if (normalized !== bmp) normalized.recycle()
        targetFile.absolutePath
    }.getOrNull()

    suspend fun setTriggerCooldownMs(cooldownMs: Long) {
        appContext.dataStore.edit { it[Keys.TRIGGER_COOLDOWN] = cooldownMs.coerceIn(25L, 1500L) }
    }

    suspend fun setOverlayPadSizeDp(sizeDp: Float) {
        appContext.dataStore.edit { it[Keys.OVERLAY_PAD_SIZE] = sizeDp.coerceIn(64f, 320f) }
    }

    suspend fun setOverlayPadOpacity(opacity: Float) {
        appContext.dataStore.edit { it[Keys.OVERLAY_PAD_OPACITY] = opacity.coerceIn(0.0f, 0.65f) }
    }

    suspend fun setOverlayInvisibleMode(invisible: Boolean) {
        appContext.dataStore.edit { it[Keys.OVERLAY_INVISIBLE] = invisible }
    }

    suspend fun setOverlayPassThroughMode(passThrough: Boolean) {
        appContext.dataStore.edit { it[Keys.OVERLAY_PASS_THROUGH] = passThrough }
    }

    suspend fun setCircleTriggerShape(circle: Boolean) {
        appContext.dataStore.edit { it[Keys.CIRCLE_SHAPE] = circle }
    }

    suspend fun setInstantSnapOnCircleDrag(snap: Boolean) {
        appContext.dataStore.edit { it[Keys.INSTANT_SNAP_CIRCLE] = snap }
    }

    suspend fun setSnapTargetMode(mode: SnapTargetMode) {
        appContext.dataStore.edit {
            it[Keys.SNAP_TARGET_MODE] = mode.name
            it[Keys.SKIP_BODY_TO_HEAD] = (mode == SnapTargetMode.SKIP_BODY_TO_HEAD)
        }
    }

    suspend fun decodeUriBitmapForCrop(uri: Uri): Bitmap? = withContext(Dispatchers.IO) {
        runCatching {
            appContext.contentResolver.openInputStream(uri)?.use { stream ->
                val raw = BitmapFactory.decodeStream(stream) ?: return@runCatching null
                val maxSide = 1280
                val scale = max(raw.width, raw.height).let {
                    if (it > maxSide) maxSide.toFloat() / it.toFloat() else 1f
                }
                if (scale < 1f) {
                    Bitmap.createScaledBitmap(
                        raw,
                        (raw.width * scale).roundToInt().coerceAtLeast(32),
                        (raw.height * scale).roundToInt().coerceAtLeast(32),
                        true
                    ).also { raw.recycle() }
                } else {
                    raw
                }
            }
        }.getOrNull()
    }

    suspend fun saveCroppedTemplateBitmap(slot: TemplateSlot, croppedBitmap: Bitmap): Boolean =
        withContext(Dispatchers.IO) {
            runCatching {
                val dir = File(appContext.filesDir, "templates").apply { mkdirs() }
                val targetFile = File(dir, "${slot.filePrefix}.png")

                val maxDim = 256
                val scale = max(croppedBitmap.width, croppedBitmap.height).let {
                    if (it > maxDim) maxDim.toFloat() / it.toFloat() else 1f
                }
                val normalized = if (scale < 1f) {
                    Bitmap.createScaledBitmap(
                        croppedBitmap,
                        (croppedBitmap.width * scale).roundToInt().coerceAtLeast(16),
                        (croppedBitmap.height * scale).roundToInt().coerceAtLeast(16),
                        true
                    )
                } else {
                    croppedBitmap
                }

                FileOutputStream(targetFile).use { out ->
                    normalized.compress(Bitmap.CompressFormat.PNG, 95, out)
                }
                if (normalized !== croppedBitmap) normalized.recycle()

                appContext.dataStore.edit { prefs ->
                    val key = when (slot) {
                        TemplateSlot.START -> Keys.START_PHOTO_PATH
                        TemplateSlot.END -> Keys.END_PHOTO_PATH
                        TemplateSlot.BLOCK -> Keys.BLOCK_PHOTO_PATH
                    }
                    prefs[key] = targetFile.absolutePath
                }
                true
            }.getOrDefault(false)
        }

    suspend fun clearTemplatePhoto(slot: TemplateSlot) {
        val path = when (slot) {
            TemplateSlot.START -> _config.value.startPhotoPath
            TemplateSlot.END -> _config.value.endPhotoPath
            TemplateSlot.BLOCK -> _config.value.blockPhotoPath
        }
        path?.let { File(it).delete() }
        appContext.dataStore.edit { prefs ->
            val key = when (slot) {
                TemplateSlot.START -> Keys.START_PHOTO_PATH
                TemplateSlot.END -> Keys.END_PHOTO_PATH
                TemplateSlot.BLOCK -> Keys.BLOCK_PHOTO_PATH
            }
            prefs.remove(key)
        }
    }

    fun updatePermissions(
        accessibilityEnabled: Boolean,
        overlayGranted: Boolean,
        notificationsGranted: Boolean = true
    ) {
        _runtime.update {
            it.copy(
                isAccessibilityEnabled = accessibilityEnabled,
                isOverlayPermissionGranted = overlayGranted,
                isNotificationPermissionGranted = notificationsGranted
            )
        }
    }

    fun updateOverlayRunning(running: Boolean) {
        _runtime.update { it.copy(isOverlayServiceRunning = running) }
    }

    fun updateVisionRunning(running: Boolean) {
        _runtime.update {
            it.copy(
                isVisionTrackingRunning = running,
                visionFps = if (running) it.visionFps else 0,
                aiLastError = if (running) it.aiLastError else null,
                lastMatchState = if (running) it.lastMatchState else null
            )
        }
    }

    fun updateAiCalibrating(calibrating: Boolean) {
        _runtime.update { it.copy(isAiCalibrating = calibrating) }
    }

    fun recordAiScanTelemetry(latencyMs: Long, error: String?) {
        _runtime.update {
            it.copy(
                aiScanCount = if (error == null) it.aiScanCount + 1 else it.aiScanCount,
                aiLatencyMs = if (error == null) latencyMs else it.aiLatencyMs,
                aiLastSuccessMs = if (error == null) System.currentTimeMillis() else it.aiLastSuccessMs,
                aiLastError = error
            )
        }
    }

    fun updateVisionFps(fps: Int) {
        _runtime.update { it.copy(visionFps = fps.coerceIn(0, 240)) }
    }

    fun updateForegroundPackage(packageName: String) {
        _runtime.update { it.copy(currentForegroundPackage = packageName) }
        refreshPackageMatchState()
    }

    fun updateDispatching(dispatching: Boolean) {
        _runtime.update { it.copy(isGestureDispatching = dispatching) }
    }

    fun recordDispatchedDrag(summary: String) {
        _runtime.update {
            it.copy(
                totalDispatchedDrags = it.totalDispatchedDrags + 1,
                lastGestureSummary = summary
            )
        }
    }

    fun updateVisualMatch(matchState: VisualMatchState?) {
        _runtime.update { it.copy(lastMatchState = matchState) }
    }

    fun updateDisplayRefreshHz(hz: Int) {
        _runtime.update { it.copy(displayRefreshHz = hz.coerceIn(30, 240)) }
    }

    fun isPackageAllowed(pkg: String): Boolean {
        val cfg = _config.value
        if (!cfg.strictPackageFilter) return true
        val enabled = cfg.targetPackages.filter { it.enabled }
        // If user has not enabled any package filter yet, allow active foreground apps so AI works immediately
        if (enabled.isEmpty()) return true
        if (pkg.isBlank() || pkg == appContext.packageName) return true
        return enabled.any { it.packageName.equals(pkg, ignoreCase = true) }
    }

    private fun refreshPackageMatchState() {
        val cfg = _config.value
        val enabled = cfg.targetPackages.filter { it.enabled }
        val pkg = _runtime.value.currentForegroundPackage
        val matched = if (!cfg.strictPackageFilter || enabled.isEmpty()) {
            true
        } else if (pkg.isBlank()) {
            false
        } else {
            isPackageAllowed(pkg)
        }
        _runtime.update { it.copy(isPackageMatched = matched) }
    }

    private fun serializeObjectBank(list: List<TrackedObjectEntry>): String {
        val arr = JSONArray()
        list.take(MAX_TRACKED_OBJECTS).forEach { entry ->
            arr.put(
                JSONObject().apply {
                    put("id", entry.id)
                    put("label", entry.label)
                    put("role", entry.role.name)
                    put("range", entry.range.name)
                    put("customRule", entry.customRule)
                    put("photoPath", entry.photoPath ?: JSONObject.NULL)
                    put("enabled", entry.enabled)
                    put("priority", entry.priority)
                }
            )
        }
        return arr.toString()
    }

    private fun deserializeObjectBank(raw: String?): List<TrackedObjectEntry> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until minOf(arr.length(), MAX_TRACKED_OBJECTS)) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val id = obj.optString("id").takeIf { it.isNotBlank() } ?: continue
                    val role = ObjectRole.entries.firstOrNull { it.name == obj.optString("role") }
                        ?: ObjectRole.AIM_HEAD
                    val range = TargetRange.entries.firstOrNull { it.name == obj.optString("range") }
                        ?: TargetRange.ALL_RANGES
                    val photoPath = if (obj.isNull("photoPath")) null else obj.optString("photoPath").takeIf { it.isNotBlank() }
                    add(
                        TrackedObjectEntry(
                            id = id,
                            label = obj.optString("label", "Object #${i + 1}"),
                            role = role,
                            range = range,
                            customRule = obj.optString("customRule", ""),
                            photoPath = photoPath,
                            enabled = obj.optBoolean("enabled", true),
                            priority = obj.optInt("priority", 1)
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun deserializeProfile(raw: String?): AiTrackingProfile? {
        if (raw.isNullOrBlank()) return null
        return runCatching {
            val obj = JSONObject(raw)
            AiTrackingProfile(
                trackSummary = obj.optString("trackSummary"),
                blockSummary = obj.optString("blockSummary"),
                skinInvariantCues = obj.optString("skinInvariantCues"),
                recommendedSwipeMode = obj.optString("recommendedSwipeMode", "DIRECT_HEAD"),
                headAboveBodyOffsetRatio = obj.optDouble("headAboveBodyOffsetRatio", 0.14).toFloat()
            )
        }.getOrNull()
    }

    private fun serializeTrainedFiles(list: List<TrainedFileRecord>): String {
        val arr = JSONArray()
        list.take(20).forEach { rec ->
            arr.put(
                JSONObject().apply {
                    put("id", rec.id)
                    put("fileName", rec.fileName)
                    put("sizeBytes", rec.sizeBytes)
                    put("mimeType", rec.mimeType)
                    put("headsFound", rec.headsFound)
                    put("bodiesFound", rec.bodiesFound)
                    put("blocksFound", rec.blocksFound)
                    put("charactersSummary", rec.charactersSummary)
                    put("headSitAndLandSummary", rec.headSitAndLandSummary)
                    put("shootTriggerSummary", rec.shootTriggerSummary)
                    put("engineBehaviorSummary", rec.engineBehaviorSummary)
                    put("appliedPackage", rec.appliedPackage)
                    put("trainedAtMs", rec.trainedAtMs)
                }
            )
        }
        return arr.toString()
    }

    private fun deserializeTrainedFiles(raw: String?): List<TrainedFileRecord> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until minOf(arr.length(), 20)) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val id = obj.optString("id").takeIf { it.isNotBlank() } ?: continue
                    add(
                        TrainedFileRecord(
                            id = id,
                            fileName = obj.optString("fileName", "Training File"),
                            sizeBytes = obj.optLong("sizeBytes", 0L),
                            mimeType = obj.optString("mimeType", ""),
                            headsFound = obj.optInt("headsFound", 0),
                            bodiesFound = obj.optInt("bodiesFound", 0),
                            blocksFound = obj.optInt("blocksFound", 0),
                            charactersSummary = obj.optString("charactersSummary", ""),
                            headSitAndLandSummary = obj.optString("headSitAndLandSummary", ""),
                            shootTriggerSummary = obj.optString("shootTriggerSummary", ""),
                            engineBehaviorSummary = obj.optString("engineBehaviorSummary", ""),
                            appliedPackage = obj.optString("appliedPackage", ""),
                            trainedAtMs = obj.optLong("trainedAtMs", 0L)
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun serializePackages(list: List<TargetPackageRule>): String {
        return list.joinToString("\n") { "${it.packageName}|${it.label.replace("|", " ")}|${it.enabled}" }
    }

    private fun deserializePackages(raw: String?): List<TargetPackageRule> {
        if (raw.isNullOrBlank()) return emptyList()
        return raw.lines().mapNotNull { line ->
            val parts = line.split("|")
            if (parts.size >= 3 && parts[0].isNotBlank()) {
                TargetPackageRule(
                    packageName = parts[0],
                    label = parts[1],
                    enabled = parts[2].toBooleanStrictOrNull() ?: true
                )
            } else null
        }
    }
}
