package com.hwb.aianswerer.overlay

import android.app.Application
import android.content.Context
import android.content.res.Resources
import android.graphics.Color
import android.graphics.Insets
import android.graphics.Rect
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.util.DisplayMetrics
import android.view.Display
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.view.WindowMetrics
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.findViewTreeLifecycleOwner
import androidx.lifecycle.findViewTreeViewModelStoreOwner
import androidx.savedstate.findViewTreeSavedStateRegistryOwner
import com.hwb.aianswerer.Constants
import com.hwb.aianswerer.FloatingWindowManager
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class)
class OverlayFoundationTest {

    private fun createWindowManagerPair(): Pair<WindowManager, FloatingWindowManager> {
        val mockWm = mockk<WindowManager>(relaxed = true)
        val mockResources = mockk<Resources>(relaxed = true).apply {
            every { displayMetrics } returns DisplayMetrics().apply { density = 2f }
        }
        val mockContext = mockk<Context>(relaxed = true).apply {
            every { getSystemService(Context.WINDOW_SERVICE) } returns mockWm
            every { resources } returns mockResources
        }
        return mockWm to FloatingWindowManager(mockContext)
    }

    // ═════════════════════════════════════════════════════════════════
    // SafeScreenBounds & OverlayBoundsResolver
    // ═════════════════════════════════════════════════════════════════

    @Test
    fun `SafeScreenBounds computes safe dimensions center and clamps within insets`() {
        val bounds = SafeScreenBounds(
            screenWidth = 1080,
            screenHeight = 2400,
            density = 3f,
            safeLeft = 40,
            safeTop = 96,
            safeRight = 1040,
            safeBottom = 2268
        )

        assertEquals(1000, bounds.safeWidth)
        assertEquals(2172, bounds.safeHeight)
        assertEquals(540f, bounds.centerX, 0.001f)

        assertEquals(40, bounds.clampWindowX(-100, 120))
        assertEquals(920, bounds.clampWindowX(2000, 120))
        assertEquals(96, bounds.clampWindowY(0, 120))
        assertEquals(2148, bounds.clampWindowY(3000, 120))

        assertEquals(100f, bounds.clampCenterX(0f, 120f), 0.001f)
        assertEquals(980f, bounds.clampCenterX(1500f, 120f), 0.001f)
        assertEquals(96f, bounds.clampTopY(10f, 120f), 0.001f)
        assertEquals(2148f, bounds.clampTopY(2500f, 120f), 0.001f)
    }

    @Test
    fun `SafeScreenBounds handles oversized window without crashing`() {
        val bounds = SafeScreenBounds(
            screenWidth = 200,
            screenHeight = 200,
            density = 2f,
            safeLeft = 20,
            safeTop = 30,
            safeRight = 100,
            safeBottom = 110
        )

        assertEquals(20, bounds.clampWindowX(50, 300))
        assertEquals(30, bounds.clampWindowY(50, 300))
        assertEquals(170f, bounds.clampCenterX(50f, 300f), 0.001f)
        assertEquals(30f, bounds.clampTopY(80f, 300f), 0.001f)
    }

    @Test
    fun `OverlayBoundsResolver resolve API 30 reads maximumWindowMetrics and cutout system insets`() {
        val mockWm = mockk<WindowManager>()
        val mockResources = mockk<Resources>()
        every { mockResources.displayMetrics } returns DisplayMetrics().apply {
            widthPixels = 1080
            heightPixels = 2400
            density = 3f
        }

        val mockMaxMetrics = mockk<WindowMetrics>()
        every { mockMaxMetrics.bounds } returns Rect(0, 0, 1080, 2400)

        val mockInsets = mockk<WindowInsets>()
        val expectedMask = WindowInsets.Type.displayCutout() or
            WindowInsets.Type.statusBars() or
            WindowInsets.Type.navigationBars()
        every { mockInsets.getInsetsIgnoringVisibility(expectedMask) } returns Insets.of(24, 96, 16, 132)

        val mockCurrentMetrics = mockk<WindowMetrics>()
        every { mockCurrentMetrics.windowInsets } returns mockInsets

        every { mockWm.maximumWindowMetrics } returns mockMaxMetrics
        every { mockWm.currentWindowMetrics } returns mockCurrentMetrics

        val bounds = OverlayBoundsResolver.resolve(mockWm, mockResources, sdkInt = Build.VERSION_CODES.R)

        assertEquals(1080, bounds.screenWidth)
        assertEquals(2400, bounds.screenHeight)
        assertEquals(3f, bounds.density, 0.001f)
        assertEquals(24, bounds.safeLeft)
        assertEquals(96, bounds.safeTop)
        assertEquals(1064, bounds.safeRight)
        assertEquals(2268, bounds.safeBottom)
    }

