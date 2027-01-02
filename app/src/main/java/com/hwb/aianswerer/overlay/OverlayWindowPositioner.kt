package com.hwb.aianswerer.overlay

import android.content.Context
import android.os.SystemClock
import android.view.WindowManager
import android.widget.Toast
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import com.hwb.aianswerer.Constants
import com.hwb.aianswerer.FloatingWindowManager
import com.hwb.aianswerer.FloatingWindowViewModel
import com.hwb.aianswerer.R
import com.hwb.aianswerer.SettingsService
import com.hwb.aianswerer.config.AppConfig
import com.hwb.aianswerer.ui.components.FWDims
import com.hwb.aianswerer.utils.AppLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlin.math.abs

/**
 * 悬浮窗 A/B/C/D 共享测量与过渡状态容器，由 [OverlayWindowCoordinator] 与 [OverlayWindowPositioner] 协同读写。
 */
internal class OverlayWindowState {
    @Volatile var destroyed: Boolean = false
    val isDraggingA = mutableStateOf(false)

    var measuredSizeA: Pair<Float, Float>? = null
    var measuredSizeB: Pair<Float, Float>? = null
    var measuredWindowCHeight: Float? = null
    var measuredWindowDHeight: Float? = null

    val windowCardWidthDp = mutableFloatStateOf(FWDims.cardWidthDp.value)
    val windowCMaxHeightDp = mutableFloatStateOf(FWDims.cardCompactMaxHeight.value)
    val windowDMaxHeightDp = mutableFloatStateOf(FWDims.cardMaxHeight.value)

    var windowTransitionJob: Job? = null
}

internal data class WindowDLayout(
    val x: Int,
    val y: Int,
    val width: Int,
    val height: Int,
    val placedBelow: Boolean,
    val safeTop: Int,
    val screenW: Float,
    val screenH: Float,
    val density: Float
)

/**
 * 悬浮窗几何定位与拖拽/贴边/旋屏重排控制器（Window A / B / C / D 坐标协同）。
 */
