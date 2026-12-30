package com.hwb.aianswerer.ui.navigation

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class DampedDragAnimationTest {
    @Test
    fun dragTargetIsAvailableBeforeTheSpringRuns() = runTest {
        val animation = animation(backgroundScope)

        animation.updateValue(animation.targetValue + 0.25f)
        animation.updateValue(animation.targetValue + 0.25f)

        assertEquals(0.5f, animation.targetValue, 0f)
    }

    @Test
    fun selectingTheDragDestinationDoesNotLaunchAnotherAnimation() = runTest {
        val animation = animation(backgroundScope)
        animation.settleAfterDrag(1f)
        val settlingJobs = backgroundScope.coroutineContext[Job]!!.children.toList()
        assertEquals(1, settlingJobs.size)

        animation.animateToValue(1f)

        assertEquals(settlingJobs, backgroundScope.coroutineContext[Job]!!.children.toList())
    }

    private fun animation(scope: CoroutineScope) = DampedDragAnimation(
        animationScope = scope,
        initialValue = 0f,
        valueRange = 0f..3f,
        visibilityThreshold = 0.001f,
        initialScale = 1f,
        pressedScale = 1.3f,
        onDragStarted = {},
        onDragStopped = {},
        onDrag = { _, _ -> }
    )
}
