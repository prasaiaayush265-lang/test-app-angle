package com.example.domain

import com.example.data.AimOriginMode
import com.example.data.MatchedPoint
import com.example.data.SnapTargetMode
import com.example.data.TargetRange
import com.example.data.VisualMatchState
import kotlin.math.atan2
import kotlin.math.hypot

data class PhotoDragVector(
    val startX: Float,
    val startY: Float,
    val rawEndX: Float,
    val rawEndY: Float,
    val targetEndX: Float,
    val targetEndY: Float,
    val distancePx: Float,
    val directionAngleDeg: Float,
    val skippedBodyToHead: Boolean = false
)

object PhotoDragMath {

    /**
     * Computes a direct drag vector straight from Start to End (no forced angle redirect).
     * Automatically adapts distance when zoomed inside scopes if autoScopeZoomAdapt is true.
     */
    fun computeDirectDrag(
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float,
        distanceMultiplier: Float = 1.0f,
        minDistancePx: Float = 0f,
        skippedBodyToHead: Boolean = false,
        detectedRange: TargetRange = TargetRange.ALL_RANGES,
        autoScopeZoomAdapt: Boolean = true,
        scopeSensitivityScale: Float = 0.78f,
        antiRecoilPx: Float = 0f
    ): PhotoDragVector {
        val dx = endX - startX
        val dy = endY - startY
        val rawDist = hypot(dx, dy).coerceAtLeast(1f)
        val rangeScale = if (autoScopeZoomAdapt && detectedRange == TargetRange.SCOPED_ZOOM) {
            scopeSensitivityScale.coerceIn(0.25f, 2.0f)
        } else {
            1.0f
        }
        val effectiveDist = (rawDist * distanceMultiplier * rangeScale).coerceAtLeast(minDistancePx)
        val scale = effectiveDist / rawDist
        val finalEndX = startX + dx * scale
        val finalEndY = (startY + dy * scale) - antiRecoilPx
        val angleDeg = Math.toDegrees(atan2(-dy.toDouble(), dx.toDouble())).toFloat()
        return PhotoDragVector(
            startX = startX,
            startY = startY,
            rawEndX = endX,
            rawEndY = endY,
            targetEndX = finalEndX,
            targetEndY = finalEndY,
            distancePx = effectiveDist,
            directionAngleDeg = angleDeg,
            skippedBodyToHead = skippedBodyToHead
        )
    }

    /**
     * Computes the drag vector from the 1 Circle Trigger Button or Screen Crosshair.
     * In SKIP_BODY_TO_HEAD mode, skips Body completely and drags straight to Head
     * (even when finger aim is inconsistent or shaky). Uses portable saved Body->Head
     * ratio whenever only Body is visible, and scales cleanly across 1x/2x/4x/8x scopes.
     */
    fun computeCirclePhotoDrag(
        circleDownX: Float,
        circleDownY: Float,
        circleCurrX: Float,
        circleCurrY: Float,
        matchState: VisualMatchState?,
        snapMode: SnapTargetMode,
        skipBodyToHead: Boolean,
        instantSnapEnabled: Boolean,
        learnedHeadOffsetXRatio: Float,
        learnedHeadOffsetYRatio: Float,
        fallbackFrameWidth: Int = 1080,
        fallbackFrameHeight: Int = 2400,
        minDistancePx: Float = 0f,
        distanceMultiplier: Float = 1.0f,
        aimOriginMode: AimOriginMode = AimOriginMode.CIRCLE_BUTTON,
        autoScopeZoomAdapt: Boolean = true,
        scopeSensitivityScale: Float = 0.78f
    ): PhotoDragVector {
        val body: MatchedPoint? = matchState?.startMatch
        val fw = (matchState?.frameWidth ?: fallbackFrameWidth).coerceAtLeast(360).toFloat()
        val fh = (matchState?.frameHeight ?: fallbackFrameHeight).coerceAtLeast(640).toFloat()
        val detectedRange = matchState?.detectedRange ?: TargetRange.ALL_RANGES

        val originX: Float
        val originY: Float
        when (aimOriginMode) {
            AimOriginMode.SCREEN_CROSSHAIR -> {
                originX = fw / 2f
                originY = fh / 2f
            }
            AimOriginMode.BODY_START -> {
                originX = body?.xPx ?: circleDownX
                originY = body?.yPx ?: circleDownY
            }
            AimOriginMode.CIRCLE_BUTTON -> {
                originX = circleDownX
                originY = circleDownY
            }
        }

        // If End (Head) is directly locked, use it; otherwise derive Head from saved portable Body->Head ratio
        val resolvedHead: MatchedPoint? = matchState?.endMatch ?: body?.let { b ->
            val predictedX = (b.xPx + learnedHeadOffsetXRatio * fw).coerceIn(8f, fw - 8f)
            val offsetY = (learnedHeadOffsetYRatio * fh).coerceAtMost(-18f)
            val predictedY = (b.yPx + offsetY).coerceIn(8f, (b.yPx - 12f).coerceAtLeast(8f))
            MatchedPoint(
                xPx = predictedX,
                yPx = predictedY,
                widthPx = b.widthPx * 0.85f,
                heightPx = b.heightPx * 0.85f,
                confidence = b.confidence * 0.9f,
                isGuessCorrected = true
            )
        }

        if (instantSnapEnabled && snapMode != SnapTargetMode.DIRECT_PASS_THROUGH) {
            if (snapMode == SnapTargetMode.SKIP_BODY_TO_HEAD || skipBodyToHead) {
                if (resolvedHead != null) {
                    return computeDirectDrag(
                        startX = originX,
                        startY = originY,
                        endX = resolvedHead.xPx,
                        endY = resolvedHead.yPx,
                        distanceMultiplier = distanceMultiplier,
                        minDistancePx = minDistancePx,
                        skippedBodyToHead = true,
                        detectedRange = detectedRange,
                        autoScopeZoomAdapt = autoScopeZoomAdapt,
                        scopeSensitivityScale = scopeSensitivityScale
                    )
                }
            } else if (snapMode == SnapTargetMode.START_TO_END) {
                if (body != null && resolvedHead != null) {
                    return computeDirectDrag(
                        startX = body.xPx,
                        startY = body.yPx,
                        endX = resolvedHead.xPx,
                        endY = resolvedHead.yPx,
                        distanceMultiplier = distanceMultiplier,
                        minDistancePx = minDistancePx,
                        skippedBodyToHead = false,
                        detectedRange = detectedRange,
                        autoScopeZoomAdapt = autoScopeZoomAdapt,
                        scopeSensitivityScale = scopeSensitivityScale
                    )
                } else if (resolvedHead != null) {
                    return computeDirectDrag(
                        startX = originX,
                        startY = originY,
                        endX = resolvedHead.xPx,
                        endY = resolvedHead.yPx,
                        distanceMultiplier = distanceMultiplier,
                        minDistancePx = minDistancePx,
                        skippedBodyToHead = true,
                        detectedRange = detectedRange,
                        autoScopeZoomAdapt = autoScopeZoomAdapt,
                        scopeSensitivityScale = scopeSensitivityScale
                    )
                }
            }
        }

        return computeDirectDrag(
            startX = circleDownX,
            startY = circleDownY,
            endX = circleCurrX,
            endY = circleCurrY,
            distanceMultiplier = distanceMultiplier,
            minDistancePx = minDistancePx,
            skippedBodyToHead = false,
            detectedRange = detectedRange,
            autoScopeZoomAdapt = autoScopeZoomAdapt,
            scopeSensitivityScale = scopeSensitivityScale
        )
    }
}
