package com.example

import android.graphics.Bitmap
import android.graphics.Color
import com.example.data.TargetRange
import com.example.domain.TemplateMatcher
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.hypot

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TemplateMatcherRobolectricTest {

    private fun makeDistinctPatternBitmap(w: Int, h: Int, circleMode: Boolean): Bitmap {
        val pixels = IntArray(w * h)
        val bg = Color.rgb(25, 30, 38)
        val fg = if (circleMode) Color.rgb(240, 210, 70) else Color.rgb(60, 200, 245)
        val inner = if (circleMode) Color.rgb(30, 35, 45) else Color.rgb(250, 250, 250)
        val cx = w * 0.5f
        val cy = h * 0.5f
        for (y in 0 until h) {
            for (x in 0 until w) {
                val color = if (circleMode) {
                    val d = hypot(x - cx, y - cy)
                    when {
                        d <= w * 0.14f -> inner
                        d <= w * 0.36f -> fg
                        else -> bg
                    }
                } else {
                    val inBox = x in (w * 0.18f).toInt()..(w * 0.82f).toInt() &&
                        y in (h * 0.15f).toInt()..(h * 0.85f).toInt()
                    val onBar = inBox && kotlin.math.abs(y - cy) <= 2.5f
                    when {
                        onBar -> inner
                        inBox -> fg
                        else -> bg
                    }
                }
                pixels[y * w + x] = color
            }
        }
        return Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun blit(dst: IntArray, dstW: Int, src: Bitmap, dstX: Int, dstY: Int) {
        val sw = src.width
        val sh = src.height
        val srcPixels = IntArray(sw * sh)
        src.getPixels(srcPixels, 0, sw, 0, 0, sw, sh)
        for (y in 0 until sh) {
            System.arraycopy(srcPixels, y * sw, dst, (dstY + y) * dstW + dstX, sw)
        }
    }

    @Test
    fun matchWithExclusions_blocksBodyLegsAndAsideRegionsWhileLockingAlignedHead() {
        val startTemplate = makeDistinctPatternBitmap(48, 48, circleMode = false)
        val endTemplate = makeDistinctPatternBitmap(48, 48, circleMode = true)

        val frameW = 360
        val frameH = 480
        val framePixels = IntArray(frameW * frameH) { Color.rgb(12, 16, 22) }

        // Body (Start) near center
        blit(framePixels, frameW, startTemplate, 156, 240)
        // Aligned Head directly above Body
        blit(framePixels, frameW, endTemplate, 156, 150)
        // Aside Head decoy far to the left flank — should be blocked when blockAllRegionsAsideTarget = true
        blit(framePixels, frameW, endTemplate, 12, 150)

        val frame = Bitmap.createBitmap(framePixels, frameW, frameH, Bitmap.Config.ARGB_8888)

        val result = TemplateMatcher.matchWithExclusions(
            frameBitmap = frame,
            startTemplate = startTemplate,
            endTemplate = endTemplate,
            activeRange = TargetRange.MID_RANGE,
            threshold = 0.45f,
            nearMeRadiusPx = 300f,
            enforceEndAboveStart = true,
            blockLowerZoneRatio = 0.25f,
            blockBodyAndLegsAlways = true,
            blockAllRegionsAsideTarget = true,
            skinInvariantMode = true
        )

        assertNotNull("Expected Body match", result.startMatch)
        assertNotNull(
            "Expected aligned Head match (startMatch=${result.startMatch}, blocks=${result.allBlockHits.map { it.label }})",
            result.endMatch
        )

        val startCenter = result.startMatch!!
        val headCenter = result.endMatch!!
        assertTrue(
            "Head must stay aligned above Body and not jump to far-left aside decoy",
            kotlin.math.abs(headCenter.xPx - startCenter.xPx) < 60f && headCenter.yPx < startCenter.yPx
        )

        val blockLabels = result.allBlockHits.map { it.label }.toSet()
        assertTrue("Expected Body Block region", blockLabels.contains("Body Block"))
        assertTrue("Expected Legs Block region", blockLabels.contains("Legs Block"))
        assertTrue(
            "Expected Aside Left or Right block region",
            blockLabels.contains("Aside Left") || blockLabels.contains("Aside Right")
        )

        startTemplate.recycle()
        endTemplate.recycle()
        frame.recycle()
    }
}
