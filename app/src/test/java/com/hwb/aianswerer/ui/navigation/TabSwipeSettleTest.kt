package com.hwb.aianswerer.ui.navigation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TabSwipeSettleTest {

    @Test
    fun zeroDistanceReturnsImmediateZeroDuration() {
        val settle = TabSwipeSettle.fromRelease(startOffset = -1f, endOffset = -1f, velocity = -2f)
        assertEquals(0, settle.durationMillis)
        assertEquals(0f, settle.transform(0f), 0f)
        assertEquals(1f, settle.transform(1f), 0f)
    }

    @Test
    fun fastForwardReleaseStaysMonotonicWithoutOvershoot() {
        val settle = TabSwipeSettle.fromRelease(startOffset = -0.35f, endOffset = -1f, velocity = -8f)
        assertTrue(settle.durationMillis >= 90)
        assertEquals(0f, settle.transform(0f), 0.0001f)
        assertEquals(1f, settle.transform(1f), 0.0001f)

        var previous = 0f
        for (step in 1..100) {
            val value = settle.transform(step / 100f)
            assertTrue("Expected monotonic progression at step=$step: $value < $previous", value >= previous - 1e-5f)
            assertTrue("Expected no overshoot above 1f at step=$step: $value", value <= 1f + 1e-5f)
            previous = value
        }
    }

    @Test
    fun reverseVelocityDriftsWithinThreePercentBudgetAndLandsAtOne() {
        val settle = TabSwipeSettle.fromRelease(startOffset = -0.2f, endOffset = 0f, velocity = -4f)
        assertTrue(settle.durationMillis > 0)
        var minValue = 0f
        for (step in 0..100) {
            val value = settle.transform(step / 100f)
            if (value < minValue) minValue = value
        }
        // Travel distance is 0.2; 3% of a page equals 0.15 of travel.
        assertTrue("Reverse drift exceeded budget: $minValue", minValue >= -0.16f)
        assertEquals(1f, settle.transform(1f), 0.0001f)
    }

    @Test
    fun outOfRangeStartOffsetClampsRoomDefensivelyWithoutThrowing() {
        val settleFromNegativeOver = TabSwipeSettle.fromRelease(startOffset = -1.5f, endOffset = 0f, velocity = -3f)
        val settleFromPositiveOver = TabSwipeSettle.fromRelease(startOffset = 1.5f, endOffset = 0f, velocity = 3f)
        assertTrue(settleFromNegativeOver.durationMillis > 0)
        assertTrue(settleFromPositiveOver.durationMillis > 0)
        assertEquals(0f, settleFromNegativeOver.transform(0f), 0.0001f)
        assertEquals(1f, settleFromNegativeOver.transform(1f), 0.0001f)
        assertEquals(0f, settleFromPositiveOver.transform(0f), 0.0001f)
        assertEquals(1f, settleFromPositiveOver.transform(1f), 0.0001f)
    }
}
