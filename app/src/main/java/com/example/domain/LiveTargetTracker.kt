package com.example.domain

import com.example.data.MatchedPoint
import com.example.data.VisualMatchState
import kotlin.math.hypot
import kotlin.math.min

/**
 * Stateful live screen-reading tracker that smooths object movement and "guess-corrects"
 * missing/occluded Head or Body matches using saved portable Body->Head proportions & velocity.
 */
class LiveTargetTracker {

    private var lastStart: MatchedPoint? = null
    private var lastEnd: MatchedPoint? = null
    private var velX: Float = 0f
    private var velY: Float = 0f
    private var endVelX: Float = 0f
    private var endVelY: Float = 0f
    private var offsetX: Float = 0f
    private var offsetY: Float = -60f
    private var hasValidOffset: Boolean = false
    private var missedEndFrames: Int = 0
    private var missedBothFrames: Int = 0
    private var lastAiTimestampMs: Long = 0L

    fun reset() {
        lastStart = null
        lastEnd = null
        velX = 0f
        velY = 0f
        endVelX = 0f
        endVelY = 0f
        hasValidOffset = false
        missedEndFrames = 0
        missedBothFrames = 0
        lastAiTimestampMs = 0L
    }

    fun seedPortableRatio(frameWidth: Int, frameHeight: Int, offsetXRatio: Float, offsetYRatio: Float) {
        if (!hasValidOffset && frameWidth > 0 && frameHeight > 0) {
            offsetX = offsetXRatio * frameWidth
            offsetY = (offsetYRatio * frameHeight).coerceAtMost(-18f)
            hasValidOffset = true
        }
    }

    fun refine(
        raw: VisualMatchState,
        enableGuessCorrection: Boolean,
        enforceEndAboveStart: Boolean,
        nearMeRadiusPx: Float
    ): VisualMatchState {
        val rawStart = raw.startMatch
        val rawEnd = raw.endMatch

        var finalStart = rawStart
        var finalEnd = rawEnd

        if (rawEnd != null) {
            missedEndFrames = 0
            missedBothFrames = 0
            if (rawEnd.isAiLocked && raw.timestampMs > lastAiTimestampMs) {
                lastAiTimestampMs = raw.timestampMs
            }
            lastEnd?.let { prevE ->
                val dx = rawEnd.xPx - prevE.xPx
                val dy = rawEnd.yPx - prevE.yPx
                // Reject wild teleport jumps > 35% of screen when computing velocity
                val maxJump = (raw.frameWidth.coerceAtLeast(360)) * 0.35f
                if (hypot(dx, dy) <= maxJump) {
                    endVelX = endVelX * 0.45f + dx * 0.55f
                    endVelY = endVelY * 0.45f + dy * 0.55f
                }
            }
        }

        if (rawStart != null) {
            missedBothFrames = 0
            lastStart?.let { prev ->
                val dx = rawStart.xPx - prev.xPx
                val dy = rawStart.yPx - prev.yPx
                velX = velX * 0.45f + dx * 0.55f
                velY = velY * 0.45f + dy * 0.55f
            }

            if (rawEnd != null) {
                offsetX = rawEnd.xPx - rawStart.xPx
                offsetY = if (enforceEndAboveStart) {
                    (rawEnd.yPx - rawStart.yPx).coerceAtMost(-12f)
                } else {
                    rawEnd.yPx - rawStart.yPx
                }
                hasValidOffset = true
            } else if (enableGuessCorrection && hasValidOffset && missedEndFrames < 10) {
                missedEndFrames++
                val guessedX = (rawStart.xPx + offsetX + velX * 0.25f)
                    .coerceIn(4f, (raw.frameWidth - 4).coerceAtLeast(8).toFloat())
                var guessedY = (rawStart.yPx + offsetY + velY * 0.25f)
                    .coerceIn(4f, (raw.frameHeight - 4).coerceAtLeast(8).toFloat())
                if (enforceEndAboveStart) {
                    guessedY = guessedY.coerceAtMost((rawStart.yPx - 12f).coerceAtLeast(4f))
                }
                finalEnd = MatchedPoint(
                    xPx = guessedX,
                    yPx = guessedY,
                    widthPx = lastEnd?.widthPx ?: rawStart.widthPx,
                    heightPx = lastEnd?.heightPx ?: rawStart.heightPx,
                    confidence = (rawStart.confidence * 0.85f).coerceIn(0.4f, 0.9f),
                    isGuessCorrected = true
                )
            }
        } else if (rawEnd == null && enableGuessCorrection && lastEnd != null && missedBothFrames < 5) {
            missedBothFrames++
            val prevE = lastEnd!!
            val fw = (raw.frameWidth - 4).coerceAtLeast(8).toFloat()
            val fh = (raw.frameHeight - 4).coerceAtLeast(8).toFloat()
            val vx = if (hypot(endVelX, endVelY) > 0.5f) endVelX else velX
            val vy = if (hypot(endVelX, endVelY) > 0.5f) endVelY else velY
            lastStart?.let { prevS ->
                finalStart = prevS.copy(
                    xPx = (prevS.xPx + vx * 0.5f).coerceIn(4f, fw),
                    yPx = (prevS.yPx + vy * 0.5f).coerceIn(4f, fh),
                    isGuessCorrected = true
                )
            }
            finalEnd = prevE.copy(
                xPx = (prevE.xPx + vx * 0.55f).coerceIn(4f, fw),
                yPx = (prevE.yPx + vy * 0.55f).coerceIn(4f, fh),
                isGuessCorrected = true,
                isAiLocked = false
            )
        } else if (rawStart == null && rawEnd == null) {
            missedBothFrames++
            if (missedBothFrames >= 5) {
                velX = 0f
                velY = 0f
                endVelX = 0f
                endVelY = 0f
            }
        }

        if (finalStart != null) lastStart = finalStart
        if (finalEnd != null) lastEnd = finalEnd

        val distBetween = if (finalStart != null && finalEnd != null) {
            hypot(finalEnd.xPx - finalStart.xPx, finalEnd.yPx - finalStart.yPx)
        } else {
            0f
        }

        val cx = raw.frameWidth / 2f
        val cy = raw.frameHeight / 2f
        val isNearMe = if (finalEnd != null) {
            val dEnd = hypot(finalEnd.xPx - cx, finalEnd.yPx - cy)
            val dStart = finalStart?.let { hypot(it.xPx - cx, it.yPx - cy) } ?: Float.MAX_VALUE
            min(dStart, dEnd) <= nearMeRadiusPx || (finalStart != null && distBetween <= nearMeRadiusPx * 1.4f)
        } else {
            false
        }

        return raw.copy(
            startMatch = finalStart,
            endMatch = finalEnd,
            distanceBetweenPx = distBetween,
            isNearMe = isNearMe
        )
    }
}
