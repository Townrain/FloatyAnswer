package com.hwb.aianswerer.overlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure JUnit4 regression tests for real-device overlay UX fixes:
 * 1. Main pill flush edge docking (left/right bezel hug, centered during drag).
 * 2. Window B snug adjacency to visible pill edge (zero double-gap shadow padding).
 * 3. Window C/D strict non-overlap with Window A + open Window B, even for tall follow-up cards.
 * 4. Unified screen-coordinate PillGestureStateMachine (Tap vs Drag vs Long-Press arbitration).
 */
class OverlayInteractionAndLayoutTest {

    // 1080x2400 @ 3x density (360dp x 800dp), status bar 96px (32dp), nav bar 144px (48dp)
    private val phoneBounds = SafeScreenBounds(
        screenWidth = 1080,
        screenHeight = 2400,
        density = 3f,
        safeLeft = 0,
        safeTop = 96,
        safeRight = 1080,
        safeBottom = 2256
    )

    // ── 1. Edge-docked pill visual rect ────────────────────────────────────────

    @Test
    fun `pill docked on right edge hugs right screen border with zero outer gap`() {
        // Window A = 56dp = 168px; visible pill = 44dp x 40dp = 132px x 120px
        val aSize = 168
        val aX = phoneBounds.safeRight - aSize // 912
        val aY = 600

        val rect = OverlayLayoutGeometry.computePillVisualRect(
            windowAX = aX,
            windowAY = aY,
            windowAWidth = aSize,
            windowAHeight = aSize,
            pillWidthPx = 132,
            pillHeightPx = 120,
            isLeftSide = false,
            isDragging = false
        )

        assertEquals("Right edge of visible pill must touch safeRight", phoneBounds.safeRight, rect.right)
        assertEquals(phoneBounds.safeRight - 132, rect.left)
        assertEquals(aY + (aSize - 120) / 2, rect.top)
        assertEquals(rect.top + 120, rect.bottom)
    }

    @Test
    fun `pill docked on left edge hugs left screen border with zero outer gap`() {
        val aSize = 168
        val rect = OverlayLayoutGeometry.computePillVisualRect(
            windowAX = phoneBounds.safeLeft,
            windowAY = 600,
            windowAWidth = aSize,
            windowAHeight = aSize,
            pillWidthPx = 132,
            pillHeightPx = 120,
            isLeftSide = true,
            isDragging = false
        )

        assertEquals("Left edge of visible pill must touch safeLeft", phoneBounds.safeLeft, rect.left)
        assertEquals(132, rect.right)
    }

    @Test
    fun `pill centers inside Window A while dragging`() {
        val aSize = 168
        val rect = OverlayLayoutGeometry.computePillVisualRect(
            windowAX = 400,
            windowAY = 600,
            windowAWidth = aSize,
            windowAHeight = aSize,
            pillWidthPx = 132,
            pillHeightPx = 120,
            isLeftSide = false,
            isDragging = true
        )

        assertEquals(400 + (168 - 132) / 2, rect.left)
        assertEquals(rect.left + 132, rect.right)
    }

    // ── 2. Window B snug adjacency (eliminates double-gap) ─────────────────────

    @Test
    fun `Window B visible capsule sits exactly visualGapPx left of right-docked pill`() {
        val pill = VisualRect(left = 948, top = 624, right = 1080, bottom = 744)
        val shadowPadPx = 24 // 8dp
        val visualGapPx = 24 // 8dp
        val windowBW = 744 // 248dp (232dp capsule + 16dp shadow)
        val windowBH = 192 // 64dp (48dp capsule + 16dp shadow)

        val bLayout = OverlayLayoutGeometry.computeWindowBLayout(
            pillVisual = pill,
            windowBWidth = windowBW,
            windowBHeight = windowBH,
            shadowPadPx = shadowPadPx,
            visualGapPx = visualGapPx,
            isLeftSide = false,
            bounds = phoneBounds
        )

        assertEquals(
            "Visible gap between capsule right and pill left must equal visualGapPx (no double padding)",
            visualGapPx,
            pill.left - bLayout.visualRect.right
        )
        assertEquals("Capsule vertical center must align with pill center", pill.centerY, bLayout.visualRect.centerY)
    }

