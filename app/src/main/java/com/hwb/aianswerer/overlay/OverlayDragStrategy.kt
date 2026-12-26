package com.hwb.aianswerer.overlay

import kotlin.math.roundToInt

/**
 * Position produced during an active drag step.
 *
 * @property centerX Horizontal center of the overlay window in screen px.
 * @property topY Vertical top edge of the overlay window in screen px.
 * @property windowX Integer top-left X coordinate ready for [android.view.WindowManager.LayoutParams.x].
 * @property windowY Integer top-left Y coordinate ready for [android.view.WindowManager.LayoutParams.y].
 */
data class DragPosition(
    val centerX: Float,
    val topY: Float,
    val windowX: Int,
    val windowY: Int
)

/**
 * Target resting position computed when a drag gesture finishes.
 */
data class DragSnapTarget(
    val centerX: Float,
    val windowX: Float,
    val topY: Float,
    val isLeftSide: Boolean,
    val animated: Boolean
)

/**
 * Pluggable drag and release behavior for floating overlays (inspired by FloatingX / EasyWindow).
 */
interface OverlayDragStrategy {
    fun onDrag(
        currentCenterX: Float,
        currentTopY: Float,
        deltaX: Float,
        deltaY: Float,
        windowSize: Float,
        bounds: SafeScreenBounds
    ): DragPosition

    fun onDragEnd(
        currentCenterX: Float,
        currentTopY: Float,
        windowSize: Float,
        bounds: SafeScreenBounds
    ): DragSnapTarget
}

/**
 * Clamps the overlay within [SafeScreenBounds] during drag and animates it
 * to the nearest horizontal safe edge on release.
 */
class EdgeSnapDragStrategy : OverlayDragStrategy {

    override fun onDrag(
        currentCenterX: Float,
        currentTopY: Float,
        deltaX: Float,
        deltaY: Float,
        windowSize: Float,
        bounds: SafeScreenBounds
    ): DragPosition {
        val size = windowSize.coerceAtLeast(0f)
        val half = size / 2f
        val nextCenterX = bounds.clampCenterX(currentCenterX + deltaX, size)
        val nextTopY = bounds.clampTopY(currentTopY + deltaY, size)
        val winX = bounds.clampWindowX((nextCenterX - half).roundToInt(), size.roundToInt())
        val winY = bounds.clampWindowY(nextTopY.roundToInt(), size.roundToInt())
        return DragPosition(
            centerX = nextCenterX,
            topY = nextTopY,
            windowX = winX,
            windowY = winY
        )
    }

    override fun onDragEnd(
        currentCenterX: Float,
        currentTopY: Float,
        windowSize: Float,
        bounds: SafeScreenBounds
    ): DragSnapTarget {
        val size = windowSize.coerceAtLeast(0f)
        val half = size / 2f
        val isLeftSide = currentCenterX < bounds.centerX
        val targetWindowX = if (isLeftSide) {
            bounds.safeLeft.toFloat()
        } else {
            maxOf(bounds.safeLeft.toFloat(), bounds.safeRight - size)
        }
        val targetCenterX = bounds.clampCenterX(targetWindowX + half, size)
        val targetTopY = bounds.clampTopY(currentTopY, size)
        return DragSnapTarget(
            centerX = targetCenterX,
            windowX = targetWindowX,
            topY = targetTopY,
            isLeftSide = isLeftSide,
            animated = true
        )
    }
}

/**
 * Clamps the overlay within [SafeScreenBounds] during drag and keeps it
 * wherever the user releases it without edge snapping.
 */
class FreeDragStrategy : OverlayDragStrategy {

    override fun onDrag(
        currentCenterX: Float,
        currentTopY: Float,
        deltaX: Float,
        deltaY: Float,
        windowSize: Float,
        bounds: SafeScreenBounds
    ): DragPosition {
        val size = windowSize.coerceAtLeast(0f)
        val half = size / 2f
        val nextCenterX = bounds.clampCenterX(currentCenterX + deltaX, size)
        val nextTopY = bounds.clampTopY(currentTopY + deltaY, size)
        val winX = bounds.clampWindowX((nextCenterX - half).roundToInt(), size.roundToInt())
        val winY = bounds.clampWindowY(nextTopY.roundToInt(), size.roundToInt())
        return DragPosition(
            centerX = nextCenterX,
            topY = nextTopY,
            windowX = winX,
            windowY = winY
        )
    }

    override fun onDragEnd(
        currentCenterX: Float,
        currentTopY: Float,
        windowSize: Float,
        bounds: SafeScreenBounds
    ): DragSnapTarget {
        val size = windowSize.coerceAtLeast(0f)
        val half = size / 2f
        val clampedCenterX = bounds.clampCenterX(currentCenterX, size)
        val clampedTopY = bounds.clampTopY(currentTopY, size)
        val targetWindowX = (clampedCenterX - half).coerceIn(
            bounds.safeLeft.toFloat(),
            maxOf(bounds.safeLeft.toFloat(), bounds.safeRight - size)
        )
        return DragSnapTarget(
            centerX = clampedCenterX,
            windowX = targetWindowX,
            topY = clampedTopY,
            isLeftSide = clampedCenterX < bounds.centerX,
            animated = false
        )
    }
}

/**
 * Ignores drag deltas and keeps the overlay anchored at its current position.
 */
class LockedDragStrategy : OverlayDragStrategy {

    override fun onDrag(
        currentCenterX: Float,
        currentTopY: Float,
        deltaX: Float,
        deltaY: Float,
        windowSize: Float,
        bounds: SafeScreenBounds
    ): DragPosition {
        val size = windowSize.coerceAtLeast(0f)
        val half = size / 2f
        val anchoredCenterX = bounds.clampCenterX(currentCenterX, size)
        val anchoredTopY = bounds.clampTopY(currentTopY, size)
        val winX = bounds.clampWindowX((anchoredCenterX - half).roundToInt(), size.roundToInt())
        val winY = bounds.clampWindowY(anchoredTopY.roundToInt(), size.roundToInt())
        return DragPosition(
            centerX = anchoredCenterX,
            topY = anchoredTopY,
            windowX = winX,
            windowY = winY
        )
    }

    override fun onDragEnd(
        currentCenterX: Float,
        currentTopY: Float,
        windowSize: Float,
        bounds: SafeScreenBounds
    ): DragSnapTarget {
        val size = windowSize.coerceAtLeast(0f)
        val half = size / 2f
        val anchoredCenterX = bounds.clampCenterX(currentCenterX, size)
        val anchoredTopY = bounds.clampTopY(currentTopY, size)
        val targetWindowX = (anchoredCenterX - half).coerceIn(
            bounds.safeLeft.toFloat(),
            maxOf(bounds.safeLeft.toFloat(), bounds.safeRight - size)
        )
        return DragSnapTarget(
            centerX = anchoredCenterX,
            windowX = targetWindowX,
            topY = anchoredTopY,
            isLeftSide = anchoredCenterX < bounds.centerX,
            animated = false
        )
    }
}
