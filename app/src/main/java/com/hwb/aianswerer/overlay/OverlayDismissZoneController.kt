package com.hwb.aianswerer.overlay

import android.content.Context
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.dp
import com.hwb.aianswerer.FloatingWindowManager
import com.hwb.aianswerer.SettingsService
import com.hwb.aianswerer.ui.components.DismissZoneGeometry
import com.hwb.aianswerer.ui.components.WindowEContent
import com.hwb.aianswerer.ui.theme.AIAnswererTheme
import com.hwb.aianswerer.ui.theme.sandboxTheme
import com.hwb.aianswerer.utils.AppLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Window E（底部拖入关闭热区）独立控制器：负责懒创建、接近度计算、触觉反馈与延迟卸载。
 */
internal class OverlayDismissZoneController(
    private val context: Context,
    private val overlayHost: ComposeOverlayHost,
    private val windowMgr: FloatingWindowManager,
    private val settings: SettingsService,
    private val scope: CoroutineScope,
    private val isDestroyed: () -> Boolean
) {
    private var windowEView: ComposeView? = null
    private val isVisible = mutableStateOf(false)
    private val isTargetActive = mutableStateOf(false)
    private val proximity = mutableFloatStateOf(0f)
    private val bottomInsetDp = mutableFloatStateOf(0f)
    private var hideJob: Job? = null

    fun currentView(): ComposeView? = windowEView

    fun isDismissTargetActive(): Boolean = isTargetActive.value

    fun show(bounds: SafeScreenBounds) {
        if (isDestroyed()) return
        hideJob?.cancel()
        hideJob = null
        val safeBottomInsetPx = (bounds.screenHeight - bounds.safeBottom).coerceAtLeast(0)
        bottomInsetDp.floatValue = safeBottomInsetPx / bounds.density
        isTargetActive.value = false
        proximity.floatValue = 0f

        if (windowMgr.eView == null) {
            val isStealth = settings.stealthMode.value
            val eComposeView = overlayHost.createComposeView(context, isStealth) {
                AIAnswererTheme {
                    WindowEContent(
                        t = sandboxTheme(),
                        visible = isVisible.value,
                        isTargetActive = isTargetActive.value,
                        proximity = proximity.floatValue,
                        bottomInsetDp = bottomInsetDp.floatValue.dp
                    )
                }
            }
            val eParams = windowMgr.createLayoutParams(
                windowId = FloatingWindowManager.WindowId.E,
                buttonSizePx = 0,
                isStealth = isStealth
            )
            try {
                windowMgr.attachE(eComposeView, eParams, applySkipScreenshot = isStealth)
                windowEView = eComposeView
            } catch (e: Exception) {
                AppLog.e("FWS", "attachE failed", e)
                overlayHost.disposeView(eComposeView)
                return
            }
        }
        isVisible.value = true
    }

    fun updateForDrag(
        pillCenterX: Float,
        pillCenterY: Float,
        bounds: SafeScreenBounds,
        hapticAnchorView: View?
    ) {
        val safeBottomInsetPx = (bounds.screenHeight - bounds.safeBottom).coerceAtLeast(0).toFloat()
        bottomInsetDp.floatValue = safeBottomInsetPx / bounds.density
        val nextProximity = DismissZoneGeometry.computeProximity(
            fingerCenterX = pillCenterX,
            fingerCenterY = pillCenterY,
            screenWidth = bounds.screenWidth.toFloat(),
            screenHeight = bounds.screenHeight.toFloat(),
            safeBottomInsetPx = safeBottomInsetPx,
            density = bounds.density
        )
        val wasActive = isTargetActive.value
        val active = DismissZoneGeometry.isPointInDismissZone(
            fingerCenterX = pillCenterX,
            fingerCenterY = pillCenterY,
            screenWidth = bounds.screenWidth.toFloat(),
            screenHeight = bounds.screenHeight.toFloat(),
            safeBottomInsetPx = safeBottomInsetPx,
            density = bounds.density,
            wasActive = wasActive
        )
        proximity.floatValue = nextProximity
        isTargetActive.value = active
        if (active && !wasActive) {
            hapticAnchorView?.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        }
    }

    fun hide(immediate: Boolean = false) {
        isVisible.value = false
        isTargetActive.value = false
        proximity.floatValue = 0f
        hideJob?.cancel()
        if (immediate || isDestroyed()) {
            detachNow()
            return
        }
        hideJob = scope.launch {
            delay(180L)
            if (!isVisible.value) {
                detachNow()
            }
        }
    }

    fun destroy() {
        hideJob?.cancel()
        hideJob = null
        detachNow()
    }

    private fun detachNow() {
        hideJob = null
        windowMgr.detachE()
        overlayHost.disposeView(windowEView)
        windowEView = null
    }
}
