package com.hwb.aianswerer.ui.navigation

import androidx.compose.runtime.MonotonicFrameClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DampedDragAnimationTest {

    private class TestMonotonicFrameClock(
        private var frameTimeNanos: Long = 0L,
        private val frameStepNanos: Long = 16_000_000L
    ) : MonotonicFrameClock {
        private val waiters = mutableListOf<(Long) -> Unit>()

        override suspend fun <R> withFrameNanos(onFrame: (frameTimeNanos: Long) -> R): R =
            suspendCancellableCoroutine { cont ->
                val waiter: (Long) -> Unit = { time ->
                    if (cont.isActive) {
                        cont.resumeWith(runCatching { onFrame(time) })
                    }
                }
                waiters.add(waiter)
                cont.invokeOnCancellation { waiters.remove(waiter) }
            }

        fun advanceFrame(stepNanos: Long = frameStepNanos) {
            frameTimeNanos += stepNanos
            val pending = waiters.toList()
            waiters.clear()
            pending.forEach { it(frameTimeNanos) }
        }
    }

    @Test
    fun dragTargetIsAvailableBeforeTheSpringRuns() = runTest {
        val clock = TestMonotonicFrameClock()
        val animJob = Job(backgroundScope.coroutineContext[Job])
        val animation = animation(CoroutineScope(backgroundScope.coroutineContext + animJob + clock))

        animation.updateValue(animation.targetValue + 0.25f)
        animation.updateValue(animation.targetValue + 0.25f)

        assertEquals(0.5f, animation.targetValue, 0f)

        runCurrent()
        assertEquals(0.5f, animation.value, 0.0001f)
    }

    @Test
    fun selectingTheDragDestinationDoesNotLaunchAnotherAnimation() = runTest {
        val clock = TestMonotonicFrameClock()
        val animJob = Job(backgroundScope.coroutineContext[Job])
        val animation = animation(CoroutineScope(backgroundScope.coroutineContext + animJob + clock))

        animation.settleAfterDrag(1f)
        runCurrent()
        val settlingJobs = animJob.children.toList()
        assertEquals(1, settlingJobs.size)
        assertTrue(settlingJobs.single().isActive)

        animation.animateToValue(1f)
        runCurrent()

        assertEquals(settlingJobs, animJob.children.toList())

        // Advance deterministic frames and verify the spring cleanly reaches its destination.
        repeat(90) {
            clock.advanceFrame()
            runCurrent()
        }
        assertEquals(1f, animation.value, 0.005f)
    }

    @Test
    fun snapToValueAsyncCancelsInFlightSettleAndSyncsImmediately() = runTest {
        val clock = TestMonotonicFrameClock()
        val animJob = Job(backgroundScope.coroutineContext[Job])
        val animation = animation(CoroutineScope(backgroundScope.coroutineContext + animJob + clock))

        animation.settleAfterDrag(2f)
        runCurrent()
        clock.advanceFrame()
        runCurrent()

        animation.snapToValueAsync(0.75f)
        runCurrent()

        assertFalse(animation.isDragging)
        assertEquals(0.75f, animation.targetValue, 0f)
        assertEquals(0.75f, animation.value, 0.0001f)
        assertEquals(0f, animation.velocity, 0.0001f)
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