    @Test
    fun `OverlayBoundsResolver resolve API 30 falls back cleanly when insets throw`() {
        val mockWm = mockk<WindowManager>()
        val mockResources = mockk<Resources>()
        every { mockResources.displayMetrics } returns DisplayMetrics().apply { density = 2.5f }

        val mockMaxMetrics = mockk<WindowMetrics>()
        every { mockMaxMetrics.bounds } returns Rect(0, 0, 1080, 2200)
        every { mockWm.maximumWindowMetrics } returns mockMaxMetrics
        every { mockWm.currentWindowMetrics } throws RuntimeException("shadow unavailable")

        val bounds = OverlayBoundsResolver.resolve(mockWm, mockResources, sdkInt = Build.VERSION_CODES.R)

        assertEquals(1080, bounds.screenWidth)
        assertEquals(2200, bounds.screenHeight)
        assertEquals(0, bounds.safeLeft)
        assertEquals(0, bounds.safeTop)
        assertEquals(1080, bounds.safeRight)
        assertEquals(2200, bounds.safeBottom)
    }

    @Test
    @Suppress("DEPRECATION")
    fun `OverlayBoundsResolver resolve API 29 uses real metrics and status bar height fallback`() {
        val mockWm = mockk<WindowManager>()
        val mockDisplay = mockk<Display>(relaxed = true)
        every { mockDisplay.getRealMetrics(any()) } answers {
            val metrics = firstArg<DisplayMetrics>()
            metrics.widthPixels = 1080
            metrics.heightPixels = 2340
            metrics.density = 3f
        }
        every { mockWm.defaultDisplay } returns mockDisplay

        val mockResources = mockk<Resources>()
        every { mockResources.displayMetrics } returns DisplayMetrics().apply {
            widthPixels = 1080
            heightPixels = 2200
            density = 3f
        }
        every { mockResources.getIdentifier("status_bar_height", "dimen", "android") } returns 77
        every { mockResources.getDimensionPixelSize(77) } returns 84

        val bounds = OverlayBoundsResolver.resolve(mockWm, mockResources, sdkInt = Build.VERSION_CODES.Q)

        assertEquals(1080, bounds.screenWidth)
        assertEquals(2340, bounds.screenHeight)
        assertEquals(3f, bounds.density, 0.001f)
        assertEquals(0, bounds.safeLeft)
        assertEquals(84, bounds.safeTop)
        assertEquals(1080, bounds.safeRight)
        assertEquals(2340, bounds.safeBottom)
    }

    @Test
    fun `remapProportionalPosition preserves right edge and relative height on portrait to landscape rotation`() {
        val portrait = SafeScreenBounds(
            screenWidth = 1080,
            screenHeight = 2400,
            density = 3f,
            safeLeft = 0,
            safeTop = 100,
            safeRight = 1080,
            safeBottom = 2300
        )
        val landscape = SafeScreenBounds(
            screenWidth = 2400,
            screenHeight = 1080,
            density = 3f,
            safeLeft = 100, // landscape display cutout on left
            safeTop = 0,
            safeRight = 2300, // nav bar on right
            safeBottom = 1000
        )
        val windowSize = 120f
        val half = windowSize / 2f

        // Right edge, 30% down the portrait safe span
        val oldCenterX = portrait.safeRight - half // 1020f -> ratioX = 1.0
        val oldTopY = portrait.safeTop + 0.3f * (portrait.safeBottom - portrait.safeTop - windowSize)

        val (newCenterX, newTopY) = OverlayBoundsResolver.remapProportionalPosition(
            oldCenterX = oldCenterX,
            oldTopY = oldTopY,
            oldBounds = portrait,
            newBounds = landscape,
            windowSize = windowSize
        )

        val expectedX = landscape.safeRight - half // 2240f
        val expectedY = landscape.safeTop + 0.3f * (landscape.safeBottom - landscape.safeTop - windowSize)
        assertEquals(expectedX, newCenterX, 0.01f)
        assertEquals(expectedY, newTopY, 0.01f)
    }

