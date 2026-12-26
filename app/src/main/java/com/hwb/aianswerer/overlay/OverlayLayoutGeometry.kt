package com.hwb.aianswerer.overlay

import kotlin.math.roundToInt

/**
 * Axis-aligned screen-space pixel rectangle of a visible overlay chrome
 * (excluding any transparent window padding used for drop-shadow clearance).
 */
data class VisualRect(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int
) {
    val width: Int get() = (right - left).coerceAtLeast(0)
    val height: Int get() = (bottom - top).coerceAtLeast(0)
    val centerX: Int get() = (left + right) / 2
    val centerY: Int get() = (top + bottom) / 2
}

/**
 * Computed Window B placement (window top-left coordinates + visible capsule rect).
 */
data class WindowBLayout(
    val windowX: Int,
    val windowY: Int,
    val visualRect: VisualRect
)

/**
 * Computed Window C / D placement with guaranteed non-overlapping vertical budget.
 */
data class CardWindowLayout(
    val windowX: Int,
    val windowY: Int,
    val widthPx: Int,
    val maxHeightPx: Int,
    val placedBelow: Boolean
)

/**
 * Pure, density-independent coordinate geometry for Window A (pill),
 * Window B (quick toggles), and Window C/D (status/answer cards).
 *
 * All inputs and outputs are in physical screen pixels matching [android.view.WindowManager.LayoutParams].
 */
object OverlayLayoutGeometry {

    /**
     * Computes the visible screen-space rect of the pill inside Window A.
     *
     * When docked (`!isDragging`), the pill aligns flush against the screen-facing
     * edge of Window A (`CenterStart` on the left, `CenterEnd` on the right) so it
     * hugs the bezel with zero wasted outer margin. While dragging, it centers inside
     * Window A so drop shadows stay unclipped on all sides.
     */
    fun computePillVisualRect(
        windowAX: Int,
        windowAY: Int,
        windowAWidth: Int,
        windowAHeight: Int,
        pillWidthPx: Int,
        pillHeightPx: Int,
        isLeftSide: Boolean,
        isDragging: Boolean
    ): VisualRect {
        val w = pillWidthPx.coerceIn(1, windowAWidth.coerceAtLeast(1))
        val h = pillHeightPx.coerceIn(1, windowAHeight.coerceAtLeast(1))
        val left = when {
            isDragging -> windowAX + (windowAWidth - w) / 2
            isLeftSide -> windowAX
            else -> windowAX + windowAWidth - w
        }
        val top = windowAY + (windowAHeight - h) / 2
        return VisualRect(left = left, top = top, right = left + w, bottom = top + h)
    }

    /**
     * Computes Window B's top-left position so that its **visible** capsule sits
     * exactly [visualGapPx] away from the **visible** pill edge, compensating for
     * Window B's internal [shadowPadPx] shadow-clearance padding (eliminating the
     * double-gap void between Window B and Window A).
     */
    fun computeWindowBLayout(
        pillVisual: VisualRect,
        windowBWidth: Int,
        windowBHeight: Int,
        shadowPadPx: Int,
        visualGapPx: Int,
        isLeftSide: Boolean,
        bounds: SafeScreenBounds
    ): WindowBLayout {
        val w = windowBWidth.coerceAtLeast(1)
        val h = windowBHeight.coerceAtLeast(1)
        val pad = shadowPadPx.coerceAtLeast(0)
        val gap = visualGapPx.coerceAtLeast(0)

        val rawX = if (isLeftSide) {
            // Capsule left = windowX + pad == pillVisual.right + gap
            pillVisual.right + gap - pad
        } else {
            // Capsule right = windowX + w - pad == pillVisual.left - gap
            pillVisual.left - gap - w + pad
        }
        val rawY = pillVisual.centerY - h / 2

        val clampedX = bounds.clampWindowX(rawX, w)
        val clampedY = bounds.clampWindowY(rawY, h)
        val visual = VisualRect(
            left = clampedX + pad,
            top = clampedY + pad,
            right = clampedX + w - pad,
            bottom = clampedY + h - pad
        )
        return WindowBLayout(
            windowX = clampedX,
            windowY = clampedY,
            visualRect = visual
        )
    }

    /**
     * Computes Window C / D position and maximum allowed height so the card NEVER
     * overlaps Window A or an open Window B—even when follow-up turns make the card tall.
     *
     * Instead of letting `clampWindowY` push a tall card upward on top of the pill/quick bar,
     * the card's [CardWindowLayout.maxHeightPx] is capped to the available space below (or above)
     * the combined top anchor row so excess content scrolls cleanly inside the card.
     */
    fun computeCardLayout(
        pillVisual: VisualRect,
        quickPanelVisual: VisualRect?,
        desiredCardWidthPx: Int,
        measuredCardHeightPx: Int?,
        maxCapHeightPx: Int,
        horizontalMarginPx: Int,
        verticalGapPx: Int,
        bounds: SafeScreenBounds
    ): CardWindowLayout {
        val gap = verticalGapPx.coerceAtLeast(0)
        val hMargin = horizontalMarginPx.coerceAtLeast(0)
        val effectiveW = desiredCardWidthPx
            .coerceAtMost((bounds.safeWidth - hMargin * 2).coerceAtLeast(1))
            .coerceAtLeast(1)

        val anchorTop = if (quickPanelVisual != null) {
            minOf(pillVisual.top, quickPanelVisual.top)
        } else {
            pillVisual.top
        }
        val anchorBottom = if (quickPanelVisual != null) {
            maxOf(pillVisual.bottom, quickPanelVisual.bottom)
        } else {
            pillVisual.bottom
        }

        val belowTopY = anchorBottom + gap
        val spaceBelow = (bounds.safeBottom - belowTopY).coerceAtLeast(0)
        val spaceAbove = (anchorTop - gap - bounds.safeTop).coerceAtLeast(0)

        val capH = maxCapHeightPx.coerceAtLeast(1)
        val targetH = (measuredCardHeightPx ?: capH).coerceIn(1, capH)

        // Prefer placing below when the card fits below, or when below offers at least as much room as above.
        val placeBelow = spaceBelow >= targetH || spaceBelow >= spaceAbove

        val availableSpace = (if (placeBelow) spaceBelow else spaceAbove).coerceAtLeast(1)
        val maxHeightPx = minOf(capH, availableSpace).coerceAtLeast(1)
        val effectiveH = targetH.coerceAtMost(maxHeightPx)

        // Horizontally center inside the safe screen area so margins are balanced on both sides.
        val centeredX = bounds.safeLeft + (bounds.safeWidth - effectiveW) / 2
        val clampedX = bounds.clampWindowX(centeredX, effectiveW)

        val rawY = if (placeBelow) {
            belowTopY.coerceAtMost((bounds.safeBottom - effectiveH).coerceAtLeast(bounds.safeTop))
        } else {
            (anchorTop - gap - effectiveH).coerceAtLeast(bounds.safeTop)
        }

        return CardWindowLayout(
            windowX = clampedX,
            windowY = rawY,
            widthPx = effectiveW,
            maxHeightPx = maxHeightPx,
            placedBelow = placeBelow
        )
    }

    /** Convenience pixel conversion helper. */
    fun dpToPx(dp: Float, density: Float): Int = (dp * density).roundToInt()
}
