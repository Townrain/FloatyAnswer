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

    @Test
    fun boundaryDragRejectionAllowsMidReboundRecapture() {
        val home = TabTransitionState(AppTab.HOME)
        assertFalse(home.canBeginInteractiveDrag(logicalDelta = 0.1f))
        assertFalse(home.canBeginInteractiveDrag(logicalDelta = 0f))
        assertTrue(home.canBeginInteractiveDrag(logicalDelta = -0.1f))

        val settings = TabTransitionState(AppTab.SETTINGS)
        assertFalse(settings.canBeginInteractiveDrag(logicalDelta = -0.1f))
        assertTrue(settings.canBeginInteractiveDrag(logicalDelta = 0.1f))

        val middle = TabTransitionState(AppTab.MODELS)
        assertTrue(middle.canBeginInteractiveDrag(logicalDelta = -0.1f))
        assertTrue(middle.canBeginInteractiveDrag(logicalDelta = 0.1f))

        // Mid-rebound recapture on HOME when already displaced (offset < 0) must allow dragging back right.
        assertTrue(home.beginInteractiveDrag())
        home.dragBy(-0.2f)
        assertNull(home.settleInteractiveDrag(velocity = 0f, isFling = false, canceled = false))
        home.advance(0.5f)
        assertTrue(home.offsetOf(AppTab.HOME) < 0f)
        assertTrue(home.canBeginInteractiveDrag(logicalDelta = 0.1f))
        assertTrue(home.canBeginInteractiveDrag(logicalDelta = -0.1f))
    }

    @Test
    fun interactiveDragUpdatesOffsetsPlacementIndicatorAndBackdropKey() {
        val state = TabTransitionState(AppTab.HOME)
        assertEquals(0f, state.backdropInvalidationKey(), 0f)
        assertNull(state.swipeIndicatorPosition())

        assertTrue(state.beginInteractiveDrag())
        assertEquals(AppTab.MODELS, state.dragBy(-0.4f))
        assertEquals(-0.4f, state.offsetOf(AppTab.HOME), 0.0001f)
        assertEquals(0.6f, state.offsetOf(AppTab.MODELS), 0.0001f)
        assertTrue(state.isPagePlaced(AppTab.HOME))
        assertTrue(state.isPagePlaced(AppTab.MODELS))
        assertFalse(state.isPagePlaced(AppTab.EXTENSIONS))
        assertEquals(0.4f, state.swipeIndicatorPosition()!!, 0.0001f)
        assertEquals(-0.4f, state.backdropInvalidationKey(), 0.0001f)

        assertEquals(AppTab.MODELS, state.settleInteractiveDrag(velocity = -1f, isFling = true, canceled = false))
        assertFalse(state.isInteractiveDragging)
        assertEquals(0f, state.backdropInvalidationKey(), 0.0001f)
        state.advance(0.5f)
        assertEquals(0.5f, state.backdropInvalidationKey(), 0.0001f)
        state.finish(state.plan!!)
        assertEquals(AppTab.MODELS.ordinal.toFloat(), state.backdropInvalidationKey(), 0f)
    }

    @Test
    fun fullDragZeroDurationCommitPreservesSwipeArrivalAcrossFinishAndClearsOnNextTap() {
        val state = TabTransitionState(AppTab.HOME)
        assertTrue(state.beginInteractiveDrag())
        state.dragBy(-1f)
        assertEquals(AppTab.MODELS, state.settleInteractiveDrag(velocity = 0f, isFling = false, canceled = false))
        assertEquals(0, state.plan!!.swipeSettle!!.durationMillis)

        // Synchronous finish(plan) for duration == 0 must preserve swipeArrival for LaunchedEffects.
        state.finish(state.plan!!)
        assertTrue(state.wasSelectedBySwipe(AppTab.MODELS))
        assertTrue(state.skipSectionEntrance(AppTab.MODELS))

        // Normal tap switch to a different tab must unconditionally clear stale swipeArrival.
        state.prepare(AppTab.EXTENSIONS)
        assertFalse(state.wasSelectedBySwipe(AppTab.MODELS))
        assertFalse(state.skipSectionEntrance(AppTab.MODELS))
        assertFalse(state.skipSectionEntrance(AppTab.EXTENSIONS))
    }

    @Test
    fun tappingSwipePreviewMidCancelSkipsSectionEntranceWithoutSnappingPill() {
        val state = TabTransitionState(AppTab.EXTENSIONS)
        // Previously enter MODELS from the right so directions[MODELS] == -1.
        state.prepare(AppTab.MODELS)
        state.finish(state.plan!!)
        assertEquals(-1, state.directions[AppTab.MODELS.ordinal])
        state.prepare(AppTab.HOME)
        state.finish(state.plan!!)

        // Drag HOME slightly left to reveal MODELS, release below 24% to start cancel rebound.
        assertTrue(state.beginInteractiveDrag())
        assertEquals(AppTab.MODELS, state.dragBy(-0.18f))
        assertNull(state.settleInteractiveDrag(velocity = 0f, isFling = false, canceled = false))
        assertEquals(AppTab.MODELS, state.plan!!.swipePreview)
        assertTrue(state.skipSectionEntrance(AppTab.MODELS))

        // Tap MODELS mid-rebound: section entrance stays skipped (no 32dp jump), direction updates
        // to +1, and wasSelectedBySwipe stays false so the bottom glass pill springs smoothly.
        state.prepare(AppTab.MODELS)
        assertTrue(state.skipSectionEntrance(AppTab.MODELS))
        assertFalse(state.wasSelectedBySwipe(AppTab.MODELS))
        assertEquals(1, state.directions[AppTab.MODELS.ordinal])
        assertEquals(0.82f, state.offsetOf(AppTab.MODELS), 0.001f)

        state.finish(state.plan!!)
        assertTrue(state.skipSectionEntrance(AppTab.MODELS))
        assertFalse(state.wasSelectedBySwipe(AppTab.MODELS))

        // Subsequent tap to EXTENSIONS clears the skipped-entrance flag.
        state.prepare(AppTab.EXTENSIONS)
        assertFalse(state.skipSectionEntrance(AppTab.MODELS))
    }

    @Test
    fun dualHandCrossTabTapDuringDragMaintainsSpacingWithoutOverlap() {
        // Forward case: dragging HOME -> MODELS to -0.4f while tapping EXTENSIONS.
        val forward = TabTransitionState(AppTab.HOME)
        assertTrue(forward.beginInteractiveDrag())
        forward.dragBy(-0.4f)
        forward.prepare(AppTab.EXTENSIONS)

        assertEquals(-0.4f, forward.offsetOf(AppTab.HOME), 0.0001f)
        assertEquals(0.6f, forward.offsetOf(AppTab.MODELS), 0.0001f)
        assertEquals(1.6f, forward.offsetOf(AppTab.EXTENSIONS), 0.0001f)
        assertTrue(forward.isPagePlaced(AppTab.HOME))
        assertTrue(forward.isPagePlaced(AppTab.MODELS))
        assertTrue(forward.isPagePlaced(AppTab.EXTENSIONS))
        assertFalse(forward.isPagePlaced(AppTab.SETTINGS))

        forward.advance(0.5f)
        assertEquals(1f, forward.offsetOf(AppTab.MODELS) - forward.offsetOf(AppTab.HOME), 0.0001f)
        assertEquals(1f, forward.offsetOf(AppTab.EXTENSIONS) - forward.offsetOf(AppTab.MODELS), 0.0001f)

        forward.advance(1f)
        assertEquals(0f, forward.offsetOf(AppTab.EXTENSIONS), 0.0001f)
        assertEquals(-1f, forward.offsetOf(AppTab.MODELS), 0.0001f)
        assertEquals(-2f, forward.offsetOf(AppTab.HOME), 0.0001f)

        // Reverse mirror case: dragging EXTENSIONS -> MODELS to +0.4f while tapping HOME.
        val reverse = TabTransitionState(AppTab.EXTENSIONS)
        assertTrue(reverse.beginInteractiveDrag())
        reverse.dragBy(0.4f)
        reverse.prepare(AppTab.HOME)

        assertEquals(0.4f, reverse.offsetOf(AppTab.EXTENSIONS), 0.0001f)
        assertEquals(-0.6f, reverse.offsetOf(AppTab.MODELS), 0.0001f)
        assertEquals(-1.6f, reverse.offsetOf(AppTab.HOME), 0.0001f)

        reverse.advance(0.5f)
        assertEquals(1f, reverse.offsetOf(AppTab.MODELS) - reverse.offsetOf(AppTab.HOME), 0.0001f)
        assertEquals(1f, reverse.offsetOf(AppTab.EXTENSIONS) - reverse.offsetOf(AppTab.MODELS), 0.0001f)

        reverse.advance(1f)
        assertEquals(0f, reverse.offsetOf(AppTab.HOME), 0.0001f)
        assertEquals(1f, reverse.offsetOf(AppTab.MODELS), 0.0001f)
        assertEquals(2f, reverse.offsetOf(AppTab.EXTENSIONS), 0.0001f)
    }
}
