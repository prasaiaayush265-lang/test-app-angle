package com.example.data

const val MAX_TRACKED_OBJECTS = 80
const val MAX_TRAINING_FILE_BYTES = 1L * 1024L * 1024L * 1024L // 1 GB

enum class SnapTargetMode(val label: String) {
    SKIP_BODY_TO_HEAD("Skip Body → Direct Head"),
    START_TO_END("Start → End Point"),
    DIRECT_PASS_THROUGH("Free Touch (No Snap)")
}

enum class ObjectRole(val label: String) {
    AIM_HEAD("Aim Target (Head/Core)"),
    AIM_BODY("Origin (Body/Base)"),
    BLOCK("Block / Ignore Always")
}

enum class TargetRange(val label: String) {
    ALL_RANGES("All Ranges (Auto)"),
    SHORT_RANGE("Short / Close"),
    MID_RANGE("Mid Range"),
    LONG_RANGE("Long Range"),
    SCOPED_ZOOM("Scope / Zoom (2x–8x)")
}

enum class AimOriginMode(val label: String) {
    CIRCLE_BUTTON("From Circle Button"),
    SCREEN_CROSSHAIR("From Screen Crosshair"),
    BODY_START("From Body Start")
}

data class TrackedObjectEntry(
    val id: String,
    val label: String,
    val role: ObjectRole = ObjectRole.AIM_HEAD,
    val range: TargetRange = TargetRange.ALL_RANGES,
    val customRule: String = "",
    val photoPath: String? = null,
    val enabled: Boolean = true,
    val priority: Int = 1
)

data class TargetPackageRule(
    val packageName: String,
    val label: String,
    val enabled: Boolean = true
)

data class AiTrackingProfile(
    val trackSummary: String,
    val blockSummary: String,
    val skinInvariantCues: String,
    val recommendedSwipeMode: String,
    val headAboveBodyOffsetRatio: Float = 0.14f
)

data class TrainedFileRecord(
    val id: String,
    val fileName: String,
    val sizeBytes: Long,
    val mimeType: String,
    val headsFound: Int,
    val bodiesFound: Int,
    val blocksFound: Int = 0,
    val charactersSummary: String,
    val headSitAndLandSummary: String = "",
    val shootTriggerSummary: String = "",
    val engineBehaviorSummary: String = "",
    val appliedPackage: String = "",
    val trainedAtMs: Long
)

sealed interface AiPromptUiState {
    data object Idle : AiPromptUiState
    data object Loading : AiPromptUiState
    data class Streaming(val partialText: String) : AiPromptUiState
    data class Success(val profile: AiTrackingProfile) : AiPromptUiState
    data class Error(val message: String) : AiPromptUiState
}

sealed interface FileTrainingUiState {
    data object Idle : FileTrainingUiState
    data class Processing(val statusText: String) : FileTrainingUiState
    data class Streaming(val partialText: String) : FileTrainingUiState
    data class Success(
        val summary: String,
        val headsFound: Int,
        val bodiesFound: Int,
        val blocksFound: Int = 0,
        val headSitAndLand: String = "",
        val shootSummary: String = "",
        val engineSummary: String = "",
        val appliedPackage: String = ""
    ) : FileTrainingUiState
    data class Error(val message: String) : FileTrainingUiState
}