    @Test
    fun `Window B visible capsule sits exactly visualGapPx right of left-docked pill`() {
        val pill = VisualRect(left = 0, top = 624, right = 132, bottom = 744)
        val shadowPadPx = 24
        val visualGapPx = 24

        val bLayout = OverlayLayoutGeometry.computeWindowBLayout(
            pillVisual = pill,
            windowBWidth = 744,
            windowBHeight = 192,
            shadowPadPx = shadowPadPx,
            visualGapPx = visualGapPx,
            isLeftSide = true,
            bounds = phoneBounds
        )

        assertEquals(visualGapPx, bLayout.visualRect.left - pill.right)
        assertEquals(pill.centerY, bLayout.visualRect.centerY)
    }

    // ── 3. Window C/D strict non-overlap with Window A & open Window B ─────────

    @Test
    fun `tall follow-up Window D never overlaps open Window B even when reaching safeBottom`() {
        // Reproduce exact user screenshot scenario:
        // Pill at y~624..744 (40dp tall), Window B capsule is taller (48dp = 144px: y=612..756),
        // Follow-up answer makes Window D want 1680px (560dp), which exceeds spaceBelow (2256 - 780 = 1476).
        val pill = VisualRect(left = 948, top = 624, right = 1080, bottom = 744)
        val quickCapsule = VisualRect(left = 228, top = 612, right = 924, bottom = 756)
        val gapPx = 24 // 8dp

        val card = OverlayLayoutGeometry.computeCardLayout(
            pillVisual = pill,
            quickPanelVisual = quickCapsule,
            desiredCardWidthPx = 1080, // 360dp on 360dp screen
            measuredCardHeightPx = 1680,
            maxCapHeightPx = 1680,
            horizontalMarginPx = 24, // 8dp each side
            verticalGapPx = gapPx,
            bounds = phoneBounds
        )

        assertTrue("Card should stay below top bar", card.placedBelow)
        assertTrue(
            "Card top (${card.windowY}) must clear Window B bottom (${quickCapsule.bottom}) by at least $gapPx px",
            card.windowY >= quickCapsule.bottom + gapPx
        )
        assertTrue(
            "Card top (${card.windowY}) must clear Window A bottom (${pill.bottom}) by at least $gapPx px",
            card.windowY >= pill.bottom + gapPx
        )
        assertTrue(
            "Card bottom (${card.windowY + card.maxHeightPx}) must stay within safeBottom (${phoneBounds.safeBottom})",
            card.windowY + card.maxHeightPx <= phoneBounds.safeBottom
        )
        // Width respects 8dp horizontal margins on narrow 360dp phone & stays horizontally centered
        assertEquals(1080 - 48, card.widthPx)
        assertEquals(24, card.windowX)
    }

    @Test
    fun `Window D flips above Window A and Window B when pill is near screen bottom`() {
        val pill = VisualRect(left = 948, top = 1950, right = 1080, bottom = 2070)
        val quickCapsule = VisualRect(left = 228, top = 1938, right = 924, bottom = 2082)
        val gapPx = 24

        val card = OverlayLayoutGeometry.computeCardLayout(
            pillVisual = pill,
            quickPanelVisual = quickCapsule,
            desiredCardWidthPx = 1000,
            measuredCardHeightPx = 900,
            maxCapHeightPx = 1680,
            horizontalMarginPx = 24,
            verticalGapPx = gapPx,
            bounds = phoneBounds
        )

        assertFalse("Card should place above when bottom room is insufficient", card.placedBelow)
        val cardBottom = card.windowY + 900
        assertTrue(
            "Card bottom ($cardBottom) must clear Window B top (${quickCapsule.top}) by $gapPx px",
            cardBottom <= quickCapsule.top - gapPx
        )
        assertTrue(card.windowY >= phoneBounds.safeTop)
    }

