package com.example

import com.example.data.AimOriginMode
import com.example.data.MAX_TRACKED_OBJECTS
import com.example.data.MatchedPoint
import com.example.data.SnapTargetMode
import com.example.data.TargetRange
import com.example.data.VisualMatchState
import com.example.domain.PhotoDragMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotoDragMathTest {

    @Test
    fun computeDirectDrag_goesStraightFromStartToEndWithoutAngleLock() {
        val res = PhotoDragMath.computeDirectDrag(
            startX = 300f,
            startY = 900f,
            endX = 520f,
            endY = 410f,
            distanceMultiplier = 1.0f,
            minDistancePx = 0f
        )
        assertEquals(300f, res.startX, 0.01f)
        assertEquals(900f, res.startY, 0.01f)
        assertEquals(520f, res.targetEndX, 0.1f)
        assertEquals(410f, res.targetEndY, 0.1f)
        assertFalse(res.skippedBodyToHead)
    }

    @Test
    fun computeDirectDrag_scalesDownWhenScopedZoomActive() {
        val res = PhotoDragMath.computeDirectDrag(
            startX = 540f,
            startY = 1200f,
            endX = 540f,
            endY = 1000f,
            distanceMultiplier = 1.0f,
            minDistancePx = 0f,
            detectedRange = TargetRange.SCOPED_ZOOM,
            autoScopeZoomAdapt = true,
            scopeSensitivityScale = 0.50f
        )
        assertEquals(100f, res.distancePx, 0.5f)
        assertEquals(1100f, res.targetEndY, 0.5f)
    }

    @Test
    fun computeCirclePhotoDrag_skipBodyToHeadSnapsDirectlyToHeadEvenOnInconsistentSwipe() {
        val matchState = VisualMatchState(
            startMatch = MatchedPoint(540f, 800f, 80f, 80f, 0.90f),
            endMatch = MatchedPoint(610f, 480f, 65f, 65f, 0.94f),
            frameWidth = 1080,
            frameHeight = 2400
        )
        val res = PhotoDragMath.computeCirclePhotoDrag(
            circleDownX = 860f,
            circleDownY = 1750f,
            circleCurrX = 845f,
            circleCurrY = 1765f,
            matchState = matchState,
            snapMode = SnapTargetMode.SKIP_BODY_TO_HEAD,
            skipBodyToHead = true,
            instantSnapEnabled = true,
            learnedHeadOffsetXRatio = 0f,
            learnedHeadOffsetYRatio = -0.14f,
            minDistancePx = 0f,
            distanceMultiplier = 1.0f
        )
        assertTrue(res.skippedBodyToHead)
        assertEquals(860f, res.startX, 0.01f)
        assertEquals(1750f, res.startY, 0.01f)
        assertEquals(610f, res.targetEndX, 0.5f)
        assertEquals(480f, res.targetEndY, 0.5f)
    }

    @Test
    fun computeCirclePhotoDrag_crosshairOriginStartsAtScreenCenter() {
        val matchState = VisualMatchState(
            endMatch = MatchedPoint(740f, 920f, 50f, 50f, 0.91f),
            frameWidth = 1080,
            frameHeight = 2400
        )
        val res = PhotoDragMath.computeCirclePhotoDrag(
            circleDownX = 900f,
            circleDownY = 1800f,
            circleCurrX = 910f,
            circleCurrY = 1790f,
            matchState = matchState,
            snapMode = SnapTargetMode.SKIP_BODY_TO_HEAD,
            skipBodyToHead = true,
            instantSnapEnabled = true,
            learnedHeadOffsetXRatio = 0f,
            learnedHeadOffsetYRatio = -0.14f,
            aimOriginMode = AimOriginMode.SCREEN_CROSSHAIR
        )
        assertEquals(540f, res.startX, 0.01f)
        assertEquals(1200f, res.startY, 0.01f)
        assertEquals(740f, res.targetEndX, 0.5f)
        assertEquals(920f, res.targetEndY, 0.5f)
    }

    @Test
    fun computeCirclePhotoDrag_derivesHeadFromPortableSavedOffsetWhenOnlyBodySeen() {
        val matchState = VisualMatchState(
            startMatch = MatchedPoint(500f, 900f, 80f, 80f, 0.88f),
            endMatch = null,
            frameWidth = 1080,
            frameHeight = 2400
        )
        val res = PhotoDragMath.computeCirclePhotoDrag(
            circleDownX = 850f,
            circleDownY = 1700f,
            circleCurrX = 856f,
            circleCurrY = 1692f,
            matchState = matchState,
            snapMode = SnapTargetMode.SKIP_BODY_TO_HEAD,
            skipBodyToHead = true,
            instantSnapEnabled = true,
            learnedHeadOffsetXRatio = 0.0f,
            learnedHeadOffsetYRatio = -0.15f,
            fallbackFrameWidth = 1080,
            fallbackFrameHeight = 2400
        )
        assertTrue(res.skippedBodyToHead)
        assertEquals(500f, res.targetEndX, 0.5f)
        assertEquals(540f, res.targetEndY, 0.5f)
        assertEquals(80, MAX_TRACKED_OBJECTS)
    }

    @Test
    fun computeCirclePhotoDrag_startToEndModeUsesStartAndEndPoints() {
        val matchState = VisualMatchState(
            startMatch = MatchedPoint(420f, 760f, 80f, 80f, 0.90f),
            endMatch = MatchedPoint(460f, 520f, 70f, 70f, 0.92f),
            frameWidth = 1080,
            frameHeight = 2400
        )
        val res = PhotoDragMath.computeCirclePhotoDrag(
            circleDownX = 200f,
            circleDownY = 1600f,
            circleCurrX = 210f,
            circleCurrY = 1590f,
            matchState = matchState,
            snapMode = SnapTargetMode.START_TO_END,
            skipBodyToHead = false,
            instantSnapEnabled = true,
            learnedHeadOffsetXRatio = 0f,
            learnedHeadOffsetYRatio = -0.14f
        )
        assertEquals(420f, res.startX, 0.01f)
        assertEquals(760f, res.startY, 0.01f)
        assertEquals(460f, res.targetEndX, 0.5f)
        assertEquals(520f, res.targetEndY, 0.5f)
    }
}
