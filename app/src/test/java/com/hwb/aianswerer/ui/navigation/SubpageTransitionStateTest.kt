package com.hwb.aianswerer.ui.navigation

import androidx.compose.runtime.MonotonicFrameClock
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SubpageTransitionStateTest {

    private class ManualFrameClock(
        private val frameStepNanos: Long = 16_000_000L
    ) : MonotonicFrameClock {
        private var frameTimeNanos: Long = 0L
        private val waiters = ArrayDeque<Pair<CancellableContinuation<Any?>, (Long) -> Any?>>()

        @Suppress("UNCHECKED_CAST")
        override suspend fun <R> withFrameNanos(onFrame: (frameTimeNanos: Long) -> R): R =
            suspendCancellableCoroutine { cont ->
                val entry = (cont as CancellableContinuation<Any?>) to (onFrame as (Long) -> Any?)
                waiters.addLast(entry)
                cont.invokeOnCancellation { waiters.remove(entry) }
            }

        private fun stepFrame() {
            frameTimeNanos += frameStepNanos
            val count = waiters.size
            repeat(count) {
                val (cont, callback) = waiters.removeFirst()
                if (cont.isActive) {
                    cont.resumeWith(runCatching { callback(frameTimeNanos) })
                }
            }
        }

        private suspend fun flushDispatches() {
            repeat(4) { yield() }
        }

        suspend fun advanceFrames(count: Int) {
            repeat(count) {
                flushDispatches()
                stepFrame()
                flushDispatches()
            }
        }

        suspend fun advanceUntilIdle(maxFrames: Int = 200) {
            flushDispatches()
            var steps = 0
            while (waiters.isNotEmpty() && steps < maxFrames) {
                stepFrame()
                flushDispatches()
                steps++
            }
            assertTrue("Animation did not settle within $maxFrames frames", waiters.isEmpty())
        }
    }

    private fun runWithClock(block: suspend kotlinx.coroutines.CoroutineScope.(ManualFrameClock) -> Unit) {
        val clock = ManualFrameClock()
        runBlocking(clock) {
            block(clock)
        }
    }

    @Test
    fun openAndCloseTransitionsReachExactBounds() = runWithClock { clock ->
        val state = SubpageTransitionState()
        assertEquals(0f, state.progress, 0f)
        assertFalse(state.targetOpen)

        val openJob = launch { state.animateOpen() }
        clock.advanceUntilIdle()
        assertTrue(openJob.isCompleted)
        assertTrue(state.targetOpen)
        assertEquals(1f, state.progress, 0.0001f)

        val closeJob = launch { state.animateClose() }
        clock.advanceUntilIdle()
        assertTrue(closeJob.isCompleted)
        assertFalse(state.targetOpen)
        assertEquals(0f, state.progress, 0.0001f)
    }

    @Test
    fun snapBackIsIgnoredWhenTargetOpenIsFalsePreventingZombieDeadlock() = runWithClock { clock ->
        val state = SubpageTransitionState()
        val openJob = launch { state.animateOpen() }
        clock.advanceUntilIdle()
        assertTrue(openJob.isCompleted)

        assertTrue(state.beginPredictiveBack())
        state.dragPredictiveBack(0.4f)
        assertEquals(0.6f, state.progress, 0.001f)

        // 模拟 onCancel 排队 snapBack，但在其执行前 activeSubpage 置空并触发 animateClose
        val session = state.cancelPredictiveBack()
        val queuedSnapBack = launch { state.snapBackFromCancel(session) }
        val queuedDirectSnapBack = launch { state.snapBack() }

        state.syncTargetOpen(false)
        val closeJob = launch { state.animateClose() }

        clock.advanceUntilIdle()
        assertTrue(queuedSnapBack.isCompleted)
        assertTrue(queuedDirectSnapBack.isCompleted)
        assertTrue(closeJob.isCompleted)
        assertFalse(state.targetOpen)
        assertFalse(state.isPredictiveBackActive)
        assertEquals(0f, state.progress, 0.0001f)
    }

    @Test
    fun animateCloseCancelsInFlightSnapBackAndFinishesAtZero() = runWithClock { clock ->
        val state = SubpageTransitionState()
        launch { state.animateOpen() }
        clock.advanceUntilIdle()

        assertTrue(state.beginPredictiveBack())
        state.dragPredictiveBack(0.7f)
        assertEquals(0.3f, state.progress, 0.001f)

        val snapJob = launch { state.snapBack() }
        clock.advanceFrames(5)
        assertTrue(snapJob.isActive)
        assertTrue(state.progress > 0.3f)

        state.syncTargetOpen(false)
        val closeJob = launch { state.animateClose() }
        clock.advanceUntilIdle()

        assertTrue(snapJob.isCompleted)
        assertTrue(closeJob.isCompleted)
        assertEquals(0f, state.progress, 0.0001f)
    }

    @Test
    fun beginPredictiveBackInterruptsInFlightAnimateOpenAndMapsFromCapturedProgress() = runWithClock { clock ->
        val state = SubpageTransitionState()
        val openJob = launch { state.animateOpen() }

        clock.advanceFrames(10)
        assertTrue(openJob.isActive)
        val midProgress = state.progress
        assertTrue("expected mid-flight open progress, got $midProgress", midProgress in 0.05f..0.95f)

        assertTrue(state.beginPredictiveBack())
        assertTrue(state.isPredictiveBackActive)
        // 重复 beginPredictiveBack 应被拒绝
        assertFalse(state.beginPredictiveBack())

        val holdJob = launch(start = CoroutineStart.UNDISPATCHED) { state.holdPredictiveBack() }
        yield()
        yield()
        assertTrue(openJob.isCompleted)
        assertTrue(holdJob.isCompleted)
        assertEquals(midProgress, state.progress, 0.001f)

        state.dragPredictiveBack(0.5f)
        assertEquals(midProgress * 0.5f, state.progress, 0.001f)

        state.dragPredictiveBack(1f)
        assertEquals(0f, state.progress, 0.001f)
    }

    @Test
    fun beginPredictiveBackInterruptsInFlightSnapBack() = runWithClock { clock ->
        val state = SubpageTransitionState()
        launch { state.animateOpen() }
        clock.advanceUntilIdle()

        assertTrue(state.beginPredictiveBack())
        state.dragPredictiveBack(0.8f)
        assertEquals(0.2f, state.progress, 0.001f)

        val snapJob = launch { state.snapBack() }
        clock.advanceFrames(4)
        assertTrue(snapJob.isActive)
        val interruptedProgress = state.progress
        assertTrue(interruptedProgress in 0.21f..0.99f)

        assertTrue(state.beginPredictiveBack())
        val holdJob = launch(start = CoroutineStart.UNDISPATCHED) { state.holdPredictiveBack() }
        yield()
        yield()
        assertTrue(snapJob.isCompleted)
        assertTrue(holdJob.isCompleted)

        state.dragPredictiveBack(0.25f)
        assertEquals(interruptedProgress * 0.75f, state.progress, 0.001f)
    }

    @Test
    fun dragPredictiveBackIgnoresNonFiniteValuesAndClampsOutOfRangeValues() = runWithClock { clock ->
        val state = SubpageTransitionState()
        launch { state.animateOpen() }
        clock.advanceUntilIdle()
        assertTrue(state.beginPredictiveBack())

        state.dragPredictiveBack(0.3f)
        assertEquals(0.7f, state.progress, 0.001f)

        state.dragPredictiveBack(Float.NaN)
        assertEquals(0.7f, state.progress, 0.001f)

        state.dragPredictiveBack(Float.POSITIVE_INFINITY)
        assertEquals(0.7f, state.progress, 0.001f)

        state.dragPredictiveBack(Float.NEGATIVE_INFINITY)
        assertEquals(0.7f, state.progress, 0.001f)

        state.dragPredictiveBack(-0.5f)
        assertEquals(1f, state.progress, 0.001f)

        state.dragPredictiveBack(1.8f)
        assertEquals(0f, state.progress, 0.001f)
    }

    @Test
    fun predictiveBackRejectedWhenClosedAndSafeCancelClearsStateWithoutSnapping() = runWithClock { clock ->
        val state = SubpageTransitionState()
        assertFalse(state.beginPredictiveBack())

        launch { state.animateOpen() }
        clock.advanceUntilIdle()
        assertTrue(state.beginPredictiveBack())
        state.dragPredictiveBack(0.4f)
        assertEquals(0.6f, state.progress, 0.001f)

        // 模拟 onDispose / 同步取消：清理手势标记且不强行拉回 1f
        val session = state.cancelPredictiveBack()
        assertFalse(state.isPredictiveBackActive)
        assertEquals(0.6f, state.progress, 0.001f)

        // 取消后迟到的 dragPredictiveBack 必须被忽略
        state.dragPredictiveBack(0.9f)
        assertEquals(0.6f, state.progress, 0.001f)

        // 若在旧取消任务执行前已开始新一轮手势，旧 session 的 snapBackFromCancel 必须跳过
        assertTrue(state.beginPredictiveBack())
        state.snapBackFromCancel(session)
        assertTrue(state.isPredictiveBackActive)
        assertEquals(0.6f, state.progress, 0.001f)

        // 关闭态同步会立即清除手势激活状态
        state.syncTargetOpen(false)
        assertFalse(state.isPredictiveBackActive)
        assertFalse(state.beginPredictiveBack())
    }

    @Test
    fun durationsScaleProportionallyToRemainingDistance() {
        assertEquals(SubpageMotion.OPEN_DURATION_MILLIS, SubpageMotion.openDurationMillis(0f))
        assertEquals(210, SubpageMotion.openDurationMillis(0.5f))
        assertEquals(SubpageMotion.MIN_OPEN_DURATION_MILLIS, SubpageMotion.openDurationMillis(0.95f))

        assertEquals(SubpageMotion.CLOSE_DURATION_MILLIS, SubpageMotion.closeDurationMillis(1f))
        assertEquals(164, SubpageMotion.closeDurationMillis(0.5f))
        assertEquals(SubpageMotion.MIN_CLOSE_DURATION_MILLIS, SubpageMotion.closeDurationMillis(0.05f))

        assertEquals(SubpageMotion.SNAP_BACK_DURATION_MILLIS, SubpageMotion.snapBackDurationMillis(0f))
        assertEquals(116, SubpageMotion.snapBackDurationMillis(0.5f))
        assertEquals(SubpageMotion.MIN_SNAP_BACK_DURATION_MILLIS, SubpageMotion.snapBackDurationMillis(0.99f))
    }

    @Test
    fun detailCornerRadiusAndShadowDisableAtIdleAndDockedAndTaperSmoothlyNearDock() {
        // 空闲态与停靠态完全关闭裁切和投影
        assertEquals(0, detailCornerRadiusDp(0f))
        assertEquals(0f, detailShadowFraction(0f), 0f)
        assertEquals(0, detailCornerRadiusDp(0.001f))
        assertEquals(0f, detailShadowFraction(0.001f), 0f)
        assertEquals(0, detailCornerRadiusDp(0.999f))
        assertEquals(0f, detailShadowFraction(0.999f), 0f)
        assertEquals(0, detailCornerRadiusDp(1f))
        assertEquals(0f, detailShadowFraction(1f), 0f)
        assertEquals(0, detailCornerRadiusDp(1.0003f))
        assertEquals(0f, detailShadowFraction(1.0003f), 0f)

        // 中段过渡保持满额圆角与投影
        assertEquals(SubpageMotion.CORNER_RADIUS_DP, detailCornerRadiusDp(0.5f))
        assertEquals(1f, detailShadowFraction(0.5f), 0.001f)
        assertEquals(SubpageMotion.CORNER_RADIUS_DP, detailCornerRadiusDp(0.85f))
        assertEquals(1f, detailShadowFraction(0.85f), 0.001f)

        // 接近停靠（0.85..0.999）平滑收拢至 0，避免停靠瞬间跳变
        assertEquals(13, detailCornerRadiusDp(0.925f))
        assertEquals(0.5f, detailShadowFraction(0.925f), 0.01f)
        assertTrue(detailCornerRadiusDp(0.97f) in 1..8)
        assertTrue(detailShadowFraction(0.97f) in 0.1f..0.3f)
    }
}