    @Test
    fun `remapProportionalPosition remaps interior coordinates on foldable unfold to fold`() {
        val unfolded = SafeScreenBounds(
            screenWidth = 2200,
            screenHeight = 1800,
            density = 3f,
            safeLeft = 0,
            safeTop = 80,
            safeRight = 2200,
            safeBottom = 1720
        )
        val folded = SafeScreenBounds(
            screenWidth = 1080,
            screenHeight = 2200,
            density = 3f,
            safeLeft = 0,
            safeTop = 100,
            safeRight = 1080,
            safeBottom = 2100
        )
        val windowSize = 120f
        val half = windowSize / 2f

        val oldSpanX = (unfolded.safeRight - half) - (unfolded.safeLeft + half)
        val oldSpanY = (unfolded.safeBottom - windowSize) - unfolded.safeTop
        val oldCenterX = (unfolded.safeLeft + half) + 0.75f * oldSpanX
        val oldTopY = unfolded.safeTop + 0.5f * oldSpanY

        val (newCenterX, newTopY) = OverlayBoundsResolver.remapProportionalPosition(
            oldCenterX = oldCenterX,
            oldTopY = oldTopY,
            oldBounds = unfolded,
            newBounds = folded,
            windowSize = windowSize
        )

        val expectedX = (folded.safeLeft + half) + 0.75f * ((folded.safeRight - half) - (folded.safeLeft + half))
        val expectedY = folded.safeTop + 0.5f * ((folded.safeBottom - windowSize) - folded.safeTop)
        assertEquals(expectedX, newCenterX, 0.01f)
        assertEquals(expectedY, newTopY, 0.01f)
    }

    @Test
    fun `remapProportionalPosition clamps out-of-bounds and handles degenerate spans`() {
        val tinyOld = SafeScreenBounds(
            screenWidth = 100,
            screenHeight = 100,
            density = 2f,
            safeLeft = 0,
            safeTop = 0,
            safeRight = 100,
            safeBottom = 100
        )
        val normalNew = SafeScreenBounds(
            screenWidth = 1080,
            screenHeight = 2400,
            density = 3f,
            safeLeft = 60,
            safeTop = 90,
            safeRight = 1020,
            safeBottom = 2280
        )
        val windowSize = 140f

        val (mappedX, mappedY) = OverlayBoundsResolver.remapProportionalPosition(
            oldCenterX = 50f,
            oldTopY = -20f,
            oldBounds = tinyOld,
            newBounds = normalNew,
            windowSize = windowSize
        )

        assertFalse(mappedX.isNaN())
        assertFalse(mappedY.isNaN())
        assertTrue(mappedX in (normalNew.safeLeft + windowSize / 2f)..(normalNew.safeRight - windowSize / 2f))
        assertTrue(mappedY in normalNew.safeTop.toFloat()..(normalNew.safeBottom - windowSize))
    }

    // ═════════════════════════════════════════════════════════════════
    // OverlayDragStrategy
    // ═════════════════════════════════════════════════════════════════

