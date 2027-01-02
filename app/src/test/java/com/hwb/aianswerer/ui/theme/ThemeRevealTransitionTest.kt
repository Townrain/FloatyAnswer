package com.hwb.aianswerer.ui.theme

import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot

@OptIn(ExperimentalCoroutinesApi::class)
class ThemeRevealTransitionTest {

    /** 确定性帧时钟：每帧推进 16ms，便于在纯 JVM 单测中驱动真实的 Animatable.animateTo */
    private class SteppingFrameClock(private val stepNanos: Long = 16_000_000L) : MonotonicFrameClock {
        private var currentNanos = 0L
        override suspend fun <R> withFrameNanos(onFrame: (frameTimeNanos: Long) -> R): R {
            currentNanos += stepNanos
            return onFrame(currentNanos)
        }
    }

    @Test
    fun `resolveRevealOrigin falls back to center and clamps out-of-bounds`() {
        assertEquals(Offset(540f, 1200f), resolveRevealOrigin(null, 1080f, 2400f))
        assertEquals(Offset(540f, 1200f), resolveRevealOrigin(Offset(Float.NaN, 100f), 1080f, 2400f))
        assertEquals(Offset(0f, 2400f), resolveRevealOrigin(Offset(-50f, 3000f), 1080f, 2400f))
        assertEquals(Offset(320f, 640f), resolveRevealOrigin(Offset(320f, 640f), 1080f, 2400f))
        assertEquals(Offset.Zero, resolveRevealOrigin(Offset(10f, 10f), 0f, 2400f))
    }

    @Test
    fun `circularRevealMaxRadius covers farthest corner from any origin`() {
        val w = 1000f
        val h = 2000f
        assertEquals(hypot(500f, 1000f), circularRevealMaxRadius(500f, 1000f, w, h), 1e-3f)
        assertEquals(hypot(1000f, 2000f), circularRevealMaxRadius(0f, 0f, w, h), 1e-3f)
        assertEquals(hypot(800f, 1700f), circularRevealMaxRadius(200f, 300f, w, h), 1e-3f)
        assertEquals(hypot(1000f, 2000f), circularRevealMaxRadius(-100f, 2500f, w, h), 1e-3f)
        assertEquals(0f, circularRevealMaxRadius(100f, 100f, 0f, h), 1e-3f)
    }

    @Test
    fun `circularRevealRadius grows monotonically and clears feather margin at completion`() {
        val maxR = 1500f
        val feather = 30f
        assertEquals(0f, circularRevealRadius(0f, maxR, feather), 1e-4f)
        assertEquals(0f, circularRevealRadius(-0.2f, maxR, feather), 1e-4f)
        assertEquals(maxR + feather, circularRevealRadius(1f, maxR, feather), 1e-4f)
        assertEquals(maxR + feather, circularRevealRadius(1.4f, maxR, feather), 1e-4f)

        var prev = 0f
        for (i in 1..20) {
            val r = circularRevealRadius(i / 20f, maxR, feather)
            assertTrue("radius must increase monotonically: prev=$prev, current=$r", r > prev)
            prev = r
        }
    }

    @Test
    fun `circularRevealRingAlpha vanishes at endpoints and stays subtle mid-sweep`() {
        assertEquals(0f, circularRevealRingAlpha(0f), 1e-5f)
        assertEquals(0f, circularRevealRingAlpha(1f), 1e-5f)
        assertEquals(0f, circularRevealRingAlpha(-0.1f), 1e-5f)
        assertEquals(0f, circularRevealRingAlpha(1.2f), 1e-5f)

        val mid = circularRevealRingAlpha(0.4f)
        assertTrue("mid-sweep sheen should be visible and subtle, was $mid", mid in 0.05f..0.25f)
    }

    @Test
    fun `switchWithReveal captures snapshot, bumps snapToken, animates, and clears snapshot`() = runTest {
        val clock = SteppingFrameClock()
        val dispatcher = StandardTestDispatcher(testScheduler)
        val uiScope = CoroutineScope(dispatcher + clock)
        val fakeBitmap = mockk<ImageBitmap>(relaxed = true)
        val captureGate = CompletableDeferred<ImageBitmap?>()
        val frameGate = CompletableDeferred<Unit>()
        var appliedTheme = "old"

        val controller = ThemeRevealController(
            scope = uiScope,
            captureSnapshot = { captureGate.await() },
            animationsEnabled = { true },
            awaitFrameBeforeReveal = { frameGate.await() }
        )
        controller.rootTopLeftInRoot = Offset(10f, 20f)

        controller.switchWithReveal(
            originInRoot = Offset(110f, 220f),
            accentColor = Color(0xFFC96442),
            applyThemeChange = { appliedTheme = "anthropic" }
        )
        advanceUntilIdle()

        // 截帧未完成前不提前写入新主题，也不递增 snapToken
        assertEquals("old", appliedTheme)
        assertEquals(0, controller.snapToken)
        assertNull(controller.snapshot)

        // 截帧完成：立即挂载快照、落位新主题、重置进度为 0
        captureGate.complete(fakeBitmap)
        advanceUntilIdle()

        assertEquals("anthropic", appliedTheme)
        assertEquals(1, controller.snapToken)
        assertSame(fakeBitmap, controller.snapshot)
        assertEquals(Offset(100f, 200f), controller.origin)
        assertEquals(0f, controller.progress.value, 1e-4f)

        // 放行首帧等待后，波纹跑完并自动卸载覆盖层
        frameGate.complete(Unit)
        advanceUntilIdle()

        assertEquals(1f, controller.progress.value, 1e-4f)
        assertNull(controller.snapshot)
    }

