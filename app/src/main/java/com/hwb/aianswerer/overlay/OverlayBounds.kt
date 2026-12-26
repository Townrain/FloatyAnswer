package com.hwb.aianswerer.overlay

import android.annotation.SuppressLint
import android.content.res.Resources
import android.os.Build
import android.util.DisplayMetrics
import android.view.WindowInsets
import android.view.WindowManager
import androidx.annotation.RequiresApi

/**
 * Screen dimensions and inset-aware safe bounding box for floating overlays.
 *
 * All pixel coordinates are in physical screen pixels matching [WindowManager.LayoutParams].
 */
data class SafeScreenBounds(
    val screenWidth: Int,
    val screenHeight: Int,
    val density: Float,
    val safeLeft: Int = 0,
    val safeTop: Int = 0,
    val safeRight: Int = screenWidth,
    val safeBottom: Int = screenHeight
) {
    val safeWidth: Int get() = (safeRight - safeLeft).coerceAtLeast(1)
    val safeHeight: Int get() = (safeBottom - safeTop).coerceAtLeast(1)
    val centerX: Float get() = safeLeft + safeWidth / 2f

    fun clampWindowX(windowX: Int, windowWidth: Int): Int {
        val effectiveWidth = windowWidth.coerceAtLeast(0)
        val maxX = maxOf(safeLeft, safeRight - effectiveWidth)
        return windowX.coerceIn(safeLeft, maxX)
    }

    fun clampWindowY(windowY: Int, windowHeight: Int): Int {
        val effectiveHeight = windowHeight.coerceAtLeast(0)
        val maxY = maxOf(safeTop, safeBottom - effectiveHeight)
        return windowY.coerceIn(safeTop, maxY)
    }

    fun clampCenterX(centerX: Float, windowWidth: Float): Float {
        val half = windowWidth.coerceAtLeast(0f) / 2f
        val minX = safeLeft + half
        val maxX = maxOf(minX, safeRight - half)
        return centerX.coerceIn(minX, maxX)
    }

    fun clampTopY(topY: Float, windowHeight: Float): Float {
        val effectiveHeight = windowHeight.coerceAtLeast(0f)
        val minY = safeTop.toFloat()
        val maxY = maxOf(minY, safeBottom - effectiveHeight)
        return topY.coerceIn(minY, maxY)
    }
}

/**
 * Resolves inset-aware [SafeScreenBounds] across Android API levels (29..35+)
 * and proportionally remaps overlay positions across rotations and fold changes.
 */
object OverlayBoundsResolver {

    fun resolve(
        windowManager: WindowManager,
        resources: Resources,
        sdkInt: Int = Build.VERSION.SDK_INT
    ): SafeScreenBounds {
        val density = resources.displayMetrics.density.takeIf { it > 0f } ?: 1f
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && sdkInt >= Build.VERSION_CODES.R) {
            return resolveApi30Plus(windowManager, resources, density)
        }
        return resolveLegacy(windowManager, resources, density)
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun resolveApi30Plus(
        windowManager: WindowManager,
        resources: Resources,
        density: Float
    ): SafeScreenBounds {
        val maxBounds = try {
            windowManager.maximumWindowMetrics.bounds
        } catch (_: Exception) {
            return resolveLegacy(windowManager, resources, density)
        }

        val screenWidth = (if (maxBounds.width() > 0) maxBounds.width() else resources.displayMetrics.widthPixels)
            .coerceAtLeast(1)
        val screenHeight = (if (maxBounds.height() > 0) maxBounds.height() else resources.displayMetrics.heightPixels)
            .coerceAtLeast(1)

        var safeLeft = 0
        var safeTop = 0
        var safeRight = screenWidth
        var safeBottom = screenHeight

        try {
            val insets = windowManager.currentWindowMetrics.windowInsets.getInsetsIgnoringVisibility(
                WindowInsets.Type.displayCutout() or
                    WindowInsets.Type.statusBars() or
                    WindowInsets.Type.navigationBars()
            )
            val candidateLeft = insets.left.coerceIn(0, screenWidth - 1)
            val candidateTop = insets.top.coerceIn(0, screenHeight - 1)
            val candidateRight = (screenWidth - insets.right).coerceIn(1, screenWidth)
            val candidateBottom = (screenHeight - insets.bottom).coerceIn(1, screenHeight)

            if (candidateRight > candidateLeft) {
                safeLeft = candidateLeft
                safeRight = candidateRight
            }
            if (candidateBottom > candidateTop) {
                safeTop = candidateTop
                safeBottom = candidateBottom
            }
        } catch (_: Exception) {
            // Fall back to full screen bounds if insets cannot be queried (e.g. shadows/mocks)
        }

        return SafeScreenBounds(
            screenWidth = screenWidth,
            screenHeight = screenHeight,
            density = density,
            safeLeft = safeLeft,
            safeTop = safeTop,
            safeRight = safeRight,
            safeBottom = safeBottom
        )
    }

