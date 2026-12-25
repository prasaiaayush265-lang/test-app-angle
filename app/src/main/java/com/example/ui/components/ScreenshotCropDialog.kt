package com.example.ui.components

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.data.TemplateSlot
import com.example.ui.theme.AmberSecondary
import com.example.ui.theme.CrimsonError
import com.example.ui.theme.CyanPrimary
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private enum class CropDragMode {
    NONE,
    MOVE_BOX,
    RESIZE_TL,
    RESIZE_TR,
    RESIZE_BL,
    RESIZE_BR,
    DRAW_NEW
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ScreenshotCropDialog(
    slot: TemplateSlot,
    sourceBitmap: Bitmap,
    initialTrackPrompt: String,
    initialBlockPrompt: String,
    initialSwipePrompt: String,
    onConfirmCropWithPrompts: (Bitmap, String, String, String) -> Unit,
    onDismiss: () -> Unit
) {
    val accentColor = when (slot) {
        TemplateSlot.START -> CyanPrimary
        TemplateSlot.END -> AmberSecondary
        TemplateSlot.BLOCK -> CrimsonError
    }
    val titleText = when (slot) {
        TemplateSlot.START -> "Crop Start Part (e.g. Body)"
        TemplateSlot.END -> "Crop End Part (e.g. Head)"
        TemplateSlot.BLOCK -> "Crop Part to Block (e.g. Leg)"
    }

    // Normalized LTRB (0f..1f) bounds make corner-resizing and draw-to-crop effortless
    var leftNorm by remember(slot) {
        mutableFloatStateOf(
            when (slot) {
                TemplateSlot.START -> 0.34f
                TemplateSlot.END -> 0.36f
                TemplateSlot.BLOCK -> 0.34f
            }
        )
    }
    var topNorm by remember(slot) {
        mutableFloatStateOf(
            when (slot) {
                TemplateSlot.START -> 0.36f
                TemplateSlot.END -> 0.18f
                TemplateSlot.BLOCK -> 0.62f
            }
        )
    }
    var rightNorm by remember(slot) {
        mutableFloatStateOf(
            when (slot) {
                TemplateSlot.START -> 0.66f
                TemplateSlot.END -> 0.64f
                TemplateSlot.BLOCK -> 0.66f
            }
        )
    }
    var bottomNorm by remember(slot) {
        mutableFloatStateOf(
            when (slot) {
                TemplateSlot.START -> 0.58f
                TemplateSlot.END -> 0.36f
                TemplateSlot.BLOCK -> 0.84f
            }
        )
    }

    // 0 = Interactive Cropper (pinned, non-scrolling!), 1 = AI Prompt Side
    var activeTab by remember { mutableIntStateOf(0) }

    var trackPrompt by remember(initialTrackPrompt) { mutableStateOf(initialTrackPrompt) }
    var blockPrompt by remember(initialBlockPrompt) { mutableStateOf(initialBlockPrompt) }
    var swipePrompt by remember(initialSwipePrompt) { mutableStateOf(initialSwipePrompt) }

    val imgBitmap = remember(sourceBitmap) { sourceBitmap.asImageBitmap() }
    val rawAspect = sourceBitmap.width.toFloat() / sourceBitmap.height.coerceAtLeast(1).toFloat()

    val croppedPreview = remember(leftNorm, topNorm, rightNorm, bottomNorm, sourceBitmap) {
        runCatching {
            val x = (leftNorm * sourceBitmap.width).roundToInt().coerceIn(0, sourceBitmap.width - 12)
            val y = (topNorm * sourceBitmap.height).roundToInt().coerceIn(0, sourceBitmap.height - 12)
            val w = ((rightNorm - leftNorm) * sourceBitmap.width).roundToInt().coerceIn(12, sourceBitmap.width - x)
            val h = ((bottomNorm - topNorm) * sourceBitmap.height).roundToInt().coerceIn(12, sourceBitmap.height - y)
            Bitmap.createBitmap(sourceBitmap, x, y, w, h)
        }.getOrNull()
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 16.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(titleText, style = MaterialTheme.typography.titleMedium, color = accentColor)
                    croppedPreview?.let { previewBmp ->
                        Image(
                            bitmap = previewBmp.asImageBitmap(),
                            contentDescription = "Cropped preview",
                            modifier = Modifier
                                .size(40.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .border(1.5.dp, accentColor, RoundedCornerShape(8.dp)),
                            contentScale = ContentScale.Crop
                        )
                    }
                }

                // Segmented toggle so photo canvas never competes with scroll!
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = activeTab == 0,
                        onClick = { activeTab = 0 },
                        label = { Text("1. Crop Box") },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = accentColor.copy(alpha = 0.22f),
                            selectedLabelColor = accentColor
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("crop_tab_box")
                    )
                    FilterChip(
                        selected = activeTab == 1,
                        onClick = { activeTab = 1 },
                        label = { Text("2. AI Prompt Side") },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = CyanPrimary.copy(alpha = 0.22f),
                            selectedLabelColor = CyanPrimary
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("crop_tab_prompt")
                    )
                }

                if (activeTab == 0) {
                    Text(
                        "Drag corners to resize, drag inside to move, or draw anywhere on the photo.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    // Fixed, non-scrolling crop canvas
                    BoxWithConstraints(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(320.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        val boxMaxW = maxWidth
                        val boxMaxH = maxHeight
                        val fitModifier = if (boxMaxW / boxMaxH > rawAspect) {
                            Modifier
                                .height(boxMaxH)
                                .aspectRatio(rawAspect)
                        } else {
                            Modifier
                                .fillMaxWidth()
                                .aspectRatio(rawAspect)
                        }

                        var dragMode by remember { mutableStateOf(CropDragMode.NONE) }
                        var drawAnchorX by remember { mutableFloatStateOf(0.5f) }
                        var drawAnchorY by remember { mutableFloatStateOf(0.5f) }

                        Box(
                            modifier = fitModifier
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color(0xFF080B10))
                                .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(12.dp))
                                .pointerInput(Unit) {
                                    detectDragGestures(
                                        onDragStart = { startOffset ->
                                            val w = size.width.toFloat().coerceAtLeast(1f)
                                            val h = size.height.toFloat().coerceAtLeast(1f)
                                            val nx = (startOffset.x / w).coerceIn(0f, 1f)
                                            val ny = (startOffset.y / h).coerceIn(0f, 1f)

                                            val handleThreshX = 36.dp.toPx() / w
                                            val handleThreshY = 36.dp.toPx() / h

                                            val dTL = hypot((nx - leftNorm) / handleThreshX, (ny - topNorm) / handleThreshY)
                                            val dTR = hypot((nx - rightNorm) / handleThreshX, (ny - topNorm) / handleThreshY)
                                            val dBL = hypot((nx - leftNorm) / handleThreshX, (ny - bottomNorm) / handleThreshY)
                                            val dBR = hypot((nx - rightNorm) / handleThreshX, (ny - bottomNorm) / handleThreshY)

                                            val minHandle = minOf(dTL, dTR, dBL, dBR)
                                            dragMode = when {
                                                minHandle <= 1.25f && minHandle == dTL -> CropDragMode.RESIZE_TL
                                                minHandle <= 1.25f && minHandle == dTR -> CropDragMode.RESIZE_TR
                                                minHandle <= 1.25f && minHandle == dBL -> CropDragMode.RESIZE_BL
                                                minHandle <= 1.25f -> CropDragMode.RESIZE_BR
                                                nx in leftNorm..rightNorm && ny in topNorm..bottomNorm -> CropDragMode.MOVE_BOX
                                                else -> {
                                                    drawAnchorX = nx
                                                    drawAnchorY = ny
                                                    CropDragMode.DRAW_NEW
                                                }
                                            }
                                        },
                                        onDrag = { change, dragAmount ->
                                            change.consume()
                                            val w = size.width.toFloat().coerceAtLeast(1f)
                                            val h = size.height.toFloat().coerceAtLeast(1f)
                                            val minSize = 0.06f

                                            when (dragMode) {
                                                CropDragMode.MOVE_BOX -> {
                                                    val dx = dragAmount.x / w
                                                    val dy = dragAmount.y / h
                                                    val bw = rightNorm - leftNorm
                                                    val bh = bottomNorm - topNorm
                                                    val newL = (leftNorm + dx).coerceIn(0f, 1f - bw)
                                                    val newT = (topNorm + dy).coerceIn(0f, 1f - bh)
                                                    leftNorm = newL
                                                    rightNorm = newL + bw
                                                    topNorm = newT
                                                    bottomNorm = newT + bh
                                                }
                                                CropDragMode.RESIZE_TL -> {
                                                    leftNorm = (leftNorm + dragAmount.x / w).coerceIn(0f, rightNorm - minSize)
                                                    topNorm = (topNorm + dragAmount.y / h).coerceIn(0f, bottomNorm - minSize)
                                                }
                                                CropDragMode.RESIZE_TR -> {
                                                    rightNorm = (rightNorm + dragAmount.x / w).coerceIn(leftNorm + minSize, 1f)
                                                    topNorm = (topNorm + dragAmount.y / h).coerceIn(0f, bottomNorm - minSize)
                                                }
                                                CropDragMode.RESIZE_BL -> {
                                                    leftNorm = (leftNorm + dragAmount.x / w).coerceIn(0f, rightNorm - minSize)
                                                    bottomNorm = (bottomNorm + dragAmount.y / h).coerceIn(topNorm + minSize, 1f)
                                                }
                                                CropDragMode.RESIZE_BR -> {
                                                    rightNorm = (rightNorm + dragAmount.x / w).coerceIn(leftNorm + minSize, 1f)
                                                    bottomNorm = (bottomNorm + dragAmount.y / h).coerceIn(topNorm + minSize, 1f)
                                                }
                                                CropDragMode.DRAW_NEW -> {
                                                    val currX = (change.position.x / w).coerceIn(0f, 1f)
                                                    val currY = (change.position.y / h).coerceIn(0f, 1f)
                                                    val nl = min(drawAnchorX, currX)
                                                    val nr = max(drawAnchorX, currX)
                                                    val nt = min(drawAnchorY, currY)
                                                    val nb = max(drawAnchorY, currY)
                                                    if (abs(nr - nl) >= minSize && abs(nb - nt) >= minSize) {
                                                        leftNorm = nl
                                                        rightNorm = nr
                                                        topNorm = nt
                                                        bottomNorm = nb
                                                    }
                                                }
                                                CropDragMode.NONE -> Unit
                                            }
                                        },
                                        onDragEnd = { dragMode = CropDragMode.NONE },
                                        onDragCancel = { dragMode = CropDragMode.NONE }
                                    )
                                }
                        ) {
                            Image(
                                bitmap = imgBitmap,
                                contentDescription = titleText,
                                modifier = Modifier.fillMaxSize(),
                                contentScale = ContentScale.FillBounds
                            )
                            Canvas(modifier = Modifier.fillMaxSize()) {
                                val l = leftNorm * size.width
                                val t = topNorm * size.height
                                val r = rightNorm * size.width
                                val b = bottomNorm * size.height
                                val rw = (r - l).coerceAtLeast(4f)
                                val rh = (b - t).coerceAtLeast(4f)

                                // Dim outside the crop region so target pops clearly
                                drawRect(Color(0x88000000), Offset.Zero, Size(size.width, t))
                                drawRect(Color(0x88000000), Offset(0f, b), Size(size.width, size.height - b))
                                drawRect(Color(0x88000000), Offset(0f, t), Size(l, rh))
                                drawRect(Color(0x88000000), Offset(r, t), Size(size.width - r, rh))

                                drawRect(
                                    color = accentColor,
                                    topLeft = Offset(l, t),
                                    size = Size(rw, rh),
                                    style = Stroke(width = 4.5f)
                                )
                                // Crosshair in center
                                val cx = (l + r) / 2f
                                val cy = (t + b) / 2f
                                drawLine(accentColor.copy(alpha = 0.6f), Offset(cx - 14f, cy), Offset(cx + 14f, cy), strokeWidth = 2.5f)
                                drawLine(accentColor.copy(alpha = 0.6f), Offset(cx, cy - 14f), Offset(cx, cy + 14f), strokeWidth = 2.5f)

                                // Prominent 4 corner handles
                                val handleRadius = 15f
                                listOf(
                                    Offset(l, t),
                                    Offset(r, t),
                                    Offset(l, b),
                                    Offset(r, b)
                                ).forEach { corner ->
                                    drawCircle(Color(0xFF0B0E14), radius = handleRadius + 3f, center = corner)
                                    drawCircle(accentColor, radius = handleRadius, center = corner)
                                }
                            }
                        }
                    }

                    // 1-tap quick zone presets
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        AssistChip(
                            onClick = { leftNorm = 0.36f; topNorm = 0.14f; rightNorm = 0.64f; bottomNorm = 0.34f },
                            label = { Text("Head", style = MaterialTheme.typography.labelSmall) }
                        )
                        AssistChip(
                            onClick = { leftNorm = 0.32f; topNorm = 0.34f; rightNorm = 0.68f; bottomNorm = 0.60f },
                            label = { Text("Body", style = MaterialTheme.typography.labelSmall) }
                        )
                        AssistChip(
                            onClick = { leftNorm = 0.32f; topNorm = 0.60f; rightNorm = 0.68f; bottomNorm = 0.88f },
                            label = { Text("Legs", style = MaterialTheme.typography.labelSmall) }
                        )
                        AssistChip(
                            onClick = { leftNorm = 0.38f; topNorm = 0.38f; rightNorm = 0.62f; bottomNorm = 0.62f },
                            label = { Text("Center", style = MaterialTheme.typography.labelSmall) }
                        )
                    }
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(350.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            "Tell the AI exactly what to track (any skin/color), what to block, and drag/long-swipe behavior.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        OutlinedTextField(
                            value = trackPrompt,
                            onValueChange = { trackPrompt = it },
                            label = { Text("What to Track (skin & color invariant)") },
                            maxLines = 2,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = blockPrompt,
                            onValueChange = { blockPrompt = it },
                            label = { Text("What to Block (e.g. legs, feet, buttons)") },
                            maxLines = 2,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = swipePrompt,
                            onValueChange = { swipePrompt = it },
                            label = { Text("Drag / Long-Swipe Rule") },
                            maxLines = 2,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(onClick = onDismiss) {
                        Text("Cancel")
                    }
                    Row {
                        OutlinedButton(
                            onClick = {
                                onConfirmCropWithPrompts(sourceBitmap, trackPrompt, blockPrompt, swipePrompt)
                            }
                        ) {
                            Text("Full")
                        }
                        Spacer(Modifier.width(8.dp))
                        Button(
                            onClick = {
                                val finalBmp = croppedPreview ?: sourceBitmap
                                onConfirmCropWithPrompts(finalBmp, trackPrompt, blockPrompt, swipePrompt)
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = accentColor),
                            modifier = Modifier.testTag("save_crop_prompt_btn")
                        ) {
                            Text("Save Crop", color = Color(0xFF041016))
                        }
                    }
                }
            }
        }
    }
}