    @Test
    fun `switchWithReveal falls back to palette blend when snapshot capture returns null`() = runTest {
        val clock = SteppingFrameClock()
        val dispatcher = StandardTestDispatcher(testScheduler)
        val uiScope = CoroutineScope(dispatcher + clock)
        var appliedCount = 0

        val controller = ThemeRevealController(
            scope = uiScope,
            captureSnapshot = { null },
            animationsEnabled = { true },
            awaitFrameBeforeReveal = {}
        )

        controller.switchWithReveal(
            originInRoot = Offset(100f, 100f),
            accentColor = Color.Blue,
            applyThemeChange = { appliedCount++ }
        )
        advanceUntilIdle()

        assertEquals(1, appliedCount)
        // 未递增 snapToken，确保 ThemeManager 走原有 520ms 调色板柔和渐变兜底
        assertEquals(0, controller.snapToken)
        assertNull(controller.snapshot)
    }

    @Test
    fun `switchWithReveal skips snapshot capture when system animations are disabled`() = runTest {
        val clock = SteppingFrameClock()
        val dispatcher = StandardTestDispatcher(testScheduler)
        val uiScope = CoroutineScope(dispatcher + clock)
        var captureCalled = false
        var appliedTheme = "old"

        val controller = ThemeRevealController(
            scope = uiScope,
            captureSnapshot = {
                captureCalled = true
                mockk(relaxed = true)
            },
            animationsEnabled = { false },
            awaitFrameBeforeReveal = {}
        )

        controller.switchWithReveal(
            originInRoot = Offset(50f, 50f),
            accentColor = Color.Red,
            applyThemeChange = { appliedTheme = "linear" }
        )
        advanceUntilIdle()

        assertFalse(captureCalled)
        assertEquals("linear", appliedTheme)
        assertEquals(1, controller.snapToken)
        assertNull(controller.snapshot)
    }

    @Test
    fun `rapid second switch supersedes first without first finally clearing second snapshot`() = runTest {
        val clock = SteppingFrameClock()
        val dispatcher = StandardTestDispatcher(testScheduler)
        val uiScope = CoroutineScope(dispatcher + clock)
        val snap1 = mockk<ImageBitmap>(relaxed = true)
        val snap2 = mockk<ImageBitmap>(relaxed = true)
        val frameGate1 = CompletableDeferred<Unit>()
        val frameGate2 = CompletableDeferred<Unit>()
        var captureIndex = 0
        val applied = mutableListOf<String>()

        val controller = ThemeRevealController(
            scope = uiScope,
            captureSnapshot = {
                if (captureIndex++ == 0) snap1 else snap2
            },
            animationsEnabled = { true },
            awaitFrameBeforeReveal = {
                if (captureIndex == 1) frameGate1.await() else frameGate2.await()
            }
        )

        controller.switchWithReveal(Offset(50f, 50f), Color.Red) { applied += "anthropic" }
        advanceUntilIdle()
        assertSame(snap1, controller.snapshot)

        // 第一轮仍在进行时触发第二轮连点：第二轮替换快照，第一轮取消时的 finally 不得清空第二轮快照
        controller.switchWithReveal(Offset(300f, 400f), Color.Blue) { applied += "linear" }
        advanceUntilIdle()

        assertEquals(listOf("anthropic", "linear"), applied)
        assertEquals(2, controller.snapToken)
        assertSame(snap2, controller.snapshot)
        assertEquals(Offset(300f, 400f), controller.origin)

        frameGate2.complete(Unit)
        advanceUntilIdle()

        assertNull(controller.snapshot)
        assertEquals(1f, controller.progress.value, 1e-4f)
    }

    @Test
    fun `cancelReveal immediately clears active snapshot`() = runTest {
        val clock = SteppingFrameClock()
        val dispatcher = StandardTestDispatcher(testScheduler)
        val uiScope = CoroutineScope(dispatcher + clock)
        val snap = mockk<ImageBitmap>(relaxed = true)
        val frameGate = CompletableDeferred<Unit>()

        val controller = ThemeRevealController(
            scope = uiScope,
            captureSnapshot = { snap },
            animationsEnabled = { true },
            awaitFrameBeforeReveal = { frameGate.await() }
        )

        controller.switchWithReveal(Offset(10f, 10f), Color.Green) {}
        advanceUntilIdle()
        assertNotNull(controller.snapshot)

        controller.cancelReveal()
        advanceUntilIdle()
        assertNull(controller.snapshot)
    }
}