    @Test
    fun `EdgeSnapDragStrategy clamps during drag and snaps to nearest safe edge on release`() {
        val strategy = EdgeSnapDragStrategy()
        val bounds = SafeScreenBounds(
            screenWidth = 1080,
            screenHeight = 2400,
            density = 3f,
            safeLeft = 40,
            safeTop = 100,
            safeRight = 1040,
            safeBottom = 2300
        )
        val windowSize = 120f

        // Drag past top-left safe boundary -> clamped to safeLeft + half, safeTop
        val draggedLeft = strategy.onDrag(
            currentCenterX = 200f,
            currentTopY = 200f,
            deltaX = -500f,
            deltaY = -500f,
            windowSize = windowSize,
            bounds = bounds
        )
        assertEquals(100f, draggedLeft.centerX, 0.001f)
        assertEquals(100f, draggedLeft.topY, 0.001f)
        assertEquals(40, draggedLeft.windowX)
        assertEquals(100, draggedLeft.windowY)

        // Release on left side -> animated snap to safeLeft
        val snapLeft = strategy.onDragEnd(
            currentCenterX = 300f,
            currentTopY = 600f,
            windowSize = windowSize,
            bounds = bounds
        )
        assertTrue(snapLeft.isLeftSide)
        assertTrue(snapLeft.animated)
        assertEquals(40f, snapLeft.windowX, 0.001f)
        assertEquals(100f, snapLeft.centerX, 0.001f)
        assertEquals(600f, snapLeft.topY, 0.001f)

        // Release on right side -> animated snap to safeRight - windowSize
        val snapRight = strategy.onDragEnd(
            currentCenterX = 800f,
            currentTopY = 600f,
            windowSize = windowSize,
            bounds = bounds
        )
        assertFalse(snapRight.isLeftSide)
        assertTrue(snapRight.animated)
        assertEquals(920f, snapRight.windowX, 0.001f)
        assertEquals(980f, snapRight.centerX, 0.001f)
        assertEquals(600f, snapRight.topY, 0.001f)
    }

    @Test
    fun `FreeDragStrategy clamps inside safe bounds and stays put without animation on release`() {
        val strategy = FreeDragStrategy()
        val bounds = SafeScreenBounds(
            screenWidth = 1080,
            screenHeight = 2400,
            density = 3f,
            safeLeft = 40,
            safeTop = 100,
            safeRight = 1040,
            safeBottom = 2300
        )
        val windowSize = 120f

        val dragged = strategy.onDrag(
            currentCenterX = 400f,
            currentTopY = 500f,
            deltaX = 80f,
            deltaY = -50f,
            windowSize = windowSize,
            bounds = bounds
        )
        assertEquals(480f, dragged.centerX, 0.001f)
        assertEquals(450f, dragged.topY, 0.001f)
        assertEquals(420, dragged.windowX)
        assertEquals(450, dragged.windowY)

        val target = strategy.onDragEnd(
            currentCenterX = dragged.centerX,
            currentTopY = dragged.topY,
            windowSize = windowSize,
            bounds = bounds
        )
        assertFalse(target.animated)
        assertTrue(target.isLeftSide)
        assertEquals(480f, target.centerX, 0.001f)
        assertEquals(420f, target.windowX, 0.001f)
        assertEquals(450f, target.topY, 0.001f)
    }

    @Test
    fun `LockedDragStrategy ignores drag deltas and stays anchored`() {
        val strategy = LockedDragStrategy()
        val bounds = SafeScreenBounds(
            screenWidth = 1080,
            screenHeight = 2400,
            density = 3f,
            safeLeft = 0,
            safeTop = 80,
            safeRight = 1080,
            safeBottom = 2320
        )
        val windowSize = 120f

        val pos = strategy.onDrag(
            currentCenterX = 900f,
            currentTopY = 700f,
            deltaX = -350f,
            deltaY = 250f,
            windowSize = windowSize,
            bounds = bounds
        )
        assertEquals(900f, pos.centerX, 0.001f)
        assertEquals(700f, pos.topY, 0.001f)
        assertEquals(840, pos.windowX)
        assertEquals(700, pos.windowY)

        val target = strategy.onDragEnd(
            currentCenterX = 900f,
            currentTopY = 700f,
            windowSize = windowSize,
            bounds = bounds
        )
        assertFalse(target.animated)
        assertFalse(target.isLeftSide)
        assertEquals(900f, target.centerX, 0.001f)
        assertEquals(840f, target.windowX, 0.001f)
        assertEquals(700f, target.topY, 0.001f)
    }

