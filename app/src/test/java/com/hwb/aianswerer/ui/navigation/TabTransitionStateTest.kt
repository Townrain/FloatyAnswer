package com.hwb.aianswerer.ui.navigation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TabTransitionStateTest {

    private fun TabTransitionState.advance(value: Float) {
        onProgress(value, plan!!)
    }

    @Test
    fun settledStateOnlyPlacesCurrentPageAndParksOthersAtTwo() {
        val state = TabTransitionState(AppTab.HOME)
        assertEquals(0f, state.offsetOf(AppTab.HOME), 0f)
        assertEquals(2f, state.offsetOf(AppTab.MODELS), 0f)
        assertEquals(2f, state.offsetOf(AppTab.EXTENSIONS), 0f)
        assertEquals(2f, state.offsetOf(AppTab.SETTINGS), 0f)
        assertTrue(state.isPagePlaced(AppTab.HOME))
        assertFalse(state.isPagePlaced(AppTab.MODELS))
        assertFalse(state.isPagePlaced(AppTab.EXTENSIONS))
        assertFalse(state.isPagePlaced(AppTab.SETTINGS))
        assertFalse(state.isTransitioning)
    }

    @Test
    fun forwardTransitionKeepsPagesAdjacentThenParksOldPageAtTwo() {
        val state = TabTransitionState(AppTab.HOME)
        state.prepare(AppTab.MODELS)
        val plan = state.plan!!
        assertTrue(state.isTransitioning)
        assertEquals(1, state.directions[AppTab.MODELS.ordinal])

        assertEquals(0f, state.offsetOf(AppTab.HOME), 0f)
        assertEquals(1f, state.offsetOf(AppTab.MODELS), 0f)
        assertEquals(2f, state.offsetOf(AppTab.EXTENSIONS), 0f)
        assertTrue(state.isPagePlaced(AppTab.HOME))
        assertTrue(state.isPagePlaced(AppTab.MODELS))
        assertFalse(state.isPagePlaced(AppTab.EXTENSIONS))

        state.advance(0.5f)
        assertEquals(-0.5f, state.offsetOf(AppTab.HOME), 0f)
        assertEquals(0.5f, state.offsetOf(AppTab.MODELS), 0f)
        assertEquals(1f, state.offsetOf(AppTab.MODELS) - state.offsetOf(AppTab.HOME), 0f)

        state.finish(plan)
        assertNull(state.plan)
        assertFalse(state.isTransitioning)
        assertEquals(0f, state.offsetOf(AppTab.MODELS), 0f)
        assertEquals(-2f, state.offsetOf(AppTab.HOME), 0f)
        assertEquals(2f, state.offsetOf(AppTab.EXTENSIONS), 0f)
        assertTrue(state.isPagePlaced(AppTab.MODELS))
        assertFalse(state.isPagePlaced(AppTab.HOME))
    }

    @Test
    fun backwardTransitionMirrorsOffsetsAndDirection() {
        val state = TabTransitionState(AppTab.EXTENSIONS)
        state.prepare(AppTab.HOME)
        val plan = state.plan!!
        assertEquals(-1, state.directions[AppTab.HOME.ordinal])
        state.advance(0.5f)
        assertEquals(0.5f, state.offsetOf(AppTab.EXTENSIONS), 0f)
        assertEquals(-0.5f, state.offsetOf(AppTab.HOME), 0f)
        assertEquals(1f, state.offsetOf(AppTab.EXTENSIONS) - state.offsetOf(AppTab.HOME), 0f)
        state.finish(plan)
        assertEquals(0f, state.offsetOf(AppTab.HOME), 0f)
        assertEquals(2f, state.offsetOf(AppTab.EXTENSIONS), 0f)
    }

    @Test
    fun rapidNextTapContinuesFromCurrentPositionsWithoutSnappingVisiblePages() {
        val state = TabTransitionState(AppTab.HOME)
        state.prepare(AppTab.MODELS)
        state.advance(0.5f)
        val homeBefore = state.offsetOf(AppTab.HOME)
        val modelsBefore = state.offsetOf(AppTab.MODELS)

        state.prepare(AppTab.EXTENSIONS)
        assertEquals(homeBefore, state.offsetOf(AppTab.HOME), 0f)
        assertEquals(modelsBefore, state.offsetOf(AppTab.MODELS), 0f)
        assertEquals(1.5f, state.offsetOf(AppTab.EXTENSIONS), 0f)
        assertEquals(state.offsetOf(AppTab.EXTENSIONS), state.offsetOf(AppTab.MODELS) + 1f, 0.0001f)
        assertTrue(state.isPagePlaced(AppTab.HOME))
        assertTrue(state.isPagePlaced(AppTab.MODELS))
        assertTrue(state.isPagePlaced(AppTab.EXTENSIONS))
        assertFalse(state.isPagePlaced(AppTab.SETTINGS))

        state.advance(1f)
        state.finish(state.plan!!)
        assertEquals(0f, state.offsetOf(AppTab.EXTENSIONS), 0f)
        assertEquals(-2f, state.offsetOf(AppTab.MODELS), 0f)
        assertEquals(-2f, state.offsetOf(AppTab.HOME), 0f)
    }

    @Test
    fun rapidBackTapReversesSmoothlyAndPreservesOldEntranceDirection() {
        val state = TabTransitionState(AppTab.HOME)
        state.prepare(AppTab.MODELS)
        state.advance(0.5f)
        val homeBefore = state.offsetOf(AppTab.HOME)
        val modelsBefore = state.offsetOf(AppTab.MODELS)

        state.prepare(AppTab.HOME)
        assertEquals(homeBefore, state.offsetOf(AppTab.HOME), 0f)
        assertEquals(modelsBefore, state.offsetOf(AppTab.MODELS), 0f)
        assertEquals(1, state.directions[AppTab.HOME.ordinal])
        assertTrue(state.isPagePlaced(AppTab.HOME))
        assertTrue(state.isPagePlaced(AppTab.MODELS))

        state.advance(0.5f)
        assertEquals(-0.25f, state.offsetOf(AppTab.HOME), 0f)
        assertEquals(0.75f, state.offsetOf(AppTab.MODELS), 0f)
        assertEquals(1f, state.offsetOf(AppTab.MODELS) - state.offsetOf(AppTab.HOME), 0f)
        state.advance(1f)
        state.finish(state.plan!!)
        assertEquals(0f, state.offsetOf(AppTab.HOME), 0f)
        assertEquals(2f, state.offsetOf(AppTab.MODELS), 0f)
    }

    @Test
    fun settledReentryUsesNewDirection() {
        val state = TabTransitionState(AppTab.HOME)
        state.prepare(AppTab.MODELS)
        state.advance(1f)
        state.finish(state.plan!!)

        state.prepare(AppTab.HOME)
        assertEquals(-1, state.directions[AppTab.HOME.ordinal])
        assertEquals(-1f, state.offsetOf(AppTab.HOME), 0f)
        assertEquals(0f, state.offsetOf(AppTab.MODELS), 0f)
        assertTrue(state.isPagePlaced(AppTab.HOME))
        assertTrue(state.isPagePlaced(AppTab.MODELS))
    }

    @Test
    fun skippedPagesStayOffscreenAndAreNotPlaced() {
        val state = TabTransitionState(AppTab.HOME)
        state.prepare(AppTab.SETTINGS)
        state.advance(0.5f)
        assertEquals(-0.5f, state.offsetOf(AppTab.HOME), 0f)
        assertEquals(2f, state.offsetOf(AppTab.MODELS), 0f)
        assertEquals(2f, state.offsetOf(AppTab.EXTENSIONS), 0f)
        assertEquals(0.5f, state.offsetOf(AppTab.SETTINGS), 0f)
        assertFalse(state.isPagePlaced(AppTab.MODELS))
        assertFalse(state.isPagePlaced(AppTab.EXTENSIONS))
        state.advance(1f)
        state.finish(state.plan!!)
        assertEquals(0f, state.offsetOf(AppTab.SETTINGS), 0f)
        assertEquals(-2f, state.offsetOf(AppTab.HOME), 0f)
        assertEquals(-2f, state.offsetOf(AppTab.MODELS), 0f)
        assertEquals(-2f, state.offsetOf(AppTab.EXTENSIONS), 0f)
    }
}
