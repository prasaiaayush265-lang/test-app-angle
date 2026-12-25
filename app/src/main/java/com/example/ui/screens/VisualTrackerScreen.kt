package com.example.ui.screens

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.R
import com.example.data.AiPromptUiState
import com.example.data.AimOriginMode
import com.example.data.AngleDragConfig
import com.example.data.FileTrainingUiState
import com.example.data.MAX_TRACKED_OBJECTS
import com.example.data.ObjectRole
import com.example.data.RuntimeStatus
import com.example.data.TargetRange
import com.example.data.TemplateSlot
import com.example.data.VisualMatchState
import com.example.domain.PhotoDragMath
import com.example.ui.PendingCropRequest
import com.example.ui.components.FileTrainerCard
import com.example.ui.components.ObjectBankCard
import com.example.ui.components.ScreenshotCropDialog
import com.example.ui.theme.AmberSecondary
import com.example.ui.theme.CrimsonError
import com.example.ui.theme.CyanPrimary
import com.example.ui.theme.EmeraldTertiary
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VisualTrackerScreen(
    config: AngleDragConfig,
    runtime: RuntimeStatus,
    startBitmap: Bitmap?,
    endBitmap: Bitmap?,
    blockBitmap: Bitmap?,
    objectBankBitmaps: Map<String, Bitmap>,
    pendingCrop: PendingCropRequest?,
    aiPromptState: AiPromptUiState,
    fileTrainingState: FileTrainingUiState,
    simulationMatch: VisualMatchState?,
    onPickScreenshotForSlot: (TemplateSlot, Uri) -> Unit,
    onConfirmCropWithPrompts: (TemplateSlot, Bitmap, String, String, String) -> Unit,
    onCancelCrop: () -> Unit,
    onClearPhoto: (TemplateSlot) -> Unit,
    onTrainFromFiles: (List<Uri>, String, String, String, String, String, String, Float) -> Unit,
    onRemoveTrainedFile: (String) -> Unit,
    onClearTrainedFiles: () -> Unit,
    onBatchAddObjects: (List<Uri>, ObjectRole, TargetRange, String) -> Unit,
    onAddRuleObject: (String, ObjectRole, TargetRange, String) -> Unit,
    onToggleObjectEnabled: (String, Boolean) -> Unit,
    onRemoveObjectEntry: (String) -> Unit,
    onClearAllObjects: () -> Unit,
    onActiveRangeChange: (TargetRange) -> Unit,
    onAutoScopeZoomAdaptChange: (Boolean) -> Unit,
    onScopeSensitivityScaleChange: (Float) -> Unit,
    onAimOriginModeChange: (AimOriginMode) -> Unit,
    onSaveCustomAiDirective: (String) -> Unit,
    onAnalyzeWithAi: (String, String, String, String) -> Unit,
    onSavePrompts: (String, String, String) -> Unit,
    onTestDirectAimNow: () -> Unit,
    onAiSemanticTrackingChange: (Boolean) -> Unit,
    onBypassSkinsChange: (Boolean) -> Unit,
    onSkipBodyToHeadChange: (Boolean) -> Unit,
    onSnapOnFireTapChange: (Boolean) -> Unit,
    onBlockBodyAndLegsChange: (Boolean) -> Unit,
    onBlockAllAsideChange: (Boolean) -> Unit,
    onDurationChange: (Long) -> Unit,
    onLongSwipeEnabledChange: (Boolean) -> Unit,
    onLongSwipeDistanceChange: (Float) -> Unit,
    onMultiplierChange: (Float) -> Unit,
    onThresholdChange: (Float) -> Unit,
    onNearMeRadiusChange: (Float) -> Unit,
    onAutoTriggerChange: (Boolean) -> Unit,
    onEnforceEndAboveStartChange: (Boolean) -> Unit,
    onBlockLowerZoneChange: (Float) -> Unit,
    onGuessCorrectionChange: (Boolean) -> Unit,
    onCooldownChange: (Long) -> Unit,
    onToggleOverlay: () -> Unit,
    onOpenCircleAndAppsTab: () -> Unit,
    onStartScreenVision: () -> Unit,
    onStopScreenVision: () -> Unit,
    onRunSimulationFrame: (Int, Int, Float, Float, Float, Float) -> Unit,
    onStopSimulation: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scrollState = rememberScrollState()
    val density = LocalDensity.current

    var customDirectiveDraft by remember(config.customAiDirective) { mutableStateOf(config.customAiDirective) }
    var trackPromptDraft by remember(config.aiTrackPrompt) { mutableStateOf(config.aiTrackPrompt) }
    var blockPromptDraft by remember(config.aiBlockPrompt) { mutableStateOf(config.aiBlockPrompt) }
    var swipePromptDraft by remember(config.aiSwipePrompt) { mutableStateOf(config.aiSwipePrompt) }

    val startPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri -> uri?.let { onPickScreenshotForSlot(TemplateSlot.START, it) } }

    val endPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri -> uri?.let { onPickScreenshotForSlot(TemplateSlot.END, it) } }

    val blockPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri -> uri?.let { onPickScreenshotForSlot(TemplateSlot.BLOCK, it) } }

    pendingCrop?.let { req ->
        ScreenshotCropDialog(
            slot = req.slot,
            sourceBitmap = req.bitmap,
            initialTrackPrompt = trackPromptDraft,
            initialBlockPrompt = blockPromptDraft,
            initialSwipePrompt = swipePromptDraft,
            onConfirmCropWithPrompts = { cropped, track, block, swipe ->
                onConfirmCropWithPrompts(req.slot, cropped, track, block, swipe)
            },
            onDismiss = onCancelCrop
        )
    }

    var isSimulatingMovement by remember { mutableStateOf(false) }
    var arenaSize by remember { mutableStateOf(IntSize.Zero) }

    val infiniteTransition = rememberInfiniteTransition(label = "object_movement")
    val phase by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = (Math.PI * 2.0).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 4800, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "phase"
    )

    val simStartNormX = 0.5f + 0.28f * cos(phase)
    val simStartNormY = 0.54f + 0.16f * sin(phase * 1.5f)
    val simEndNormX = (simStartNormX + 0.04f).coerceIn(0.1f, 0.9f)
    val simEndNormY = (simStartNormY - 0.22f).coerceIn(0.1f, 0.9f)

    LaunchedEffect(isSimulatingMovement, startBitmap, endBitmap, blockBitmap, arenaSize, config.activeRange) {
        if (!isSimulatingMovement) {
            onStopSimulation()
            return@LaunchedEffect
        }
        while (isSimulatingMovement && startBitmap != null && endBitmap != null) {
            if (arenaSize.width > 120 && arenaSize.height > 120) {
                onRunSimulationFrame(
                    arenaSize.width,
                    arenaSize.height,
                    simStartNormX,
                    simStartNormY,
                    simEndNormX,
                    simEndNormY
                )
            }
            delay(120L)
        }
    }

    val enabledBankCount = config.objectBank.count { it.enabled }
    val canStartVision = (startBitmap != null && endBitmap != null) ||
        enabledBankCount > 0 ||
        config.aiSemanticTrackingEnabled ||
        config.savedAiProfile != null

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(scrollState)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Hero Banner: Pure Photo AI Drag + Scopes + 80 Objects
        Card(
            shape = RoundedCornerShape(22.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(152.dp)
            ) {
                val previewPainter = if (LocalInspectionMode.current) {
                    painterResource(R.drawable.img_hero_vector_grid)
                } else null

                AsyncImage(
                    model = R.drawable.img_hero_vector_grid,
                    contentDescription = "Photo AI Drag whole-screen tracker banner",
                    placeholder = previewPainter,
                    error = previewPainter,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(Color(0x660B0E14), Color(0xEB0B0E14))
                            )
                        )
                )
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        StatusChip(
                            label = when {
                                runtime.isVisionTrackingRunning && runtime.visionFps > 0 -> "LIVE ${runtime.visionFps} FPS"
                                runtime.isVisionTrackingRunning -> "AI NON-STOP ${runtime.displayRefreshHz}Hz"
                                else -> "${runtime.displayRefreshHz}Hz READY"
                            },
                            color = if (runtime.isVisionTrackingRunning) EmeraldTertiary else CyanPrimary
                        )
                        StatusChip(
                            label = "$enabledBankCount/$MAX_TRACKED_OBJECTS OBJ • ${config.activeRange.label.substringBefore(" ")}",
                            color = CyanPrimary
                        )
                    }
                    Column {
                        Text(
                            text = "Photo AI Drag",
                            style = MaterialTheme.typography.headlineMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "All ranges & scopes • Up to 80 objects • Always-on AI rules",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        // Quick Launch External Overlay & Non-Stop AI Row
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Button(
                onClick = onToggleOverlay,
                modifier = Modifier
                    .weight(1f)
                    .testTag("toggle_overlay_button"),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (runtime.isOverlayServiceRunning) {
                        MaterialTheme.colorScheme.errorContainer
                    } else {
                        CyanPrimary
                    },
                    contentColor = if (runtime.isOverlayServiceRunning) {
                        MaterialTheme.colorScheme.onErrorContainer
                    } else {
                        MaterialTheme.colorScheme.onPrimary
                    }
                )
            ) {
                Icon(
                    imageVector = if (runtime.isOverlayServiceRunning) Icons.Default.Stop else Icons.Default.Layers,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(if (runtime.isOverlayServiceRunning) "Stop HUD" else "Circle HUD")
            }

            Button(
                onClick = {
                    onSaveCustomAiDirective(customDirectiveDraft)
                    onSavePrompts(trackPromptDraft, blockPromptDraft, swipePromptDraft)
                    if (runtime.isVisionTrackingRunning) onStopScreenVision() else onStartScreenVision()
                },
                enabled = canStartVision || runtime.isVisionTrackingRunning,
                modifier = Modifier
                    .weight(1.25f)
                    .testTag("toggle_screen_vision_button"),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (runtime.isVisionTrackingRunning) {
                        MaterialTheme.colorScheme.errorContainer
                    } else {
                        EmeraldTertiary
                    },
                    contentColor = if (runtime.isVisionTrackingRunning) {
                        MaterialTheme.colorScheme.onErrorContainer
                    } else {
                        MaterialTheme.colorScheme.onTertiary
                    }
                )
            ) {
                Icon(
                    imageVector = if (runtime.isVisionTrackingRunning) Icons.Default.Stop else Icons.Default.Visibility,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(if (runtime.isVisionTrackingRunning) "Stop AI" else "Start Non-Stop AI")
            }
        }

        // Honest Live Working Status & Direct Aim Diagnostics Card
        Card(
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Live Aim & AI Working Check", style = MaterialTheme.typography.titleMedium, color = CyanPrimary)
                    OutlinedButton(
                        onClick = onTestDirectAimNow,
                        modifier = Modifier.testTag("test_direct_aim_btn")
                    ) {
                        Text("Test Direct Aim")
                    }
                }

                DiagnosticLine(
                    ok = runtime.isAccessibilityEnabled,
                    title = "Accessibility Direct Aim",
                    detail = if (runtime.isAccessibilityEnabled) {
                        "ACTIVE — ${runtime.totalDispatchedDrags} drags sent (${runtime.lastGestureSummary})"
                    } else {
                        "OFF — Enable in Circle & Apps tab so AI can move your aim"
                    }
                )
                DiagnosticLine(
                    ok = runtime.isVisionTrackingRunning && runtime.aiLastError == null,
                    title = "Continuous Whole-Screen AI",
                    detail = when {
                        !runtime.isVisionTrackingRunning -> "IDLE — Tap 'Start Non-Stop AI' to follow moving/jumping/crouching heads"
                        runtime.aiLastError != null -> "ERROR: ${runtime.aiLastError}"
                        runtime.aiScanCount > 0 -> "WORKING — ${runtime.aiScanCount} scans (${runtime.aiLatencyMs}ms) • ${runtime.visionFps} FPS"
                        else -> "SCANNING — Waiting for first screen frame..."
                    }
                )
                runtime.lastMatchState?.let { m ->
                    Text(
                        text = "Detected: ${m.detectedRange.label} • Heads locked: ${m.allAimHits.size} • Blocked: ${m.allBlockHits.size} • ${m.aiStatusNote.ifBlank { "Tracking live" }}",
                        style = MaterialTheme.typography.labelSmall,
                        color = EmeraldTertiary
                    )
                }
            }
        }

        // 1 Start Point + 1 End Point (Head) Photo Upload Slots
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            PhotoTemplateSlotCard(
                title = "1. Start Point",
                subtitle = "Body / Origin",
                bitmap = startBitmap,
                accentColor = CyanPrimary,
                testTagPrefix = "start_photo",
                onPick = {
                    startPickerLauncher.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                    )
                },
                onClear = { onClearPhoto(TemplateSlot.START) },
                modifier = Modifier.weight(1f)
            )
            PhotoTemplateSlotCard(
                title = "2. End Point",
                subtitle = "Head Target",
                bitmap = endBitmap,
                accentColor = EmeraldTertiary,
                testTagPrefix = "end_photo",
                onPick = {
                    endPickerLauncher.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                    )
                },
                onClear = { onClearPhoto(TemplateSlot.END) },
                modifier = Modifier.weight(1f)
            )
        }

        // Optional 3rd Slot: Block Region
        Card(
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, CrimsonError.copy(alpha = 0.45f), RoundedCornerShape(18.dp))
        ) {
            Row(
                modifier = Modifier.padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(60.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0xFF080B10))
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    if (blockBitmap != null) {
                        val img = remember(blockBitmap) { blockBitmap.asImageBitmap() }
                        Image(
                            bitmap = img,
                            contentDescription = "Blocked region",
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Crop
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Default.Block,
                            contentDescription = null,
                            tint = CrimsonError.copy(alpha = 0.7f),
                            modifier = Modifier.size(26.dp)
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text("Block Region (Always)", style = MaterialTheme.typography.titleMedium, color = CrimsonError)
                    Text(
                        "Blocks legs/teammates/HUD so aim never pulls down",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (blockBitmap != null) {
                        IconButton(onClick = { onClearPhoto(TemplateSlot.BLOCK) }) {
                            Icon(Icons.Default.DeleteOutline, contentDescription = "Clear blocked part", tint = CrimsonError, modifier = Modifier.size(20.dp))
                        }
                    }
                    OutlinedButton(
                        onClick = {
                            blockPickerLauncher.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                            )
                        },
                        modifier = Modifier.testTag("block_photo_upload_btn")
                    ) {
                        Text(if (blockBitmap == null) "Pick" else "Edit")
                    }
                }
            }
        }

        // Multi-Object Bank (Up to 80 Objects at Once!)
        ObjectBankCard(
            objectBank = config.objectBank,
            objectBitmaps = objectBankBitmaps,
            defaultRange = config.activeRange,
            onBatchAddPhotos = onBatchAddObjects,
            onAddRuleObject = onAddRuleObject,
            onToggleObject = onToggleObjectEnabled,
            onRemoveObject = onRemoveObjectEntry,
            onClearAll = onClearAllObjects
        )

        // 1 GB AI File, ZIP & Code Self-Trainer
        FileTrainerCard(
            trainedFiles = config.trainedFiles,
            targetPackages = config.targetPackages,
            fileTrainingState = fileTrainingState,
            onTrainFromFiles = onTrainFromFiles,
            onRemoveTrainedFile = onRemoveTrainedFile,
            onClearTrainedFiles = onClearTrainedFiles
        )

        // Zoom Scopes, All-Range Tracking & Aim Origin Card
        Card(
            shape = RoundedCornerShape(22.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.ZoomIn, contentDescription = null, tint = EmeraldTertiary)
                    Spacer(Modifier.width(8.dp))
                    Text("Scopes & All-Range Tracking", style = MaterialTheme.typography.titleLarge)
                }

                Text(
                    "Tracks targets across close/short range, mid range, long range, and when zoomed inside 2x/4x/6x/8x scopes.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    TargetRange.entries.forEach { range ->
                        FilterChip(
                            selected = config.activeRange == range,
                            onClick = { onActiveRangeChange(range) },
                            label = { Text(range.label, style = MaterialTheme.typography.labelSmall) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = EmeraldTertiary.copy(alpha = 0.22f),
                                selectedLabelColor = EmeraldTertiary
                            )
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Auto Scope Zoom Sensitivity Adapt", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Automatically scales drag pull when zoomed into scopes so aim stops cleanly on Head",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = config.autoScopeZoomAdapt,
                        onCheckedChange = onAutoScopeZoomAdaptChange,
                        modifier = Modifier.testTag("scope_adapt_switch")
                    )
                }

                if (config.autoScopeZoomAdapt) {
                    PrecisionSliderRow(
                        label = "Scope / Zoom Drag Scale",
                        valueText = "${String.format("%.2f", config.scopeSensitivityScale)}×",
                        value = config.scopeSensitivityScale,
                        range = 0.25f..2.0f,
                        onValueChange = onScopeSensitivityScaleChange
                    )
                }

                Text("Where Aim Drag Starts From:", style = MaterialTheme.typography.labelLarge, color = AmberSecondary)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    AimOriginMode.entries.forEach { origin ->
                        FilterChip(
                            selected = config.aimOriginMode == origin,
                            onClick = { onAimOriginModeChange(origin) },
                            label = { Text(origin.label, style = MaterialTheme.typography.labelSmall) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = CyanPrimary.copy(alpha = 0.22f),
                                selectedLabelColor = CyanPrimary
                            )
                        )
                    }
                }
            }
        }

        // Custom AI Always-On Rulebook + Portable Data Card
        Card(
            shape = RoundedCornerShape(22.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.AutoAwesome, contentDescription = null, tint = Color(0xFFA855F7))
                    Spacer(Modifier.width(8.dp))
                    Text("Custom AI (Aim & Block All Time)", style = MaterialTheme.typography.titleLarge)
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Continuous AI Whole-Screen Module", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Follows your custom Aim & Block rules non-stop across all ranges and skins",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = config.aiSemanticTrackingEnabled,
                        onCheckedChange = onAiSemanticTrackingChange,
                        modifier = Modifier.testTag("ai_semantic_switch")
                    )
                }

                OutlinedTextField(
                    value = customDirectiveDraft,
                    onValueChange = { customDirectiveDraft = it },
                    label = { Text("Always-On Custom AI Rule (Where to AIM & BLOCK all time)") },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("custom_ai_directive_input")
                )

                OutlinedTextField(
                    value = trackPromptDraft,
                    onValueChange = { trackPromptDraft = it },
                    label = { Text("Track Prompt (Short/Mid/Long/Scope, any skin)") },
                    maxLines = 2,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("ai_track_prompt_input")
                )

                OutlinedTextField(
                    value = blockPromptDraft,
                    onValueChange = { blockPromptDraft = it },
                    label = { Text("Block All Time Prompt (legs, teammates, UI)") },
                    maxLines = 2,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("ai_block_prompt_input")
                )

                OutlinedTextField(
                    value = swipePromptDraft,
                    onValueChange = { swipePromptDraft = it },
                    label = { Text("Aim & Swipe Rule") },
                    maxLines = 2,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("ai_swipe_prompt_input")
                )

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    AssistChip(
                        onClick = {
                            customDirectiveDraft = "Always aim dead-center head across 1x/2x/4x/8x scope and short/mid/long range; skip chest/body and block teammates, downed targets, and HUD buttons all time."
                            trackPromptDraft = "Track enemy head & body across short, mid, long, and zoomed scope views, ignoring skin/outfit changes"
                            blockPromptDraft = "Block teammates, knocked players, legs, feet, shadows, and HUD buttons all time"
                            swipePromptDraft = "Skip body and snap straight to head cleanly"
                        },
                        label = { Text("All-Range Head Rule", style = MaterialTheme.typography.labelSmall) }
                    )
                    AssistChip(
                        onClick = {
                            onSaveCustomAiDirective(customDirectiveDraft)
                            onSavePrompts(trackPromptDraft, blockPromptDraft, swipePromptDraft)
                        },
                        label = { Text("Apply Rules Now", style = MaterialTheme.typography.labelSmall) }
                    )
                }

                Button(
                    onClick = {
                        onAnalyzeWithAi(trackPromptDraft, blockPromptDraft, swipePromptDraft, customDirectiveDraft)
                    },
                    enabled = aiPromptState !is AiPromptUiState.Loading,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("analyze_ai_prompt_btn"),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFFA855F7),
                        contentColor = Color.White
                    )
                ) {
                    if (aiPromptState is AiPromptUiState.Loading || aiPromptState is AiPromptUiState.Streaming) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = Color.White
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("Saving AI Rulebook & Target Data...")
                    } else {
                        Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Calibrate & Save Portable AI Data")
                    }
                }

                val savedToShow = when (aiPromptState) {
                    is AiPromptUiState.Success -> aiPromptState.profile
                    else -> config.savedAiProfile
                }

                when (aiPromptState) {
                    is AiPromptUiState.Streaming -> {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "Learning multi-range signature: ${aiPromptState.partialText.take(160)}...",
                                style = MaterialTheme.typography.labelSmall,
                                color = CyanPrimary,
                                modifier = Modifier.padding(10.dp)
                            )
                        }
                    }
                    is AiPromptUiState.Error -> {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.errorContainer,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = aiPromptState.message,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.padding(12.dp)
                            )
                        }
                    }
                    else -> Unit
                }

                savedToShow?.let { p ->
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = EmeraldTertiary.copy(alpha = 0.14f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, EmeraldTertiary.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text("Saved Portable Target Data (Tracks Anywhere)", style = MaterialTheme.typography.titleMedium, color = EmeraldTertiary)
                            Text("Track: ${p.trackSummary}", style = MaterialTheme.typography.bodyMedium)
                            Text("Block: ${p.blockSummary}", style = MaterialTheme.typography.bodyMedium)
                            Text("Skin/Scope Cues: ${p.skinInvariantCues}", style = MaterialTheme.typography.bodyMedium, color = CyanPrimary)
                            Text(
                                "Mode: ${p.recommendedSwipeMode} • Head Ratio: ${(config.learnedHeadOffsetYRatio * 100).roundToInt()}%",
                                style = MaterialTheme.typography.labelSmall,
                                color = AmberSecondary
                            )
                        }
                    }
                }
            }
        }

        // Aim, Drag & Swipe Controls Card
        Card(
            shape = RoundedCornerShape(22.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Tune, contentDescription = null, tint = CyanPrimary)
                    Spacer(Modifier.width(8.dp))
                    Text("Aim, Drag & Swipe Controls", style = MaterialTheme.typography.titleLarge)
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Skip Body → Drag Direct to Head", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Automatically skips body & drags straight to Head when your aim is inconsistent",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = config.skipBodyToHead,
                        onCheckedChange = onSkipBodyToHeadChange,
                        modifier = Modifier.testTag("skip_body_head_switch")
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Put Aim on Head Whenever I Fire", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Reads your screen and immediately locks aim onto Head whenever Fire is tapped or dragged",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = config.snapOnFireTap,
                        onCheckedChange = onSnapOnFireTapChange,
                        modifier = Modifier.testTag("snap_on_fire_fire_switch")
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Always Block Body & Legs", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Locks out Chest/Body and Legs/Feet underneath target so aim never drops off Head",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = config.blockBodyAndLegsAlways,
                        onCheckedChange = onBlockBodyAndLegsChange,
                        modifier = Modifier.testTag("block_body_legs_switch")
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Block All Regions Aside Target", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Blocks left/right side flanks and UI clutter beside target so AI locks only Head",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = config.blockAllRegionsAsideTarget,
                        onCheckedChange = onBlockAllAsideChange,
                        modifier = Modifier.testTag("block_aside_switch")
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Bypass All Skins & Colors", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Matches structural silhouette + AI anatomy so outfit/skin swaps stay locked",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = config.bypassAllSkins,
                        onCheckedChange = onBypassSkinsChange,
                        modifier = Modifier.testTag("bypass_skins_switch")
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Inconsistent Aim Guess-Lock", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Uses saved Body→Head proportions + velocity when target moves fast",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = config.enableGuessCorrection,
                        onCheckedChange = onGuessCorrectionChange,
                        modifier = Modifier.testTag("guess_correction_switch")
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Keep Head Above Body", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Never pulls down toward legs when scanning",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = config.enforceEndAboveStart,
                        onCheckedChange = onEnforceEndAboveStartChange,
                        modifier = Modifier.testTag("enforce_head_above_body_switch")
                    )
                }

                PrecisionSliderRow(
                    label = "Drag Speed (60 / 120 FPS)",
                    valueText = "${config.dragDurationMs} ms",
                    value = config.dragDurationMs.toFloat(),
                    range = 8f..300f,
                    onValueChange = { onDurationChange(it.roundToInt().toLong()) }
                )

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf(
                        10L to "120 FPS (10ms)",
                        20L to "60 FPS (20ms)",
                        40L to "Fast (40ms)",
                        90L to "Smooth (90ms)"
                    ).forEach { (ms, label) ->
                        FilterChip(
                            selected = abs(config.dragDurationMs - ms) <= 2L,
                            onClick = { onDurationChange(ms) },
                            label = { Text(label, style = MaterialTheme.typography.labelSmall) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = EmeraldTertiary.copy(alpha = 0.22f),
                                selectedLabelColor = EmeraldTertiary
                            )
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Extend Long Drag Swipe", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Extends short circle swipes to custom reach along Head line",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = config.longSwipeEnabled,
                        onCheckedChange = onLongSwipeEnabledChange,
                        modifier = Modifier.testTag("long_swipe_switch")
                    )
                }

                if (config.longSwipeEnabled) {
                    PrecisionSliderRow(
                        label = "Long Swipe Reach",
                        valueText = "${config.longSwipeDistanceDp.roundToInt()} dp",
                        value = config.longSwipeDistanceDp,
                        range = 80f..540f,
                        onValueChange = onLongSwipeDistanceChange
                    )
                }

                PrecisionSliderRow(
                    label = "Swipe Distance Multiplier",
                    valueText = "${String.format("%.2f", config.distanceMultiplier)}×",
                    value = config.distanceMultiplier,
                    range = 0.5f..2.5f,
                    onValueChange = onMultiplierChange
                )
            }
        }

        // Moving Object & Scope Range Test Bench
        Card(
            shape = RoundedCornerShape(22.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Radar, contentDescription = null, tint = AmberSecondary)
                        Spacer(Modifier.width(8.dp))
                        Text("Live Range & Head-Lock Test", style = MaterialTheme.typography.titleMedium)
                    }
                    OutlinedButton(
                        onClick = { isSimulatingMovement = !isSimulatingMovement },
                        enabled = startBitmap != null && endBitmap != null,
                        modifier = Modifier.testTag("toggle_vision_sim_button")
                    ) {
                        Icon(
                            imageVector = if (isSimulatingMovement) Icons.Default.Stop else Icons.Default.PlayArrow,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(if (isSimulatingMovement) "Stop" else "Test Motion")
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(210.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color(0xFF080B10))
                        .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(16.dp))
                        .onSizeChanged { arenaSize = it }
                ) {
                    val nearRadiusPx = with(density) { config.nearMeRadiusDp.dp.toPx() }
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val center = Offset(size.width / 2f, size.height / 2f)
                        drawCircle(
                            color = CyanPrimary.copy(alpha = 0.25f),
                            radius = nearRadiusPx.coerceAtMost(size.minDimension * 0.48f),
                            center = center,
                            style = Stroke(
                                width = 3f,
                                pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 8f), 0f)
                            )
                        )
                    }

                    if (isSimulatingMovement && startBitmap != null && endBitmap != null && arenaSize.width > 0) {
                        val sizeFraction = when (config.activeRange) {
                            TargetRange.LONG_RANGE -> 0.075f
                            TargetRange.MID_RANGE -> 0.12f
                            TargetRange.SHORT_RANGE, TargetRange.SCOPED_ZOOM -> 0.22f
                            TargetRange.ALL_RANGES -> 0.14f
                        }
                        val targetDim = (arenaSize.width * sizeFraction).roundToInt().coerceIn(22, 128)
                        val startImg = remember(startBitmap) { startBitmap.asImageBitmap() }
                        val endImg = remember(endBitmap) { endBitmap.asImageBitmap() }
                        val sx = (simStartNormX * arenaSize.width - targetDim / 2f)
                            .coerceIn(0f, (arenaSize.width - targetDim).toFloat()).roundToInt()
                        val sy = (simStartNormY * arenaSize.height - targetDim / 2f)
                            .coerceIn(0f, (arenaSize.height - targetDim).toFloat()).roundToInt()
                        val ex = (simEndNormX * arenaSize.width - targetDim / 2f)
                            .coerceIn(0f, (arenaSize.width - targetDim).toFloat()).roundToInt()
                        val ey = (simEndNormY * arenaSize.height - targetDim / 2f)
                            .coerceIn(0f, (arenaSize.height - targetDim).toFloat()).roundToInt()

                        Image(
                            bitmap = startImg,
                            contentDescription = "Moving start point",
                            modifier = Modifier
                                .offset { IntOffset(sx, sy) }
                                .size(with(density) { targetDim.toDp() }),
                            contentScale = ContentScale.Crop
                        )
                        Image(
                            bitmap = endImg,
                            contentDescription = "Moving head point",
                            modifier = Modifier
                                .offset { IntOffset(ex, ey) }
                                .size(with(density) { targetDim.toDp() }),
                            contentScale = ContentScale.Crop
                        )
                        if (blockBitmap != null) {
                            val blkImg = remember(blockBitmap) { blockBitmap.asImageBitmap() }
                            val by = (sy + (targetDim * 1.15f).roundToInt())
                                .coerceIn(0, (arenaSize.height - targetDim).coerceAtLeast(0))
                            Image(
                                bitmap = blkImg,
                                contentDescription = "Moving blocked region",
                                modifier = Modifier
                                    .offset { IntOffset(sx, by) }
                                    .size(with(density) { targetDim.toDp() }),
                                contentScale = ContentScale.Crop
                            )
                        }
                    }

                    val activeMatch = simulationMatch ?: runtime.lastMatchState
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        activeMatch?.allBlockHits?.forEach { b ->
                            val topLeft = Offset(b.xPx - b.widthPx / 2f, b.yPx - b.heightPx / 2f)
                            val rectSize = Size(b.widthPx, b.heightPx)
                            drawRect(
                                color = CrimsonError.copy(alpha = 0.18f),
                                topLeft = topLeft,
                                size = rectSize
                            )
                            drawRect(
                                color = CrimsonError,
                                topLeft = topLeft,
                                size = rectSize,
                                style = Stroke(width = 3.5f)
                            )
                        }
                        activeMatch?.allAimHits?.forEach { a ->
                            drawRect(
                                color = EmeraldTertiary.copy(alpha = 0.65f),
                                topLeft = Offset(a.xPx - a.widthPx / 2f, a.yPx - a.heightPx / 2f),
                                size = Size(a.widthPx, a.heightPx),
                                style = Stroke(width = 2.5f)
                            )
                        }
                        val s = activeMatch?.startMatch
                        val e = activeMatch?.endMatch
                        if (s != null) {
                            drawRect(
                                color = CyanPrimary,
                                topLeft = Offset(s.xPx - s.widthPx / 2f, s.yPx - s.heightPx / 2f),
                                size = Size(s.widthPx, s.heightPx),
                                style = Stroke(width = 4f)
                            )
                        }
                        if (e != null) {
                            drawRect(
                                color = EmeraldTertiary,
                                topLeft = Offset(e.xPx - e.widthPx / 2f, e.yPx - e.heightPx / 2f),
                                size = Size(e.widthPx, e.heightPx),
                                style = Stroke(width = 4.5f)
                            )
                            val originX = if (config.aimOriginMode == AimOriginMode.BODY_START && s != null) {
                                s.xPx
                            } else if (config.aimOriginMode == AimOriginMode.SCREEN_CROSSHAIR) {
                                size.width * 0.5f
                            } else {
                                size.width * 0.5f
                            }
                            val originY = if (config.aimOriginMode == AimOriginMode.BODY_START && s != null) {
                                s.yPx
                            } else if (config.aimOriginMode == AimOriginMode.SCREEN_CROSSHAIR) {
                                size.height * 0.5f
                            } else {
                                size.height * 0.85f
                            }
                            val vec = PhotoDragMath.computeDirectDrag(
                                startX = originX,
                                startY = originY,
                                endX = e.xPx,
                                endY = e.yPx,
                                distanceMultiplier = config.distanceMultiplier,
                                minDistancePx = 0f,
                                skippedBodyToHead = config.skipBodyToHead,
                                detectedRange = activeMatch.detectedRange,
                                autoScopeZoomAdapt = config.autoScopeZoomAdapt,
                                scopeSensitivityScale = config.scopeSensitivityScale
                            )
                            drawLine(
                                color = if (activeMatch.isNearMe) EmeraldTertiary else Color.Gray,
                                start = Offset(vec.startX, vec.startY),
                                end = Offset(vec.targetEndX, vec.targetEndY),
                                strokeWidth = 5f,
                                cap = StrokeCap.Round
                            )
                        }
                    }

                    val statusMsg = when {
                        startBitmap == null || endBitmap == null ->
                            "Upload Start & End (Head) photos above to test"
                        simulationMatch?.endMatch != null ->
                            if (simulationMatch.endMatch?.isGuessCorrected == true) {
                                "AUTO-AIM HEAD LOCK (${simulationMatch.detectedRange.label})"
                            } else {
                                "${simulationMatch.detectedRange.label} LOCK (${String.format("%.0f%%", (simulationMatch.endMatch?.confidence ?: 0f) * 100)})"
                            }
                        isSimulatingMovement -> "Scanning ${config.activeRange.label}..."
                        else -> "Tap 'Test Motion' to verify ${config.activeRange.label}"
                    }
                    Surface(
                        color = Color(0xCC0B0E14),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(8.dp)
                    ) {
                        Text(
                            text = statusMsg,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (simulationMatch?.endMatch != null) EmeraldTertiary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }
                }
            }
        }

        // Proximity, Threshold & Auto-Drag Tuning Card
        Card(
            shape = RoundedCornerShape(22.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Shield, contentDescription = null, tint = EmeraldTertiary)
                    Spacer(Modifier.width(8.dp))
                    Text("Detection & Auto-Aim Tuning", style = MaterialTheme.typography.titleLarge)
                }

                PrecisionSliderRow(
                    label = "Near-Me Zone Radius",
                    valueText = "${config.nearMeRadiusDp.roundToInt()} dp",
                    value = config.nearMeRadiusDp,
                    range = 60f..650f,
                    onValueChange = onNearMeRadiusChange
                )

                PrecisionSliderRow(
                    label = "Match Confidence",
                    valueText = "${(config.visionMatchThreshold * 100).roundToInt()}%",
                    value = config.visionMatchThreshold,
                    range = 0.35f..0.95f,
                    onValueChange = onThresholdChange
                )

                PrecisionSliderRow(
                    label = "Block Bottom Leg Zone",
                    valueText = "${(config.blockLowerZoneRatio * 100).roundToInt()}%",
                    value = config.blockLowerZoneRatio,
                    range = 0f..0.55f,
                    onValueChange = onBlockLowerZoneChange
                )

                PrecisionSliderRow(
                    label = "Trigger Cooldown",
                    valueText = "${config.triggerCooldownMs} ms",
                    value = config.triggerCooldownMs.toFloat(),
                    range = 25f..1500f,
                    onValueChange = { onCooldownChange(it.roundToInt().toLong()) }
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Always Follow Head with Crosshair", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Hands-free 60 FPS crosshair tracking onto moving, jumping, and crouching character Heads",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = config.autoTriggerOnMatch,
                        onCheckedChange = onAutoTriggerChange,
                        modifier = Modifier.testTag("auto_trigger_switch")
                    )
                }

                OutlinedButton(
                    onClick = onOpenCircleAndAppsTab,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.CenterFocusStrong, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Configure 1 Circle Button & Target Apps (${config.targetPackages.count { it.enabled }})")
                }
            }
        }
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun DiagnosticLine(
    ok: Boolean,
    title: String,
    detail: String
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(
            imageVector = if (ok) Icons.Default.CheckCircle else Icons.Default.WarningAmber,
            contentDescription = null,
            tint = if (ok) EmeraldTertiary else AmberSecondary,
            modifier = Modifier.size(18.dp)
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.labelLarge)
            Text(detail, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun PhotoTemplateSlotCard(
    title: String,
    subtitle: String,
    bitmap: Bitmap?,
    accentColor: Color,
    testTagPrefix: String,
    onPick: () -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = modifier.border(1.dp, accentColor.copy(alpha = 0.45f), RoundedCornerShape(18.dp))
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleMedium, color = accentColor)
                    Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (bitmap != null) {
                    IconButton(
                        onClick = onClear,
                        modifier = Modifier.testTag("${testTagPrefix}_clear_btn")
                    ) {
                        Icon(
                            imageVector = Icons.Default.DeleteOutline,
                            contentDescription = "Clear photo",
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(112.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0xFF080B10))
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center
            ) {
                if (bitmap != null) {
                    val img = remember(bitmap) { bitmap.asImageBitmap() }
                    Image(
                        bitmap = img,
                        contentDescription = title,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop
                    )
                } else {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            imageVector = Icons.Default.AddPhotoAlternate,
                            contentDescription = null,
                            tint = accentColor.copy(alpha = 0.7f),
                            modifier = Modifier.size(32.dp)
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "Pick screenshot",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            Button(
                onClick = onPick,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("${testTagPrefix}_upload_btn"),
                colors = ButtonDefaults.buttonColors(
                    containerColor = accentColor.copy(alpha = 0.18f),
                    contentColor = accentColor
                )
            ) {
                Text(if (bitmap == null) "Upload & Crop" else "Re-Crop", fontWeight = FontWeight.SemiBold)
            }
        }
    }
}