internal class OverlayWindowPositioner(
    private val context: Context,
    private val windowMgr: FloatingWindowManager,
    private val settings: SettingsService,
    private val viewModel: FloatingWindowViewModel,
    private val state: OverlayWindowState,
    private val dismissZone: OverlayDismissZoneController,
    private val scope: CoroutineScope,
    private val dragStrategyProvider: () -> OverlayDragStrategy,
    private val onStopService: () -> Unit
) {
    private var lastScreenBounds: SafeScreenBounds? = null
    private var lastAnimSyncMs: Long = 0L

    fun currentBounds(): SafeScreenBounds {
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        return OverlayBoundsResolver.resolve(wm, context.resources)
    }

    fun recordInitialBounds() {
        lastScreenBounds = currentBounds()
    }

    fun getAWindowSize(): Int {
        val density = context.resources.displayMetrics.density
        val buttonSizePx = settings.floatButtonSizeDp.value * density
        val padding = (FWDims.pillEdgeMargin.value * 2 * density).toInt()
        return buttonSizePx.toInt() + padding
    }

    fun updateWindowAPosition() {
        if (state.destroyed) return
        if (windowMgr.aParams == null) return
        val bounds = currentBounds()
        val screenW = bounds.screenWidth.toFloat()
        val screenH = bounds.screenHeight.toFloat()
        val aSize = getAWindowSize()
        val snap = dragStrategyProvider().onDragEnd(
            currentCenterX = viewModel.floatOffsetX.floatValue,
            currentTopY = viewModel.floatOffsetY.floatValue,
            windowSize = aSize.toFloat(),
            bounds = bounds
        )

        val x = bounds.clampWindowX(snap.windowX.toInt(), aSize)
        val y = bounds.clampWindowY(snap.topY.toInt(), aSize)

        viewModel.floatOffsetX.floatValue = snap.centerX
        viewModel.floatOffsetY.floatValue = snap.topY
        viewModel.displayWindowX.floatValue = x.toFloat()
        windowMgr.updateLayoutA(
            windowX = x,
            windowY = y,
            width = aSize,
            height = aSize,
            alpha = Constants.VISIBLE_ALPHA,
            screenW = screenW,
            screenH = screenH
        )

        syncB()
        syncC()
        positionWindowD()
    }

    fun syncB() {
        val aParams = windowMgr.aParams ?: return
        if (windowMgr.bView == null) return
        val bounds = currentBounds()
        val screenW = bounds.screenWidth.toFloat()
        val screenH = bounds.screenHeight.toFloat()
        val density = bounds.density
        val isLeft = viewModel.floatOffsetX.floatValue < bounds.centerX

        val bP = windowMgr.bParams ?: return
        val (estW, estH) = estimateWindowBSizePx(density)
        val measuredW = state.measuredSizeB?.first?.toInt()?.takeIf { it > 0 }
        val measuredH = state.measuredSizeB?.second?.toInt()?.takeIf { it > 0 }
        val effectiveW = measuredW ?: if (bP.width > 0) bP.width else estW
        val effectiveH = measuredH ?: if (bP.height > 0) bP.height else estH

        val pillVisual = currentPillVisualRect(aParams, bounds)
        val bLayout = OverlayLayoutGeometry.computeWindowBLayout(
            pillVisual = pillVisual,
            windowBWidth = effectiveW,
            windowBHeight = effectiveH,
            shadowPadPx = OverlayLayoutGeometry.dpToPx(FWDims.quickPanelShadowPad.value, density),
            visualGapPx = OverlayLayoutGeometry.dpToPx(FWDims.quickPanelGap.value, density),
            isLeftSide = isLeft,
            bounds = bounds
        )

        // 保持 WRAP_CONTENT，避免监听开关切换导致快捷动作数在 6/7/8 项间动态增减时
        // WindowManager 锁死在旧测量宽度而裁剪新增按钮（真机实测：开启监听增加「立即提问」后第 7 项被裁剪）。
        windowMgr.updateLayoutB(
            windowX = bLayout.windowX,
            windowY = bLayout.windowY,
            width = WindowManager.LayoutParams.WRAP_CONTENT,
            height = WindowManager.LayoutParams.WRAP_CONTENT,
            alpha = Constants.VISIBLE_ALPHA,
            screenW = screenW,
            screenH = screenH
        )
    }

    fun syncC() {
        val aParams = windowMgr.aParams ?: return
        if (windowMgr.cView == null) return
        val bounds = currentBounds()
        val screenW = bounds.screenWidth.toFloat()
        val screenH = bounds.screenHeight.toFloat()
        val density = bounds.density

        val defaultH = (FWDims.cardCompactInitHeight.value * density).toInt()
        val cH = (state.measuredWindowCHeight ?: defaultH.toFloat()).toInt()
        val pillVisual = currentPillVisualRect(aParams, bounds)
        val quickVisual = currentQuickPanelVisualRect(bounds)

        val cardLayout = OverlayLayoutGeometry.computeCardLayout(
            pillVisual = pillVisual,
            quickPanelVisual = quickVisual,
            desiredCardWidthPx = OverlayLayoutGeometry.dpToPx(FWDims.cardWidthDp.value, density),
            measuredCardHeightPx = cH,
            maxCapHeightPx = OverlayLayoutGeometry.dpToPx(FWDims.cardCompactMaxHeight.value, density),
            horizontalMarginPx = OverlayLayoutGeometry.dpToPx(FWDims.cardHorizontalMarginDp.value, density),
            verticalGapPx = OverlayLayoutGeometry.dpToPx(FWDims.cardVisualGapDp.value, density),
            bounds = bounds
        )

        state.windowCardWidthDp.floatValue = cardLayout.widthPx / density
        state.windowCMaxHeightDp.floatValue = cardLayout.maxHeightPx / density

        windowMgr.updateLayoutC(
            windowX = cardLayout.windowX,
            windowY = cardLayout.windowY,
            width = cardLayout.widthPx,
            height = WindowManager.LayoutParams.WRAP_CONTENT,
            alpha = Constants.VISIBLE_ALPHA,
            screenW = screenW,
            screenH = screenH
        )
    }

    fun computeWindowDLayout(): WindowDLayout? {
        if (windowMgr.dView == null) return null
        val aParams = windowMgr.aParams ?: return null
        val bounds = currentBounds()
        val screenW = bounds.screenWidth.toFloat()
        val screenH = bounds.screenHeight.toFloat()
        val density = bounds.density
        AppLog.d("FWS", "positionWindowD: aPos=${aParams.x},${aParams.y} aSize=${aParams.width}x${aParams.height}")

        val pillVisual = currentPillVisualRect(aParams, bounds)
        val quickVisual = currentQuickPanelVisualRect(bounds)
        val cardLayout = OverlayLayoutGeometry.computeCardLayout(
            pillVisual = pillVisual,
            quickPanelVisual = quickVisual,
            desiredCardWidthPx = OverlayLayoutGeometry.dpToPx(FWDims.cardWidthDp.value, density),
            measuredCardHeightPx = state.measuredWindowDHeight?.toInt(),
            maxCapHeightPx = OverlayLayoutGeometry.dpToPx(FWDims.cardMaxHeight.value, density),
            horizontalMarginPx = OverlayLayoutGeometry.dpToPx(FWDims.cardHorizontalMarginDp.value, density),
            verticalGapPx = OverlayLayoutGeometry.dpToPx(FWDims.cardVisualGapDp.value, density),
            bounds = bounds
        )

        state.windowCardWidthDp.floatValue = cardLayout.widthPx / density
        state.windowDMaxHeightDp.floatValue = cardLayout.maxHeightPx / density

        val dH = (state.measuredWindowDHeight?.toInt() ?: cardLayout.maxHeightPx).coerceIn(1, cardLayout.maxHeightPx)
        return WindowDLayout(
            x = cardLayout.windowX,
            y = cardLayout.windowY,
            width = cardLayout.widthPx,
            height = dH,
            placedBelow = cardLayout.placedBelow,
            safeTop = bounds.safeTop,
            screenW = screenW,
            screenH = screenH,
            density = density
        )
    }

    fun positionWindowD() {
        val layout = computeWindowDLayout() ?: return
        windowMgr.updateLayoutD(
            windowX = layout.x,
            windowY = layout.y,
            width = layout.width,
            height = WindowManager.LayoutParams.WRAP_CONTENT,
            alpha = Constants.VISIBLE_ALPHA,
            screenW = layout.screenW,
            screenH = layout.screenH
        )
    }

    fun dragWindowBy(deltaX: Float, deltaY: Float) {
        viewModel.windowXAnimJob?.cancel()
        viewModel.windowXAnimJob = null
        state.windowTransitionJob?.cancel()
        val bounds = currentBounds()
        val aSize = getAWindowSize().toFloat()

        // 拖动时放宽底部边界至屏幕底缘，允许悬浮球自由拖入底部关闭热区
        val dragBounds = bounds.copy(safeBottom = bounds.screenHeight)
        val pos = dragStrategyProvider().onDrag(
            currentCenterX = viewModel.floatOffsetX.floatValue,
            currentTopY = viewModel.floatOffsetY.floatValue,
            deltaX = deltaX,
            deltaY = deltaY,
            windowSize = aSize,
            bounds = dragBounds
        )

        viewModel.floatOffsetX.floatValue = pos.centerX
        viewModel.floatOffsetY.floatValue = pos.topY
        viewModel.displayWindowX.floatValue = pos.windowX.toFloat()

        windowMgr.updateLayoutA(
            windowX = pos.windowX,
            windowY = pos.windowY,
            width = aSize.toInt(),
            height = aSize.toInt(),
            alpha = Constants.VISIBLE_ALPHA,
            screenW = bounds.screenWidth.toFloat(),
            screenH = bounds.screenHeight.toFloat()
        )
        syncB()
        syncC()
        positionWindowD()
        dismissZone.updateForDrag(
            pillCenterX = pos.centerX,
            pillCenterY = pos.topY + aSize / 2f,
            bounds = bounds,
            hapticAnchorView = windowMgr.aView
        )
    }

    fun handleDragEnd() {
        if (dismissZone.isDismissTargetActive()) {
            dismissZone.hide(immediate = true)
            Toast.makeText(context, context.getString(R.string.toast_mode_stopped), Toast.LENGTH_SHORT).show()
            onStopService()
            return
        }
        dismissZone.hide()
        val bounds = currentBounds()
        val aSize = getAWindowSize().toFloat()
        val snap = dragStrategyProvider().onDragEnd(
            currentCenterX = viewModel.floatOffsetX.floatValue,
            currentTopY = viewModel.floatOffsetY.floatValue,
            windowSize = aSize,
            bounds = bounds
        )
        viewModel.floatOffsetX.floatValue = snap.centerX
        viewModel.floatOffsetY.floatValue = snap.topY
        windowMgr.aParams?.let { aP ->
            val clampedY = bounds.clampWindowY(snap.topY.toInt(), aSize.toInt())
            if (clampedY != aP.y) {
                windowMgr.updateLayoutA(
                    windowX = aP.x,
                    windowY = clampedY,
                    width = aP.width,
                    height = aP.height,
                    alpha = Constants.VISIBLE_ALPHA,
                    screenW = bounds.screenWidth.toFloat(),
                    screenH = bounds.screenHeight.toFloat()
                )
            }
        }
        animateWindowX(snap.windowX, animated = snap.animated)
    }

    fun animateWindowX(targetX: Float, animated: Boolean) {
        viewModel.windowXAnimJob?.cancel()
        if (!animated) {
            viewModel.displayWindowX.floatValue = targetX
            val aParams = windowMgr.aParams ?: return
            val bounds = currentBounds()
            windowMgr.updateLayoutA(
                windowX = targetX.toInt(),
                windowY = aParams.y,
                width = aParams.width,
                height = aParams.height,
                alpha = Constants.VISIBLE_ALPHA,
                screenW = bounds.screenWidth.toFloat(),
                screenH = bounds.screenHeight.toFloat()
            )
            syncB()
            syncC()
            positionWindowD()
            return
        }
        viewModel.windowXAnimJob = windowMgr.animateWindowX(
            scope = scope,
            from = viewModel.displayWindowX.floatValue,
            to = targetX
        ) anim@{ currentX ->
            viewModel.displayWindowX.floatValue = currentX
            val aParams = windowMgr.aParams ?: return@anim
            val bounds = currentBounds()
            windowMgr.updateLayoutA(
                windowX = currentX.toInt(),
                windowY = aParams.y,
                width = aParams.width,
                height = aParams.height,
                alpha = Constants.VISIBLE_ALPHA,
                screenW = bounds.screenWidth.toFloat(),
                screenH = bounds.screenHeight.toFloat()
            )
            val now = SystemClock.uptimeMillis()
            val isFinalFrame = abs(currentX - targetX) < 0.5f
            if (isFinalFrame || now - lastAnimSyncMs >= 50L) {
                lastAnimSyncMs = now
                syncB()
                syncC()
                positionWindowD()
            }
        }
    }

    /**
     * 横竖屏旋转或折叠屏展开/折起时按比例恢复悬浮球位置并重排全部伴生窗口。
     */
    fun onConfigurationChanged() {
        if (state.destroyed) return
        val newBounds = currentBounds()
        val oldBounds = lastScreenBounds
        if (oldBounds == null ||
            (oldBounds.screenWidth == newBounds.screenWidth &&
                oldBounds.screenHeight == newBounds.screenHeight &&
                oldBounds.safeLeft == newBounds.safeLeft &&
                oldBounds.safeTop == newBounds.safeTop &&
                oldBounds.safeRight == newBounds.safeRight &&
                oldBounds.safeBottom == newBounds.safeBottom)
        ) {
            lastScreenBounds = newBounds
            return
        }

        val aSize = getAWindowSize().toFloat()
        val (newOffsetX, newOffsetY) = OverlayBoundsResolver.remapProportionalPosition(
            oldCenterX = viewModel.floatOffsetX.floatValue,
            oldTopY = viewModel.floatOffsetY.floatValue,
            oldBounds = oldBounds,
            newBounds = newBounds,
            windowSize = aSize
        )
        viewModel.floatOffsetX.floatValue = newOffsetX
        viewModel.floatOffsetY.floatValue = newOffsetY
        lastScreenBounds = newBounds

        if (viewModel.cropMode != AppConfig.CROP_MODE_FULL) {
            viewModel.invalidateCaptureSession()
        }
        if (viewModel.savedCropRect != null || viewModel.savedCropRectEach != null) {
            viewModel.savedCropRect = null
            viewModel.savedCropRectEach = null
            AppLog.d("FWS", "cleared stale crop rects after configuration change")
        }

        AppLog.d(
            "FWS",
            "onConfigurationChanged: ${oldBounds.screenWidth}x${oldBounds.screenHeight} -> " +
                "${newBounds.screenWidth}x${newBounds.screenHeight}, offset=$newOffsetX,$newOffsetY"
        )
        updateWindowAPosition()
        windowMgr.setAllAlpha(if (settings.stealthMode.value) Constants.STEALTH_ALPHA else Constants.VISIBLE_ALPHA)
    }

    private fun currentPillVisualRect(
        aParams: WindowManager.LayoutParams,
        bounds: SafeScreenBounds
    ): VisualRect {
        val density = bounds.density
        val defaultPillH = OverlayLayoutGeometry.dpToPx(settings.floatButtonSizeDp.value.toFloat(), density)
        val defaultPillW = OverlayLayoutGeometry.dpToPx(settings.floatButtonSizeDp.value * 40f / 36f, density)
        val pillW = state.measuredSizeA?.first?.toInt()?.takeIf { it > 0 } ?: defaultPillW
        val pillH = state.measuredSizeA?.second?.toInt()?.takeIf { it > 0 } ?: defaultPillH
        val isLeft = viewModel.floatOffsetX.floatValue < bounds.centerX
        return OverlayLayoutGeometry.computePillVisualRect(
            windowAX = aParams.x,
            windowAY = aParams.y,
            windowAWidth = aParams.width,
            windowAHeight = aParams.height,
            pillWidthPx = pillW,
            pillHeightPx = pillH,
            isLeftSide = isLeft,
            isDragging = state.isDraggingA.value
        )
    }

    private fun currentQuickPanelVisualRect(bounds: SafeScreenBounds): VisualRect? {
        if (windowMgr.bView == null) return null
        val bParams = windowMgr.bParams ?: return null
        val density = bounds.density
        val shadowPadPx = OverlayLayoutGeometry.dpToPx(FWDims.quickPanelShadowPad.value, density)
        val (estW, estH) = estimateWindowBSizePx(density)
        val bW = state.measuredSizeB?.first?.toInt()?.takeIf { it > 0 }
            ?: if (bParams.width > 0) bParams.width else estW
        val bH = state.measuredSizeB?.second?.toInt()?.takeIf { it > 0 }
            ?: if (bParams.height > 0) bParams.height else estH
        return VisualRect(
            left = bParams.x + shadowPadPx,
            top = bParams.y + shadowPadPx,
            right = bParams.x + bW - shadowPadPx,
            bottom = bParams.y + bH - shadowPadPx
        )
    }

    private fun estimateWindowBSizePx(density: Float): Pair<Int, Int> {
        val shadowPad = FWDims.quickPanelShadowPad.value
        val estW = OverlayLayoutGeometry.dpToPx(
            FWDims.quickBtnSize.value * 5 + FWDims.quickBtnSpacing.value * 4 +
                FWDims.quickPanelHPadding.value * 2 + shadowPad * 2,
            density
        )
        val estH = OverlayLayoutGeometry.dpToPx(
            FWDims.quickBtnSize.value + FWDims.quickPanelVPadding.value * 2 + shadowPad * 2,
            density
        )
        return estW to estH
    }
}
