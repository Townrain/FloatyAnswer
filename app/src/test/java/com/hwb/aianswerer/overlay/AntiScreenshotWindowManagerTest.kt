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
    fun `API 31+ stealth layout omits FLAG_SECURE to prevent black box conflict`() {
        val (ctx, _) = createContext()
        val wm = FloatingWindowManager(ctx, sdkIntProvider = { 34 })

        assertTrue(wm.usesSkipScreenshotForStealth)
        val params = wm.createLayoutParams(FloatingWindowManager.WindowId.A, 40, isStealth = true)
        assertEquals(0, params.flags and WindowManager.LayoutParams.FLAG_SECURE)
    }

    @Test
    fun `API 31+ attach applies skipScreenshot when requested`() {
        val (ctx, _) = createContext()
        val applied = mutableListOf<Pair<View, Boolean>>()
        val wm = FloatingWindowManager(
            context = ctx,
            sdkIntProvider = { 34 },
            skipScreenshotApplier = { view, enabled -> applied.add(view to enabled) }
        )

        val view = mockk<View>(relaxed = true)
        val params = wm.createLayoutParams(FloatingWindowManager.WindowId.A, 40, isStealth = true)
        wm.attachA(view, params, applySkipScreenshot = true)

        assertEquals(1, applied.size)
        assertSame(view, applied.first().first)
        assertTrue(applied.first().second)
    }

    @Test
    fun `API 31+ setAllStealthProtection clears FLAG_SECURE and toggles skipScreenshot on all attached views`() {
        val (ctx, _) = createContext()
        val applied = mutableListOf<Pair<View, Boolean>>()
        val wm = FloatingWindowManager(
            context = ctx,
            sdkIntProvider = { 35 },
            skipScreenshotApplier = { view, enabled -> applied.add(view to enabled) }
        )

        val viewA = mockk<View>(relaxed = true)
        val viewD = mockk<View>(relaxed = true)
        val paramsA = WindowManager.LayoutParams(100, 100, 0, WindowManager.LayoutParams.FLAG_SECURE, 0)
        val paramsD = WindowManager.LayoutParams(200, 200, 0, WindowManager.LayoutParams.FLAG_SECURE, 0)
        wm.attachA(viewA, paramsA)
        wm.attachD(viewD, paramsD)

        wm.setAllStealthProtection(true)

        assertEquals(0, paramsA.flags and WindowManager.LayoutParams.FLAG_SECURE)
        assertEquals(0, paramsD.flags and WindowManager.LayoutParams.FLAG_SECURE)
        assertEquals(2, applied.size)
        assertTrue(applied.all { it.second })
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

        assertTrue((paramsA.flags and WindowManager.LayoutParams.FLAG_SECURE) != 0)
        assertTrue(applied.isEmpty())
    }
}
