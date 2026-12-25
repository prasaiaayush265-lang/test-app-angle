package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccessibilityNew
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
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
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.example.data.AngleDragConfig
import com.example.data.RuntimeStatus
import com.example.data.SnapTargetMode
import com.example.ui.theme.AmberSecondary
import com.example.ui.theme.CyanPrimary
import com.example.ui.theme.EmeraldTertiary
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PackageScopeScreen(
    config: AngleDragConfig,
    runtime: RuntimeStatus,
    onAddPackage: (packageName: String, label: String) -> Unit,
    onTogglePackage: (packageName: String, enabled: Boolean) -> Unit,
    onRemovePackage: (packageName: String) -> Unit,
    onStrictFilterChange: (Boolean) -> Unit,
    onPadSizeChange: (Float) -> Unit,
    onPadOpacityChange: (Float) -> Unit,
    onLittleSwipeThresholdChange: (Float) -> Unit,
    onInvisibleModeChange: (Boolean) -> Unit,
    onPassThroughModeChange: (Boolean) -> Unit,
    onCircleShapeChange: (Boolean) -> Unit,
    onInstantSnapChange: (Boolean) -> Unit,
    onSnapOnFireTapChange: (Boolean) -> Unit,
    onSnapTargetModeChange: (SnapTargetMode) -> Unit,
    onRequestOverlayPermission: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onOpenAppInfoRestrictedSettings: () -> Unit,
    onRequestNotificationPermission: () -> Unit,
    onToggleOverlayService: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scrollState = rememberScrollState()
    var packageInput by remember { mutableStateOf("") }
    var labelInput by remember { mutableStateOf("") }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(scrollState)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Custom Circular Button Area & Instant Snap Card
        Card(
            shape = RoundedCornerShape(22.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.RadioButtonUnchecked, contentDescription = null, tint = CyanPrimary)
                        Spacer(Modifier.width(8.dp))
                        Text("1 Circle Button Trigger", style = MaterialTheme.typography.titleLarge)
                    }
                    StatusChip(
                        label = if (runtime.isOverlayServiceRunning) "HUD ACTIVE" else "HUD OFF",
                        color = if (runtime.isOverlayServiceRunning) EmeraldTertiary else AmberSecondary
                    )
                }

                PermissionRow(
                    title = "1. Floating Overlay Permission",
                    subtitle = if (runtime.isOverlayPermissionGranted) {
                        "Granted — circle trigger & whole-screen AI HUD ready"
                    } else {
                        "Required to sit over your target package"
                    },
                    granted = runtime.isOverlayPermissionGranted,
                    buttonLabel = if (runtime.isOverlayPermissionGranted) "Manage" else "Grant",
                    testTag = "grant_overlay_btn",
                    icon = Icons.Default.Layers,
                    onClick = onRequestOverlayPermission
                )

                PermissionRow(
                    title = "2. Allow Restricted Settings (Android 13+)",
                    subtitle = if (runtime.isAccessibilityEnabled) {
                        "Allowed & Accessibility active"
                    } else {
                        "If Accessibility says 'Restricted setting', tap App Info → ⋮ menu → Allow restricted settings"
                    },
                    granted = runtime.isAccessibilityEnabled,
                    buttonLabel = "App Info",
                    testTag = "open_restricted_settings_btn",
                    icon = Icons.Default.AdminPanelSettings,
                    onClick = onOpenAppInfoRestrictedSettings
                )

                PermissionRow(
                    title = "3. Accessibility Gesture Engine",
                    subtitle = if (runtime.isAccessibilityEnabled) {
                        "Granted & Active — direct aim & tap-through ready"
                    } else {
                        "Enable 'Photo AI Drag' in Accessibility settings"
                    },
                    granted = runtime.isAccessibilityEnabled,
                    buttonLabel = if (runtime.isAccessibilityEnabled) "Settings" else "Enable",
                    testTag = "open_accessibility_btn",
                    icon = Icons.Default.AccessibilityNew,
                    onClick = onOpenAccessibilitySettings
                )

                PermissionRow(
                    title = "4. Foreground Service Notifications",
                    subtitle = if (runtime.isNotificationPermissionGranted) {
                        "Granted — keeps non-stop 60/120 FPS AI & HUD alive"
                    } else {
                        "Grant notification permission to run background AI smoothly"
                    },
                    granted = runtime.isNotificationPermissionGranted,
                    buttonLabel = if (runtime.isNotificationPermissionGranted) "Active" else "Grant",
                    testTag = "grant_notification_btn",
                    icon = Icons.Default.Notifications,
                    onClick = onRequestNotificationPermission
                )

                PermissionRow(
                    title = "5. 1 GB File, ZIP & Photo Picker",
                    subtitle = "Granted automatically via Android zero-permission picker (no broad storage permission needed)",
                    granted = true,
                    buttonLabel = "Ready",
                    testTag = "file_access_ready_btn",
                    icon = Icons.Default.FolderOpen,
                    onClick = null
                )

                if (!runtime.isOverlayPermissionGranted || !runtime.isAccessibilityEnabled || !runtime.isNotificationPermissionGranted) {
                    Button(
                        onClick = {
                            when {
                                !runtime.isNotificationPermissionGranted -> onRequestNotificationPermission()
                                !runtime.isOverlayPermissionGranted -> onRequestOverlayPermission()
                                !runtime.isAccessibilityEnabled -> onOpenAccessibilitySettings()
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("grant_next_permission_btn"),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = AmberSecondary,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        )
                    ) {
                        Text(
                            when {
                                !runtime.isNotificationPermissionGranted -> "Step 1/3: Grant Notification Permission"
                                !runtime.isOverlayPermissionGranted -> "Step 2/3: Grant Floating Overlay Permission"
                                else -> "Step 3/3: Enable Accessibility Engine"
                            }
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Circle Button Shape", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Matches your circular button area (ignores touches outside the circle)",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = config.circleTriggerShape,
                        onCheckedChange = onCircleShapeChange,
                        modifier = Modifier.testTag("circle_shape_switch")
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Auto-Drag Straight to Head", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "On swipe inside circle, skips body & drags directly to Head when aim is inconsistent",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = config.instantSnapOnCircleDrag,
                        onCheckedChange = onInstantSnapChange,
                        modifier = Modifier.testTag("instant_snap_switch")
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
                            "Tapping or swiping Fire inside Circle immediately fires AND pulls aim onto tracked Head",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = config.snapOnFireTap,
                        onCheckedChange = onSnapOnFireTapChange,
                        modifier = Modifier.testTag("snap_on_fire_tap_switch")
                    )
                }

                Text("Circle Drag Behavior:", style = MaterialTheme.typography.labelLarge, color = AmberSecondary)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    SnapTargetMode.entries.forEach { mode ->
                        FilterChip(
                            selected = config.snapTargetMode == mode,
                            onClick = { onSnapTargetModeChange(mode) },
                            label = { Text(mode.label, style = MaterialTheme.typography.labelSmall) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = CyanPrimary.copy(alpha = 0.2f),
                                selectedLabelColor = CyanPrimary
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
                        Text("Invisible Circle (Tap-Through)", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Circle stays invisible over your button; taps click normally while drags snap",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = config.overlayInvisibleMode,
                        onCheckedChange = onInvisibleModeChange,
                        modifier = Modifier.testTag("invisible_mode_switch")
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("100% Touch Pass-Through Mode", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Zero touch blocking — AI Whole-Screen Tracking auto-drags while you play normally",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = config.overlayPassThroughMode,
                        onCheckedChange = onPassThroughModeChange,
                        modifier = Modifier.testTag("passthrough_mode_switch")
                    )
                }

                Button(
                    onClick = onToggleOverlayService,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("launch_overlay_service_btn"),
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
                        imageVector = if (runtime.isOverlayServiceRunning) Icons.Default.Stop else Icons.Default.PlayArrow,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        if (runtime.isOverlayServiceRunning) {
                            "Stop Floating Circle HUD"
                        } else {
                            "Launch Floating Circle HUD"
                        }
                    )
                }

                PrecisionSliderRow(
                    label = "Circle Trigger Diameter",
                    valueText = "${config.overlayPadSizeDp.roundToInt()} dp",
                    value = config.overlayPadSizeDp,
                    range = 64f..320f,
                    onValueChange = onPadSizeChange
                )

                PrecisionSliderRow(
                    label = "Little Swipe Trigger Sensitivity",
                    valueText = "${config.littleSwipeThresholdPx.roundToInt()} px",
                    value = config.littleSwipeThresholdPx,
                    range = 3f..20f,
                    onValueChange = onLittleSwipeThresholdChange
                )

                if (!config.overlayInvisibleMode) {
                    PrecisionSliderRow(
                        label = "Visible Ring Opacity",
                        valueText = "${(config.overlayPadOpacity * 100).roundToInt()}%",
                        value = config.overlayPadOpacity,
                        range = 0.0f..0.65f,
                        onValueChange = onPadOpacityChange
                    )
                }
            }
        }

        // Target Package Name Scoping Card
        Card(
            shape = RoundedCornerShape(22.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Apps, contentDescription = null, tint = AmberSecondary)
                    Spacer(Modifier.width(8.dp))
                    Text("Target Package Names", style = MaterialTheme.typography.titleLarge)
                }

                Text(
                    text = "Works across all foreground apps until you add & enable specific package names below. Foreground: ${runtime.currentForegroundPackage.ifBlank { "Active" }}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Strict Package Filter", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Never intercepts touches outside your enabled packages",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = config.strictPackageFilter,
                        onCheckedChange = onStrictFilterChange,
                        modifier = Modifier.testTag("strict_package_switch")
                    )
                }

                OutlinedTextField(
                    value = packageInput,
                    onValueChange = { packageInput = it },
                    label = { Text("Package Name (e.g. com.dts.freefireth)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("package_name_input")
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = labelInput,
                        onValueChange = { labelInput = it },
                        label = { Text("Label (optional)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(
                            onDone = {
                                if (packageInput.isNotBlank()) {
                                    onAddPackage(packageInput, labelInput)
                                    packageInput = ""
                                    labelInput = ""
                                }
                            }
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("package_label_input")
                    )
                    Button(
                        onClick = {
                            onAddPackage(packageInput, labelInput)
                            packageInput = ""
                            labelInput = ""
                        },
                        modifier = Modifier
                            .height(54.dp)
                            .testTag("add_package_button")
                    ) {
                        Icon(Icons.Default.Add, contentDescription = "Add package")
                        Spacer(Modifier.width(4.dp))
                        Text("Add")
                    }
                }

                Text(
                    text = "Quick-fill package format examples:",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf(
                        "com.dts.freefireth" to "Free Fire",
                        "com.dts.freefiremax" to "FF Max",
                        "com.tencent.ig" to "PUBG Mobile",
                        "com.android.chrome" to "Chrome"
                    ).forEach { (pkg, lbl) ->
                        AssistChip(
                            onClick = {
                                packageInput = pkg
                                labelInput = lbl
                            },
                            label = { Text(pkg, style = MaterialTheme.typography.labelSmall) }
                        )
                    }
                }

                if (config.targetPackages.isEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "No target packages saved yet. Type a package name above and tap Add.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(14.dp)
                        )
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        config.targetPackages.forEach { rule ->
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(rule.label, style = MaterialTheme.typography.titleMedium)
                                        Text(
                                            rule.packageName,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = CyanPrimary
                                        )
                                    }
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Switch(
                                            checked = rule.enabled,
                                            onCheckedChange = { onTogglePackage(rule.packageName, it) }
                                        )
                                        IconButton(onClick = { onRemovePackage(rule.packageName) }) {
                                            Icon(
                                                imageVector = Icons.Default.DeleteOutline,
                                                contentDescription = "Remove ${rule.packageName}",
                                                tint = MaterialTheme.colorScheme.error,
                                                modifier = Modifier.size(20.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun PermissionRow(
    title: String,
    subtitle: String,
    granted: Boolean,
    buttonLabel: String,
    testTag: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: (() -> Unit)?
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = if (granted) Icons.Default.CheckCircle else Icons.Default.WarningAmber,
                    contentDescription = null,
                    tint = if (granted) EmeraldTertiary else AmberSecondary,
                    modifier = Modifier.size(22.dp)
                )
                Spacer(Modifier.width(10.dp))
                Column {
                    Text(title, style = MaterialTheme.typography.titleMedium)
                    Text(
                        subtitle,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            if (onClick != null) {
                OutlinedButton(
                    onClick = onClick,
                    modifier = Modifier.testTag(testTag)
                ) {
                    Icon(icon, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(buttonLabel)
                }
            } else {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = EmeraldTertiary.copy(alpha = 0.16f)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(icon, contentDescription = null, tint = EmeraldTertiary, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(buttonLabel, style = MaterialTheme.typography.labelMedium, color = EmeraldTertiary)
                    }
                }
            }
        }
    }
}
