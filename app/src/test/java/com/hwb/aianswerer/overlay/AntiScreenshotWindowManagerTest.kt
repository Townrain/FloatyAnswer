package com.hwb.aianswerer.overlay

import android.content.Context
import android.content.res.Resources
import android.util.DisplayMetrics
import android.view.View
import android.view.WindowManager
import com.hwb.aianswerer.FloatingWindowManager
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = android.app.Application::class)
class AntiScreenshotWindowManagerTest {

    private fun createContext(): Pair<Context, WindowManager> {
        val mockWm = mockk<WindowManager>(relaxed = true)
        val mockRes = mockk<Resources>(relaxed = true).apply {
            every { displayMetrics } returns DisplayMetrics().apply { density = 2f }
        }
        val ctx = mockk<Context>(relaxed = true).apply {
            every { getSystemService(Context.WINDOW_SERVICE) } returns mockWm
            every { resources } returns mockRes
        }
        return ctx to mockWm
    }

    @Test
    fun `API 31+ stealth layout is protected before its surface exists`() {
        val (ctx, _) = createContext()
        val wm = FloatingWindowManager(ctx, sdkIntProvider = { 34 })

        assertTrue(wm.usesSkipScreenshotForStealth)
        val params = wm.createLayoutParams(FloatingWindowManager.WindowId.A, 40, isStealth = true)
        assertTrue(isSecure(params))
    }

    @Test
    fun `API 31+ attach applies skipScreenshot when requested`() {
        val (ctx, windowManager) = createContext()
        val applied = mutableListOf<Pair<View, Boolean>>()
        val wm = FloatingWindowManager(
            context = ctx,
            sdkIntProvider = { 34 },
            skipScreenshotApplier = { view, enabled -> applied.add(view to enabled) }
        )

        val view = mockk<View>(relaxed = true)
        val params = wm.createLayoutParams(FloatingWindowManager.WindowId.A, 40, isStealth = false)
        every { windowManager.addView(view, params) } answers { assertTrue(isSecure(params)) }
        wm.attachA(view, params, applySkipScreenshot = true)

        assertEquals(1, applied.size)
        assertSame(view, applied.first().first)
        assertTrue(applied.first().second)
    }

    @Test
    fun `API 31+ remains secure when surface omission is unavailable and toggles for own capture`() {
        val (ctx, _) = createContext()
        val applied = mutableListOf<Pair<View, Boolean>>()
        val wm = FloatingWindowManager(
            context = ctx,
            sdkIntProvider = { 35 },
            skipScreenshotApplier = { view, enabled -> applied.add(view to enabled) }
        )

        val viewA = mockk<View>(relaxed = true)
        val viewD = mockk<View>(relaxed = true)
        val paramsA = wm.createLayoutParams(FloatingWindowManager.WindowId.A, 40, isStealth = false)
        val paramsD = wm.createLayoutParams(FloatingWindowManager.WindowId.D, 40, isStealth = false)
        wm.attachA(viewA, paramsA)
        wm.attachD(viewD, paramsD)

        wm.setAllStealthProtection(true)

        assertTrue(isSecure(paramsA))
        assertTrue(isSecure(paramsD))

        wm.setAllAlpha(0f)
        wm.setAllStealthProtection(false)
        assertFalse(isSecure(paramsA))
        assertFalse(isSecure(paramsD))
        assertEquals(0f, paramsA.alpha, 0f)
        assertEquals(0f, paramsD.alpha, 0f)

        wm.setAllStealthProtection(true)
        assertTrue(isSecure(paramsA))
        assertTrue(isSecure(paramsD))
        assertEquals(
            listOf(viewA to true, viewD to true, viewA to false, viewD to false, viewA to true, viewD to true),
            applied
        )
    }