    @Suppress("DEPRECATION")
    private fun resolveLegacy(
        windowManager: WindowManager,
        resources: Resources,
        density: Float
    ): SafeScreenBounds {
        val metrics = DisplayMetrics()
        try {
            windowManager.defaultDisplay?.getRealMetrics(metrics)
        } catch (_: Exception) {
            // Fall back to resources.displayMetrics below
        }

        val screenWidth = (if (metrics.widthPixels > 0) metrics.widthPixels else resources.displayMetrics.widthPixels)
            .coerceAtLeast(1)
        val screenHeight = (if (metrics.heightPixels > 0) metrics.heightPixels else resources.displayMetrics.heightPixels)
            .coerceAtLeast(1)

        val statusBarHeight = readStatusBarHeight(resources)
        val safeTop = if (statusBarHeight in 1 until screenHeight) statusBarHeight else 0

        return SafeScreenBounds(
            screenWidth = screenWidth,
            screenHeight = screenHeight,
            density = density,
            safeLeft = 0,
            safeTop = safeTop,
            safeRight = screenWidth,
            safeBottom = screenHeight
        )
    }

    @SuppressLint("DiscouragedApi", "InternalInsetResource")
    private fun readStatusBarHeight(resources: Resources): Int {
        return try {
            val resId = resources.getIdentifier("status_bar_height", "dimen", "android")
            if (resId > 0) resources.getDimensionPixelSize(resId).coerceAtLeast(0) else 0
        } catch (_: Exception) {
            0
        }
    }

    /**
     * Remaps a window's `(centerX, topY)` position proportionally from [oldBounds]
     * into [newBounds], preserving relative position within each safe travel span.
     */
    fun remapProportionalPosition(
        oldCenterX: Float,
        oldTopY: Float,
        oldBounds: SafeScreenBounds,
        newBounds: SafeScreenBounds,
        windowSize: Float
    ): Pair<Float, Float> {
        val size = windowSize.coerceAtLeast(0f)
        val half = size / 2f

        val oldMinX = oldBounds.safeLeft + half
        val oldMaxX = maxOf(oldMinX, oldBounds.safeRight - half)
        val oldSpanX = oldMaxX - oldMinX

        val oldMinY = oldBounds.safeTop.toFloat()
        val oldMaxY = maxOf(oldMinY, oldBounds.safeBottom - size)
        val oldSpanY = oldMaxY - oldMinY

        val ratioX = if (oldSpanX > 0f) {
            ((oldCenterX - oldMinX) / oldSpanX).coerceIn(0f, 1f)
        } else {
            when {
                oldCenterX < oldBounds.centerX -> 0f
                oldCenterX > oldBounds.centerX -> 1f
                else -> 0.5f
            }
        }

        val ratioY = if (oldSpanY > 0f) {
            ((oldTopY - oldMinY) / oldSpanY).coerceIn(0f, 1f)
        } else {
            0f
        }

        val newMinX = newBounds.safeLeft + half
        val newMaxX = maxOf(newMinX, newBounds.safeRight - half)
        val newSpanX = newMaxX - newMinX

        val newMinY = newBounds.safeTop.toFloat()
        val newMaxY = maxOf(newMinY, newBounds.safeBottom - size)
        val newSpanY = newMaxY - newMinY

        val mappedCenterX = newBounds.clampCenterX(newMinX + ratioX * newSpanX, size)
        val mappedTopY = newBounds.clampTopY(newMinY + ratioY * newSpanY, size)

        return mappedCenterX to mappedTopY
    }
}