    // ═════════════════════════════════════════════════════════════════
    // FloatingWindowManager — WindowId.E, Unified Slots & Focus Toggle
    // ═════════════════════════════════════════════════════════════════

    @Test
    fun `createLayoutParams Window E configures bottom touch-through dismiss overlay`() {
        val (_, wm) = createWindowManagerPair()

        val normalParams = wm.createLayoutParams(FloatingWindowManager.WindowId.E, 48, isStealth = false)
        assertEquals(WindowManager.LayoutParams.MATCH_PARENT, normalParams.width)
        assertEquals(WindowManager.LayoutParams.WRAP_CONTENT, normalParams.height)
        assertEquals(Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL, normalParams.gravity)
        assertTrue((normalParams.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE) != 0)
        assertTrue((normalParams.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) != 0)
        assertTrue((normalParams.flags and WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN) != 0)
        assertEquals(0, normalParams.flags and WindowManager.LayoutParams.FLAG_SECURE)

        val stealthParams = wm.createLayoutParams(FloatingWindowManager.WindowId.E, 48, isStealth = true)
        assertTrue((stealthParams.flags and WindowManager.LayoutParams.FLAG_SECURE) != 0)
        assertEquals(Constants.STEALTH_ALPHA, stealthParams.alpha, 0.001f)
    }

    @Test
    fun `attachE detachE and unified slot accessors stay synchronized`() {
        val (mockWm, wm) = createWindowManagerPair()
        val viewE = mockk<View>(relaxed = true)
        val paramsE = wm.createLayoutParams(FloatingWindowManager.WindowId.E, 48, isStealth = false)

        wm.attachE(viewE, paramsE)

        assertSame(viewE, wm.eView)
        assertSame(paramsE, wm.eParams)
        assertSame(viewE, wm.getView(FloatingWindowManager.WindowId.E))
        assertSame(paramsE, wm.getParams(FloatingWindowManager.WindowId.E))
        verify { mockWm.addView(viewE, paramsE) }

        wm.setAllFlagSecure(true)
        assertTrue((paramsE.flags and WindowManager.LayoutParams.FLAG_SECURE) != 0)

        wm.setAllAlpha(0.42f)
        assertEquals(0.42f, paramsE.alpha, 0.001f)

        wm.detachE()

        verify { mockWm.removeView(viewE) }
        assertNull(wm.eView)
        assertNull(wm.eParams)
        assertNull(wm.getView(FloatingWindowManager.WindowId.E))
        assertNull(wm.getParams(FloatingWindowManager.WindowId.E))
    }