    @Test
    fun `capture keeps existing and newly attached windows transparent until restoration`() {
        val (ctx, _) = createContext()
        val wm = FloatingWindowManager(ctx, sdkIntProvider = { 34 }, skipScreenshotApplier = { _, _ -> })
        val view = mockk<View>(relaxed = true)
        val params = wm.createLayoutParams(FloatingWindowManager.WindowId.A, 40, isStealth = true)
        wm.attachA(view, params)
        wm.setCaptureAlpha(0f)
        wm.setAllAlpha(1f)
        assertEquals(0f, params.alpha, 0f)
        wm.updateLayoutA(0, 0, 40, 40, 1f, 1080f, 1920f)
        wm.setAlpha(view, 0.5f)
        assertEquals(0f, params.alpha, 0f)
        val lateParams = wm.createLayoutParams(FloatingWindowManager.WindowId.C, 40, isStealth = true)
        wm.attachC(mockk(relaxed = true), lateParams, applySkipScreenshot = true)
        assertEquals(0f, lateParams.alpha, 0f)
        wm.setCaptureAlpha(0.99f)
        assertEquals(0.99f, params.alpha, 0f)
        assertEquals(0.99f, lateParams.alpha, 0f)
        wm.setAlpha(view, 0.5f)
        assertEquals(0.5f, params.alpha, 0f)
    }

    @Test
    fun `capture suppresses FLAG_SECURE on late-attached windows and mid-capture stealth refreshes until restored`() {
        val (ctx, _) = createContext()
        val applied = mutableListOf<Pair<View, Boolean>>()
        val wm = FloatingWindowManager(
            context = ctx,
            sdkIntProvider = { 34 },
            skipScreenshotApplier = { view, enabled -> applied.add(view to enabled) }
        )
        val viewA = mockk<View>(relaxed = true)
        val paramsA = wm.createLayoutParams(FloatingWindowManager.WindowId.A, 40, isStealth = true)
        wm.attachA(viewA, paramsA, applySkipScreenshot = true)
        applied.clear()

        // 进入取帧窗口：隐藏透明度并仅临时撤除 FLAG_SECURE，保留 setSkipScreenshot(true) 避免恢复黑块闪现
        wm.setCaptureAlpha(0f)
        wm.setCaptureStealthProtection(false)
        assertFalse(isSecure(paramsA))
        assertTrue("取帧期间不应提前撤除 setSkipScreenshot(true)", applied.isEmpty())

        // 取帧中途设置观察器刷新隐身态或挂载新窗口，均不得重新施加 FLAG_SECURE
        wm.setAllStealthProtection(true)
        assertFalse(isSecure(paramsA))
        val viewC = mockk<View>(relaxed = true)
        val paramsC = wm.createLayoutParams(FloatingWindowManager.WindowId.C, 40, isStealth = true)
        wm.attachC(viewC, paramsC, applySkipScreenshot = true)
        assertFalse(isSecure(paramsC))
        assertEquals(0f, paramsC.alpha, 0f)
        assertTrue(applied.isEmpty())

        // 取帧结束后先恢复保护再恢复透明度，既有窗口与中途挂载窗口均受保护
        wm.setCaptureStealthProtection(true)
        wm.setCaptureAlpha(0.99f)
        assertTrue(isSecure(paramsA))
        assertTrue(isSecure(paramsC))
        assertEquals(0.99f, paramsA.alpha, 0f)
        assertEquals(0.99f, paramsC.alpha, 0f)
        assertEquals(listOf(viewA to true, viewC to true), applied)
    }

    @Test
    fun `capture revokes retained skipScreenshot when stealth mode is disabled before restore`() {
        val (ctx, _) = createContext()
        val applied = mutableListOf<Pair<View, Boolean>>()
        val wm = FloatingWindowManager(
            context = ctx,
            sdkIntProvider = { 34 },
            skipScreenshotApplier = { view, enabled -> applied.add(view to enabled) }
        )
        val viewA = mockk<View>(relaxed = true)
        val paramsA = wm.createLayoutParams(FloatingWindowManager.WindowId.A, 40, isStealth = true)
        wm.attachA(viewA, paramsA, applySkipScreenshot = true)
        applied.clear()

        wm.setCaptureAlpha(0f)
        wm.setCaptureStealthProtection(false)
        assertTrue("取帧期间保留 setSkipScreenshot(true)", applied.isEmpty())

        // 取帧结束时用户已关闭隐身模式：在恢复可见度时补撤 skipScreenshot
        wm.setCaptureStealthProtection(false)
        wm.setCaptureAlpha(1.0f)
        assertFalse(isSecure(paramsA))
        assertEquals(1.0f, paramsA.alpha, 0f)
        assertEquals(listOf(viewA to false), applied)
    }

