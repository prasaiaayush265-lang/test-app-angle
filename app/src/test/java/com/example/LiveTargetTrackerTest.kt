package com.example

import com.example.data.MatchedPoint
import com.example.data.VisualMatchState
import com.example.domain.LiveTargetTracker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveTargetTrackerTest {

    @Test
    fun guessCorrection_predictsHeadAboveBodyWhenEndMissingDuringFastMotion() {
        val tracker = LiveTargetTracker()

        // Frame 1: Body at (500, 700), Head at (505, 580) -> offset (5, -120)
        val f1 = tracker.refine(
            raw = VisualMatchState(
                startMatch = MatchedPoint(500f, 700f, 40f, 40f, 0.85f),
                endMatch = MatchedPoint(505f, 580f, 35f, 35f, 0.82f),
                frameWidth = 1080,
                frameHeight = 2400
            ),
            enableGuessCorrection = true,
            enforceEndAboveStart = true,
            nearMeRadiusPx = 400f
        )
        assertNotNull(f1.endMatch)

        // Frame 2: Body moved to (540, 680), Head blurred/missed (null)
        val f2 = tracker.refine(
            raw = VisualMatchState(
                startMatch = MatchedPoint(540f, 680f, 40f, 40f, 0.83f),
                endMatch = null,
                frameWidth = 1080,
                frameHeight = 2400
            ),
            enableGuessCorrection = true,
            enforceEndAboveStart = true,
            nearMeRadiusPx = 400f
        )

        val guessedEnd = f2.endMatch
        assertNotNull(guessedEnd)
        assertTrue(guessedEnd!!.isGuessCorrected)
        // Must strictly remain above Body (y < 680) and never snap down to Leg
        assertTrue(guessedEnd.yPx < 680f)
        assertEquals(545f + (22f * 0.25f), guessedEnd.xPx, 6f)
    }

    @Test
    fun guessCorrection_tracksMovingAndJumpingHeadEvenWithoutBodyMatch() {
        val tracker = LiveTargetTracker()

        tracker.refine(
            raw = VisualMatchState(
                endMatch = MatchedPoint(400f, 500f, 40f, 40f, 0.9f, isAiLocked = true),
                frameWidth = 1080,
                frameHeight = 2400,
                timestampMs = 100L
            ),
            enableGuessCorrection = true,
            enforceEndAboveStart = true,
            nearMeRadiusPx = 600f
        )

        tracker.refine(
            raw = VisualMatchState(
                endMatch = MatchedPoint(430f, 470f, 40f, 40f, 0.9f, isAiLocked = true),
                frameWidth = 1080,
                frameHeight = 2400,
                timestampMs = 120L
            ),
            enableGuessCorrection = true,
            enforceEndAboveStart = true,
            nearMeRadiusPx = 600f
        )

        val predicted = tracker.refine(
            raw = VisualMatchState(
                endMatch = null,
                frameWidth = 1080,
                frameHeight = 2400,
                timestampMs = 136L
            ),
            enableGuessCorrection = true,
            enforceEndAboveStart = true,
            nearMeRadiusPx = 600f
        )

        val end = predicted.endMatch!!
        assertTrue(end.isGuessCorrected)
        assertTrue("Predicted jumping Head should keep moving right & upward", end.xPx > 430f && end.yPx < 470f)
    }
}