    @Test
    fun `Window C clears Window A with positive gap when Window B is closed`() {
        val pill = VisualRect(left = 948, top = 500, right = 1080, bottom = 620)
        val gapPx = 24

        val card = OverlayLayoutGeometry.computeCardLayout(
            pillVisual = pill,
            quickPanelVisual = null,
            desiredCardWidthPx = 1000,
            measuredCardHeightPx = 216,
            maxCapHeightPx = 540,
            horizontalMarginPx = 24,
            verticalGapPx = gapPx,
            bounds = phoneBounds
        )

        assertTrue(card.placedBelow)
        assertEquals(pill.bottom + gapPx, card.windowY)
    }

    // ── 4. Unified screen-coordinate PillGestureStateMachine ───────────────────

    @Test
    fun `quick tap within drag slop triggers Clicked`() {
        val sm = PillGestureStateMachine(dragSlopPx = 18f)

        assertEquals(PillGestureStateMachine.Action.PressStarted, sm.onDown(1000f, 500f))
        assertEquals(PillGestureStateMachine.Action.None, sm.onMove(1005f, 504f))
        assertEquals(PillGestureStateMachine.Action.Clicked, sm.onUp())
        assertEquals(PillGestureStateMachine.State.IDLE, sm.state)
    }

    @Test
    fun `moving beyond drag slop enters DRAGGING and suppresses long press timeout`() {
        val sm = PillGestureStateMachine(dragSlopPx = 18f)

        sm.onDown(1000f, 500f)
        // Small jitter below slop stays PRESSED
        assertEquals(PillGestureStateMachine.Action.None, sm.onMove(992f, 500f))
        // Cross slop in screen coordinates -> DragStarted carries full accumulated delta
        val start = sm.onMove(980f, 505f)
        assertEquals(PillGestureStateMachine.Action.DragStarted(-20f, 5f), start)
        assertEquals(PillGestureStateMachine.State.DRAGGING, sm.state)

        // Late long-press timer MUST NOT hijack an active drag
        assertEquals(PillGestureStateMachine.Action.None, sm.onLongPressTimeout())
        assertEquals(PillGestureStateMachine.State.DRAGGING, sm.state)

        // Subsequent screen-space move produces exact incremental delta (immune to window move)
        assertEquals(PillGestureStateMachine.Action.DragMoved(-15f, 10f), sm.onMove(965f, 515f))
        assertEquals(PillGestureStateMachine.Action.DragEnded, sm.onUp())
        assertEquals(PillGestureStateMachine.State.IDLE, sm.state)
    }

    @Test
    fun `holding still until timeout fires LongPressed immediately and ignores subsequent move or up`() {
        val sm = PillGestureStateMachine(dragSlopPx = 18f)

        sm.onDown(1000f, 500f)
        assertEquals(PillGestureStateMachine.Action.None, sm.onMove(1003f, 502f))
        assertEquals(PillGestureStateMachine.Action.LongPressed, sm.onLongPressTimeout())
        assertEquals(PillGestureStateMachine.State.LONG_PRESSED, sm.state)

        // Moving after long-press fired does NOT start dragging
        assertEquals(PillGestureStateMachine.Action.None, sm.onMove(900f, 700f))
        // Lifting finger does NOT fire Clicked or DragEnded
        assertEquals(PillGestureStateMachine.Action.ResetOnly, sm.onUp())
        assertEquals(PillGestureStateMachine.State.IDLE, sm.state)
    }

    @Test
    fun `cancel during drag fires DragCancelled and resets state`() {
        val sm = PillGestureStateMachine(dragSlopPx = 18f)

        sm.onDown(500f, 500f)
        sm.onMove(530f, 500f)
        assertEquals(PillGestureStateMachine.State.DRAGGING, sm.state)

        assertEquals(PillGestureStateMachine.Action.DragCancelled, sm.onCancel())
        assertEquals(PillGestureStateMachine.State.IDLE, sm.state)
    }

    @Test
    fun `long press ring grace delay suppresses ring flicker on quick taps`() {
        assertEquals(220L, PillGestureStateMachine.computeLongPressRingDelayMs(1000L))
        assertEquals(100L, PillGestureStateMachine.computeLongPressRingDelayMs(300L))
    }
}