    @Test
    @Suppress("DEPRECATION")
    fun `setWindowFocusable toggles FLAG_NOT_FOCUSABLE FLAG_NOT_TOUCH_MODAL and softInputMode`() {
        val (mockWm, wm) = createWindowManagerPair()
        val viewD = mockk<View>(relaxed = true)
        val paramsD = wm.createLayoutParams(FloatingWindowManager.WindowId.D, 48, isStealth = false)

        // Detached window returns false
        assertFalse(wm.isWindowFocusable(FloatingWindowManager.WindowId.D))
        assertFalse(wm.setWindowFocusable(FloatingWindowManager.WindowId.D, true))

        wm.attachD(viewD, paramsD)
        assertFalse(wm.isWindowFocusable(FloatingWindowManager.WindowId.D))

        // Enable focus for IME input
        assertTrue(wm.setWindowFocusable(FloatingWindowManager.WindowId.D, true))
        assertTrue(wm.isWindowFocusable(FloatingWindowManager.WindowId.D))
        assertEquals(0, paramsD.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
        assertTrue((paramsD.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL) != 0)
        assertEquals(
            WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or
                WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE,
            paramsD.softInputMode
        )
        verify(atLeast = 1) { mockWm.updateViewLayout(viewD, paramsD) }

        // Restore non-focusable state
        assertTrue(wm.setWindowFocusable(FloatingWindowManager.WindowId.D, false))
        assertFalse(wm.isWindowFocusable(FloatingWindowManager.WindowId.D))
        assertTrue((paramsD.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE) != 0)
        assertTrue((paramsD.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL) != 0)
        assertEquals(WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN, paramsD.softInputMode)
    }

    @Test
    fun `setWindowFocusable returns false safely when updateViewLayout fails`() {
        val (mockWm, wm) = createWindowManagerPair()
        val viewD = mockk<View>(relaxed = true)
        val paramsD = wm.createLayoutParams(FloatingWindowManager.WindowId.D, 48, isStealth = false)
        wm.attachD(viewD, paramsD)

        every { mockWm.updateViewLayout(viewD, paramsD) } throws IllegalArgumentException("detached")

        assertFalse(wm.setWindowFocusable(FloatingWindowManager.WindowId.D, true))
    }

    // ═════════════════════════════════════════════════════════════════
    // ComposeOverlayHost
    // ═════════════════════════════════════════════════════════════════

    private class TrackedViewModel : ViewModel() {
        var cleared = false
            private set

        override fun onCleared() {
            cleared = true
        }
    }

    @Test
    fun `ComposeOverlayHost transitions through full lifecycle and clears ViewModelStore`() {
        val host = ComposeOverlayHost()

        assertEquals(Lifecycle.State.INITIALIZED, host.lifecycle.currentState)

        host.onCreate()
        assertEquals(Lifecycle.State.CREATED, host.lifecycle.currentState)
        assertTrue(host.savedStateRegistry.isRestored)

        val trackedVm = ViewModelProvider(
            host,
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T = TrackedViewModel() as T
            }
        )[TrackedViewModel::class.java]
        assertFalse(trackedVm.cleared)

        host.onStart()
        assertEquals(Lifecycle.State.STARTED, host.lifecycle.currentState)

        host.onResume()
        assertEquals(Lifecycle.State.RESUMED, host.lifecycle.currentState)

        host.onDestroy()
        assertEquals(Lifecycle.State.DESTROYED, host.lifecycle.currentState)
        assertTrue(trackedVm.cleared)

        // Calling onDestroy again is safe and idempotent
        host.onDestroy()
        assertEquals(Lifecycle.State.DESTROYED, host.lifecycle.currentState)
    }

    @Test
    fun `ComposeOverlayHost onDestroy from INITIALIZED transitions cleanly`() {
        val host = ComposeOverlayHost()
        assertEquals(Lifecycle.State.INITIALIZED, host.lifecycle.currentState)

        host.onDestroy()
        assertEquals(Lifecycle.State.DESTROYED, host.lifecycle.currentState)
    }

    @Test
    fun `ComposeOverlayHost createComposeView wires tree owners stealth accessibility and disposes safely`() {
        val host = ComposeOverlayHost()
        host.onCreate()
        host.onStart()
        host.onResume()

        val appContext = RuntimeEnvironment.getApplication()
        val stealthView = host.createComposeView(appContext, isStealth = true) {}
        val normalView = host.createComposeView(appContext, isStealth = false) {}

        assertNotNull(stealthView)
        assertSame(host, stealthView.findViewTreeLifecycleOwner())
        assertSame(host, stealthView.findViewTreeViewModelStoreOwner())
        assertSame(host, stealthView.findViewTreeSavedStateRegistryOwner())
        assertFalse(stealthView.clipChildren)
        assertEquals(Color.TRANSPARENT, (stealthView.background as? ColorDrawable)?.color)
        assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO, stealthView.importantForAccessibility)

        assertSame(host, normalView.findViewTreeLifecycleOwner())
        assertFalse(normalView.importantForAccessibility == View.IMPORTANT_FOR_ACCESSIBILITY_NO)

        host.disposeView(stealthView)
        host.disposeView(normalView)
        host.disposeView(null)
        host.onDestroy()
    }
}