    @Test
    fun `non-stealth capture skips redundant skipScreenshot false transactions`() {
        val (ctx, _) = createContext()
        val applied = mutableListOf<Pair<View, Boolean>>()
        val wm = FloatingWindowManager(
            context = ctx,
            sdkIntProvider = { 34 },
            skipScreenshotApplier = { view, enabled -> applied.add(view to enabled) }
        )
        val viewA = mockk<View>(relaxed = true)
        val paramsA = wm.createLayoutParams(FloatingWindowManager.WindowId.A, 40, isStealth = false)
        wm.attachA(viewA, paramsA, applySkipScreenshot = false)

        wm.setCaptureAlpha(0f)
        wm.setCaptureStealthProtection(false)
        wm.setCaptureStealthProtection(false)
        wm.setCaptureAlpha(1.0f)

        assertTrue("非隐身模式截图不应触发多余的 setSkipScreenshot(false) 反射调用", applied.isEmpty())
    }

    @Test
    fun `API 30 setAllStealthProtection falls back to FLAG_SECURE without calling skipScreenshot`() {
        val (ctx, _) = createContext()
        val applied = mutableListOf<Pair<View, Boolean>>()
        val wm = FloatingWindowManager(
            context = ctx,
            sdkIntProvider = { 30 },
            skipScreenshotApplier = { view, enabled -> applied.add(view to enabled) }
        )

        assertFalse(wm.usesSkipScreenshotForStealth)
        val viewA = mockk<View>(relaxed = true)
        val paramsA = wm.createLayoutParams(FloatingWindowManager.WindowId.A, 40, isStealth = false)
        wm.attachA(viewA, paramsA)

        wm.setAllStealthProtection(true)

        assertTrue(isSecure(paramsA))
        assertTrue(applied.isEmpty())
    }

    @Test
    fun `AntiScreenshotHelper retries until success and stops when view is detached`() {
        val posted = mutableListOf<Runnable>()
        var attached = true
        val view = mockk<View>(relaxed = true).apply {
            every { isAttachedToWindow } answers { attached }
            every { post(any()) } answers {
                posted.add(firstArg())
                true
            }
            every { postDelayed(any(), any()) } answers {
                posted.add(firstArg())
                true
            }
        }
        var calls = 0
        try {
            AntiScreenshotHelper.immediateApplier = { _, _ ->
                calls++
                if (calls < 3) "SurfaceControl invalid" else null
            }
            AntiScreenshotHelper.applyTo(view, skipScreenshot = true, sdkInt = 34)
            while (posted.isNotEmpty()) {
                posted.removeAt(0).run()
            }
            assertEquals("应在第三次尝试成功并停止重试", 3, calls)

            // 视图已 detach 时不执行任何反射调用或继续重试
            calls = 0
            attached = false
            AntiScreenshotHelper.applyTo(view, skipScreenshot = false, sdkInt = 34)
            while (posted.isNotEmpty()) {
                posted.removeAt(0).run()
            }
            assertEquals("未挂载的 View 不应继续重试", 0, calls)
        } finally {
            AntiScreenshotHelper.immediateApplier = null
        }
    }

    @Test
    fun `AntiScreenshotHelper newer request supersedes stale queued retries`() {
        val posted = mutableListOf<Runnable>()
        val view = mockk<View>(relaxed = true).apply {
            every { isAttachedToWindow } returns true
            every { post(any()) } answers {
                posted.add(firstArg())
                true
            }
            every { postDelayed(any(), any()) } answers {
                posted.add(firstArg())
                true
            }
        }
        val observed = mutableListOf<Boolean>()
        try {
            AntiScreenshotHelper.immediateApplier = { _, skip ->
                observed.add(skip)
                null
            }
            AntiScreenshotHelper.applyTo(view, skipScreenshot = true, sdkInt = 34)
            AntiScreenshotHelper.applyTo(view, skipScreenshot = false, sdkInt = 34)
            assertEquals(2, posted.size)

            // 先执行旧请求（应被版本号忽略），再执行新请求
            posted[0].run()
            posted[1].run()
            assertEquals(listOf(false), observed)
        } finally {
            AntiScreenshotHelper.immediateApplier = null
        }
    }

    private fun isSecure(params: WindowManager.LayoutParams) =
        params.flags and WindowManager.LayoutParams.FLAG_SECURE != 0
}
