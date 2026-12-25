package com.example

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.service.FloatingOverlayService
import com.example.service.ScreenTrackingService
import com.example.ui.MainViewModel
import com.example.ui.screens.PackageScopeScreen
import com.example.ui.screens.VisualTrackerScreen
import com.example.ui.theme.AngleDragTheme

enum class AppDestination(val route: String, val label: String) {
    PHOTO_AI("photo_ai", "Photo AI Drag"),
    CIRCLE_APPS("circle_apps", "Circle & Apps")
}

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Configure Firebase App Check with launch intent before any UI or Firebase calls
        configureAppCheck(this, intent)

        enableEdgeToEdge()
        setContent {
            AngleDragTheme {
                PhotoAiDragAppShell(viewModel = viewModel)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshSystemPermissions()
    }
}

@Composable
private fun PhotoAiDragAppShell(viewModel: MainViewModel) {
    val context = LocalContext.current
    val config by viewModel.config.collectAsStateWithLifecycle()
    val runtime by viewModel.runtime.collectAsStateWithLifecycle()
    val startBmp by viewModel.startTemplateBitmap.collectAsStateWithLifecycle()
    val endBmp by viewModel.endTemplateBitmap.collectAsStateWithLifecycle()
    val blockBmp by viewModel.blockTemplateBitmap.collectAsStateWithLifecycle()
    val objectBankBitmaps by viewModel.objectBankBitmaps.collectAsStateWithLifecycle()
    val pendingCrop by viewModel.pendingCrop.collectAsStateWithLifecycle()
    val aiPromptState by viewModel.aiPromptState.collectAsStateWithLifecycle()
    val fileTrainingState by viewModel.fileTrainingState.collectAsStateWithLifecycle()
    val simMatch by viewModel.sandboxSimulationMatch.collectAsStateWithLifecycle()
    val bannerMsg by viewModel.statusBannerMessage.collectAsStateWithLifecycle()

    var currentTab by rememberSaveable { mutableStateOf(AppDestination.PHOTO_AI) }
    val snackbarHostState = remember { SnackbarHostState() }

    if (currentTab != AppDestination.PHOTO_AI) {
        BackHandler { currentTab = AppDestination.PHOTO_AI }
    }

    LaunchedEffect(bannerMsg) {
        bannerMsg?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            viewModel.dismissBanner()
        }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ -> viewModel.refreshSystemPermissions() }

    val mediaProjectionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val data = result.data
        if (result.resultCode == Activity.RESULT_OK && data != null) {
            val intent = Intent(context, ScreenTrackingService::class.java).apply {
                putExtra(ScreenTrackingService.EXTRA_RESULT_CODE, result.resultCode)
                putExtra(ScreenTrackingService.EXTRA_DATA_INTENT, data)
            }
            ContextCompat.startForegroundService(context, intent)
        }
    }

    val startOverlayOrRequest: () -> Unit = {
        if (!Settings.canDrawOverlays(context)) {
            openOverlaySettings(context)
        } else {
            ensureNotificationPermissionIfNeeded(context) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
            val intent = Intent(context, FloatingOverlayService::class.java)
            if (runtime.isOverlayServiceRunning) {
                intent.action = FloatingOverlayService.ACTION_STOP
                context.startService(intent)
            } else {
                ContextCompat.startForegroundService(context, intent)
            }
        }
    }

    val startScreenVision: () -> Unit = {
        ensureNotificationPermissionIfNeeded(context) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        val mpm = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        mediaProjectionLauncher.launch(mpm.createScreenCaptureIntent())
    }

    val stopScreenVision: () -> Unit = {
        val intent = Intent(context, ScreenTrackingService::class.java).apply {
            action = ScreenTrackingService.ACTION_STOP
        }
        context.startService(intent)
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useNavRail = maxWidth >= 600.dp

        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = MaterialTheme.colorScheme.background,
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            bottomBar = {
                if (!useNavRail) {
                    NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                        AppDestination.entries.forEach { dest ->
                            NavigationBarItem(
                                selected = currentTab == dest,
                                onClick = { currentTab = dest },
                                icon = { Icon(destinationIcon(dest), contentDescription = dest.label) },
                                label = { Text(dest.label) },
                                modifier = Modifier.testTag("nav_${dest.route}")
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (useNavRail) {
                    NavigationRail(containerColor = MaterialTheme.colorScheme.surface) {
                        AppDestination.entries.forEach { dest ->
                            NavigationRailItem(
                                selected = currentTab == dest,
                                onClick = { currentTab = dest },
                                icon = { Icon(destinationIcon(dest), contentDescription = dest.label) },
                                label = { Text(dest.label) },
                                modifier = Modifier.testTag("nav_rail_${dest.route}")
                            )
                        }
                    }
                }

                when (currentTab) {
                    AppDestination.PHOTO_AI -> VisualTrackerScreen(
                        config = config,
                        runtime = runtime,
                        startBitmap = startBmp,
                        endBitmap = endBmp,
                        blockBitmap = blockBmp,
                        objectBankBitmaps = objectBankBitmaps,
                        pendingCrop = pendingCrop,
                        aiPromptState = aiPromptState,
                        fileTrainingState = fileTrainingState,
                        simulationMatch = simMatch,
                        onPickScreenshotForSlot = viewModel::startPhotoCropFromUri,
                        onConfirmCropWithPrompts = viewModel::confirmCroppedTemplateWithPrompts,
                        onCancelCrop = viewModel::cancelCrop,
                        onClearPhoto = viewModel::clearTemplatePhoto,
                        onTrainFromFiles = { uris, code, hint, pkg, prompt, hook, block, speed ->
                            viewModel.trainAiFromFiles(uris, code, hint, pkg, prompt, hook, block, speed)
                        },
                        onRemoveTrainedFile = viewModel::removeTrainedFile,
                        onClearTrainedFiles = viewModel::clearTrainedFiles,
                        onBatchAddObjects = viewModel::addBatchObjectPhotos,
                        onAddRuleObject = viewModel::addRuleOnlyObject,
                        onToggleObjectEnabled = viewModel::toggleObjectEnabled,
                        onRemoveObjectEntry = viewModel::removeObjectEntry,
                        onClearAllObjects = viewModel::clearAllObjects,
                        onActiveRangeChange = viewModel::setActiveRange,
                        onAutoScopeZoomAdaptChange = viewModel::setAutoScopeZoomAdapt,
                        onScopeSensitivityScaleChange = viewModel::setScopeSensitivityScale,
                        onAimOriginModeChange = viewModel::setAimOriginMode,
                        onSaveCustomAiDirective = viewModel::setCustomAiDirective,
                        onAnalyzeWithAi = viewModel::analyzePhotosAndPromptWithAi,
                        onSavePrompts = viewModel::setAiPrompts,
                        onTestDirectAimNow = viewModel::testDirectAimGestureNow,
                        onAiSemanticTrackingChange = viewModel::setAiSemanticTrackingEnabled,
                        onBypassSkinsChange = viewModel::setBypassAllSkins,
                        onSkipBodyToHeadChange = viewModel::setSkipBodyToHead,
                        onSnapOnFireTapChange = viewModel::setSnapOnFireTap,
                        onBlockBodyAndLegsChange = viewModel::setBlockBodyAndLegsAlways,
                        onBlockAllAsideChange = viewModel::setBlockAllRegionsAsideTarget,
                        onDurationChange = viewModel::setDragDuration,
                        onLongSwipeEnabledChange = viewModel::setLongSwipeEnabled,
                        onLongSwipeDistanceChange = viewModel::setLongSwipeDistanceDp,
                        onMultiplierChange = viewModel::setDistanceMultiplier,
                        onThresholdChange = viewModel::setVisionThreshold,
                        onNearMeRadiusChange = viewModel::setNearMeRadiusDp,
                        onAutoTriggerChange = viewModel::setAutoTriggerOnMatch,
                        onEnforceEndAboveStartChange = viewModel::setEnforceEndAboveStart,
                        onBlockLowerZoneChange = viewModel::setBlockLowerZoneRatio,
                        onGuessCorrectionChange = viewModel::setEnableGuessCorrection,
                        onCooldownChange = viewModel::setTriggerCooldownMs,
                        onToggleOverlay = startOverlayOrRequest,
                        onOpenCircleAndAppsTab = { currentTab = AppDestination.CIRCLE_APPS },
                        onStartScreenVision = startScreenVision,
                        onStopScreenVision = stopScreenVision,
                        onRunSimulationFrame = viewModel::runInAppVisionFrameTest,
                        onStopSimulation = viewModel::clearSimulationMatch
                    )

                    AppDestination.CIRCLE_APPS -> PackageScopeScreen(
                        config = config,
                        runtime = runtime,
                        onAddPackage = viewModel::addTargetPackage,
                        onTogglePackage = viewModel::toggleTargetPackage,
                        onRemovePackage = viewModel::removeTargetPackage,
                        onStrictFilterChange = viewModel::setStrictPackageFilter,
                        onPadSizeChange = viewModel::setOverlayPadSizeDp,
                        onPadOpacityChange = viewModel::setOverlayPadOpacity,
                        onLittleSwipeThresholdChange = viewModel::setLittleSwipeThresholdPx,
                        onInvisibleModeChange = viewModel::setOverlayInvisibleMode,
                        onPassThroughModeChange = viewModel::setOverlayPassThroughMode,
                        onCircleShapeChange = viewModel::setCircleTriggerShape,
                        onInstantSnapChange = viewModel::setInstantSnapOnCircleDrag,
                        onSnapOnFireTapChange = viewModel::setSnapOnFireTap,
                        onSnapTargetModeChange = viewModel::setSnapTargetMode,
                        onRequestOverlayPermission = { openOverlaySettings(context) },
                        onOpenAccessibilitySettings = { openAccessibilitySettings(context) },
                        onOpenAppInfoRestrictedSettings = { openAppInfoSettings(context) },
                        onRequestNotificationPermission = {
                            ensureNotificationPermissionIfNeeded(context) {
                                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            }
                        },
                        onToggleOverlayService = startOverlayOrRequest
                    )
                }
            }
        }
    }
}

private fun destinationIcon(dest: AppDestination) = when (dest) {
    AppDestination.PHOTO_AI -> Icons.Default.CenterFocusStrong
    AppDestination.CIRCLE_APPS -> Icons.Default.Apps
}

private fun openOverlaySettings(context: Context) {
    val intent = Intent(
        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
        Uri.parse("package:${context.packageName}")
    ).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
    context.startActivity(intent)
}

private fun openAccessibilitySettings(context: Context) {
    val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    context.startActivity(intent)
}

private fun openAppInfoSettings(context: Context) {
    val intent = Intent(
        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
        Uri.parse("package:${context.packageName}")
    ).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
    context.startActivity(intent)
}

private fun ensureNotificationPermissionIfNeeded(context: Context, request: () -> Unit) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) request()
    }
}