data class AngleDragConfig(
    val dragDurationMs: Long = 20L,
    val distanceMultiplier: Float = 1.0f,
    val longSwipeEnabled: Boolean = false,
    val longSwipeDistanceDp: Float = 220f,
    val littleSwipeThresholdPx: Float = 5f,
    val strictPackageFilter: Boolean = true,
    val targetPackages: List<TargetPackageRule> = emptyList(),
    val startPhotoPath: String? = null,
    val endPhotoPath: String? = null,
    val blockPhotoPath: String? = null,
    val objectBank: List<TrackedObjectEntry> = emptyList(),
    val activeRange: TargetRange = TargetRange.ALL_RANGES,
    val autoScopeZoomAdapt: Boolean = true,
    val scopeSensitivityScale: Float = 0.78f,
    val aimOriginMode: AimOriginMode = AimOriginMode.SCREEN_CROSSHAIR,
    val visionMatchThreshold: Float = 0.56f,
    val nearMeRadiusDp: Float = 420f,
    val autoTriggerOnMatch: Boolean = true,
    val snapOnFireTap: Boolean = true,
    val skipBodyToHead: Boolean = true,
    val blockBodyAndLegsAlways: Boolean = true,
    val blockAllRegionsAsideTarget: Boolean = true,
    val enforceEndAboveStart: Boolean = true,
    val blockLowerZoneRatio: Float = 0.25f,
    val enableGuessCorrection: Boolean = true,
    val bypassAllSkins: Boolean = true,
    val aiSemanticTrackingEnabled: Boolean = true,
    val aiTrackPrompt: String = "Track ANY character's Head continuously across standing, running, jumping, crouching, prone, and all activities across short, mid, long, and zoomed scope ranges, bypassing any skin or outfit changes",
    val aiBlockPrompt: String = "Strictly block Body, Chest, Legs, Feet, and ALL surrounding regions aside from the Head target all time",
    val aiSwipePrompt: String = "Keep crosshair locked onto moving/jumping/crouching Head continuously, and snap straight to Head whenever firing",
    val customAiDirective: String = "Always read whole screen, track every moving/jumping/crouching character's Head, steer crosshair directly onto nearest Head, and block Body, Legs, and side clutter all time.",
    val savedAiProfile: AiTrackingProfile? = null,
    val learnedHeadOffsetXRatio: Float = 0.0f,
    val learnedHeadOffsetYRatio: Float = -0.14f,
    val triggerCooldownMs: Long = 55L,
    val overlayPadSizeDp: Float = 136f,
    val overlayPadOpacity: Float = 0.0f,
    val overlayInvisibleMode: Boolean = true,
    val overlayPassThroughMode: Boolean = false,
    val circleTriggerShape: Boolean = true,
    val instantSnapOnCircleDrag: Boolean = true,
    val snapTargetMode: SnapTargetMode = SnapTargetMode.SKIP_BODY_TO_HEAD,
    val trainedFiles: List<TrainedFileRecord> = emptyList()
)

data class MatchedPoint(
    val xPx: Float,
    val yPx: Float,
    val widthPx: Float,
    val heightPx: Float,
    val confidence: Float,
    val isGuessCorrected: Boolean = false,
    val isAiLocked: Boolean = false,
    val label: String = "",
    val objectId: String = ""
)

data class VisualMatchState(
    val startMatch: MatchedPoint? = null,
    val endMatch: MatchedPoint? = null,
    val blockedMatch: MatchedPoint? = null,
    val allAimHits: List<MatchedPoint> = emptyList(),
    val allBlockHits: List<MatchedPoint> = emptyList(),
    val activeObjectCount: Int = 0,
    val detectedRange: TargetRange = TargetRange.ALL_RANGES,
    val distanceBetweenPx: Float = 0f,
    val isNearMe: Boolean = false,
    val frameWidth: Int = 0,
    val frameHeight: Int = 0,
    val aiStatusNote: String = "",
    val timestampMs: Long = 0L
)

data class RuntimeStatus(
    val isAccessibilityEnabled: Boolean = false,
    val isOverlayPermissionGranted: Boolean = false,
    val isNotificationPermissionGranted: Boolean = true,
    val isOverlayServiceRunning: Boolean = false,
    val isVisionTrackingRunning: Boolean = false,
    val isAiCalibrating: Boolean = false,
    val isGestureDispatching: Boolean = false,
    val displayRefreshHz: Int = 60,
    val visionFps: Int = 0,
    val aiScanCount: Int = 0,
    val aiLatencyMs: Long = 0L,
    val aiLastSuccessMs: Long = 0L,
    val aiLastError: String? = null,
    val currentForegroundPackage: String = "",
    val isPackageMatched: Boolean = false,
    val totalDispatchedDrags: Int = 0,
    val lastGestureSummary: String = "Ready — Photo AI Drag (all ranges + up to 80 objects)",
    val lastMatchState: VisualMatchState? = null
)
