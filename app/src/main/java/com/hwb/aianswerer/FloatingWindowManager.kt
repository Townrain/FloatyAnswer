package com.hwb.aianswerer

import android.content.Context
import android.graphics.PixelFormat
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import com.hwb.aianswerer.overlay.AntiScreenshotHelper
import com.hwb.aianswerer.ui.components.FWDims
import com.hwb.aianswerer.utils.AppLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.EnumMap

/**
 * 悬浮窗管理 — 多窗口（A=Pill, B=Toggles, C=Card, D=Detail, E=DismissZone）的创建、位置、焦点与动画操作。
 *
 * 不管 Compose 内容是什么，不管答题业务逻辑。
 * 只负责把 ComposeView 贴到屏幕上，并响应位置/大小/焦点变化。
 */
class FloatingWindowManager(
    private val context: Context,
    private val sdkIntProvider: () -> Int = { Build.VERSION.SDK_INT },
    private val skipScreenshotApplier: (View, Boolean) -> Unit = { view, enabled ->
        AntiScreenshotHelper.applyTo(view, enabled)
    }
) {
    val windowManager: WindowManager =
        context.getSystemService(Context.WINDOW_SERVICE) as WindowManager

    /** Android 12+ 可尝试让系统直接省略悬浮层。截屏保护始终由 FLAG_SECURE 提供。 */
    val usesSkipScreenshotForStealth: Boolean
        get() = AntiScreenshotHelper.isSupported(sdkIntProvider())

    private var animJob: Job? = null

    enum class WindowId { A, B, C, D, E }

    private class WindowSlot(
        var view: View? = null,
        var params: WindowManager.LayoutParams? = null,
        var skipScreenshotApplied: Boolean = false
    )

    private val slots: EnumMap<WindowId, WindowSlot> =
        EnumMap<WindowId, WindowSlot>(WindowId::class.java).apply {
            WindowId.entries.forEach { put(it, WindowSlot()) }
        }

    private fun slot(id: WindowId): WindowSlot = slots.getValue(id)

    // 播放窗口动画、重排布局或挂载新窗口时，保持本次取帧的临时透明与去保护状态。
    private var captureActive = false
    private var stealthSuspendedForCapture = false
    private fun windowAlpha(requested: Float) = if (captureActive) 0f else requested

    internal fun setCaptureAlpha(alpha: Float) {
        val entering = alpha == 0f
        captureActive = entering
        if (!entering) {
            val wasSuspended = stealthSuspendedForCapture
            stealthSuspendedForCapture = false
            // 取帧结束时若已切回非隐身态（FLAG_SECURE 未重新施加），补撤此前为免黑块而保留的 skipScreenshot。
            if (wasSuspended) {
                revokePendingSkipScreenshotForNonStealth()
            }
        }
        setAllAlpha(alpha)
    }

    /**
     * 取帧窗口专用的截屏保护切换：
     * - 取帧前（!enabled && captureActive）仅临时撤除会导致自截图出现黑块的 FLAG_SECURE，
     *   同时保留 Android 12+ 的 setSkipScreenshot(true) 不撤除，避免取帧恢复后出现短暂黑块闪烁窗口；
     * - 取帧结束后按最新配置统一恢复保护（含取帧中途挂载的新窗口与 ROM 可能重建的 SurfaceControl）。
     */
    internal fun setCaptureStealthProtection(enabled: Boolean) {
        stealthSuspendedForCapture = !enabled && captureActive
        if (stealthSuspendedForCapture) {
            setAllFlagSecure(false)
            return
        }
        applyStealthProtectionInternal(enabled)
    }

    private fun revokePendingSkipScreenshotForNonStealth() {
        if (!usesSkipScreenshotForStealth) return
        slots.values.forEach { target ->
            val view = target.view ?: return@forEach
            val params = target.params ?: return@forEach
            val isSecure = (params.flags and WindowManager.LayoutParams.FLAG_SECURE) != 0
            if (!isSecure && target.skipScreenshotApplied) {
                target.skipScreenshotApplied = false
                skipScreenshotApplier(view, false)
            }
        }
    }

    private fun findSlotByView(view: View?): WindowSlot? {
        if (view == null) return null
        return slots.values.firstOrNull { it.view == view }
    }

    var aParams: WindowManager.LayoutParams?
        get() = slot(WindowId.A).params
        set(value) { slot(WindowId.A).params = value }
    var bParams: WindowManager.LayoutParams?
        get() = slot(WindowId.B).params
        set(value) { slot(WindowId.B).params = value }
    var cParams: WindowManager.LayoutParams?
        get() = slot(WindowId.C).params
        set(value) { slot(WindowId.C).params = value }
    var dParams: WindowManager.LayoutParams?
        get() = slot(WindowId.D).params
        set(value) { slot(WindowId.D).params = value }
    var eParams: WindowManager.LayoutParams?
        get() = slot(WindowId.E).params
        set(value) { slot(WindowId.E).params = value }

    var aView: View?
        get() = slot(WindowId.A).view
        set(value) { slot(WindowId.A).view = value }
    var bView: View?
        get() = slot(WindowId.B).view
        set(value) { slot(WindowId.B).view = value }
    var cView: View?
        get() = slot(WindowId.C).view
        set(value) { slot(WindowId.C).view = value }
    var dView: View?
        get() = slot(WindowId.D).view
        set(value) { slot(WindowId.D).view = value }
    var eView: View?
        get() = slot(WindowId.E).view
        set(value) { slot(WindowId.E).view = value }

    // ── Layout params factory ────────────────────────────────────────

    /** 创建指定窗口的布局参数 */
    fun createLayoutParams(
        windowId: WindowId,
        buttonSizePx: Int,
        isStealth: Boolean
    ): WindowManager.LayoutParams {
        val density = context.resources.displayMetrics.density
        // SurfaceControl 可能尚未就绪或被系统替换。布局必须从首次挂载起就受保护。
        val secureFlag = if (isStealth) WindowManager.LayoutParams.FLAG_SECURE else 0

        if (windowId == WindowId.E) {
            val eFlags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                secureFlag
            return WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                eFlags,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                x = 0
                y = 0
                if (isStealth) alpha = Constants.STEALTH_ALPHA
            }
        }

        val flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            secureFlag

        val (width, height) = when (windowId) {
            WindowId.A -> {
                val padding = (FWDims.pillEdgeMargin.value * 2 * density).toInt()
                val size = buttonSizePx + padding
                size to size
            }
            WindowId.B -> {
                // 窗口 B: 宽/高均使用 WRAP_CONTENT，避免胶囊内边距、quickPanelGap 与 8dp 阴影被裁剪
                WindowManager.LayoutParams.WRAP_CONTENT to WindowManager.LayoutParams.WRAP_CONTENT
            }
            WindowId.C -> {
                // 窗口 C: 宽度固定，高度 WRAP_CONTENT —— 窗口自动包裹内容
                // （固定高度会导致 Compose 根被 EXACTLY 约束撑满，onGloballyPositioned 上报窗口高度
                //  而非内容高度，窗口永不收缩、透明区拦截触摸）
                (FWDims.cardWidthDp.value * density).toInt() to WindowManager.LayoutParams.WRAP_CONTENT
            }
            WindowId.D -> {
                // Window D: 宽度同 C，高度 WRAP_CONTENT（同上，自动包裹答案内容）
                (FWDims.cardWidthDp.value * density).toInt() to WindowManager.LayoutParams.WRAP_CONTENT
            }
            WindowId.E -> {
                WindowManager.LayoutParams.MATCH_PARENT to WindowManager.LayoutParams.WRAP_CONTENT
            }
        }

        return WindowManager.LayoutParams(
            width,
            height,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            flags,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 0
            y = 0
            if (isStealth) alpha = Constants.STEALTH_ALPHA
        }
    }

    // ── Unified slot API ─────────────────────────────────────────────

    fun attach(
        id: WindowId,
        view: View,
        params: WindowManager.LayoutParams,
        applySkipScreenshot: Boolean = false
    ) {
        // 先 addView 成功后赋值，避免 addView 失败后字段残留导致状态不一致（S4）
        val effectiveSecure = applySkipScreenshot && !stealthSuspendedForCapture
        if (effectiveSecure) {
            params.flags = params.flags or WindowManager.LayoutParams.FLAG_SECURE
        } else if (stealthSuspendedForCapture) {
            params.flags = params.flags and WindowManager.LayoutParams.FLAG_SECURE.inv()
        }
        params.alpha = windowAlpha(params.alpha)
        windowManager.addView(view, params)
        val target = slot(id)
        target.view = view
        target.params = params
        target.skipScreenshotApplied = effectiveSecure && usesSkipScreenshotForStealth
        if (target.skipScreenshotApplied) {
            skipScreenshotApplier(view, true)
        }
    }

    fun detach(id: WindowId) {
        if (id == WindowId.A) {
            animJob?.cancel()
        }
        val target = slot(id)
        target.view?.let { view ->
            try {
                windowManager.removeView(view)
            } catch (e: Exception) {
                AppLog.e("FWM", "detach($id) failed", e)
            }
        }
        target.view = null
        target.params = null
        target.skipScreenshotApplied = false
    }

    fun updateLayout(
        id: WindowId,
        windowX: Int,
        windowY: Int,
        width: Int,
        height: Int,
        alpha: Float,
        screenW: Float,
        screenH: Float
    ) {
        val target = slot(id)
        val view = target.view ?: return
        val p = target.params ?: return
        p.width = width
        p.height = height
        val clampW = if (p.width > 0) p.width else 0
        val clampH = if (p.height > 0) p.height else 0
        p.x = windowX.coerceIn(0, maxOf(0, screenW.toInt() - clampW))
        p.y = windowY.coerceIn(0, maxOf(0, screenH.toInt() - clampH))
        p.alpha = windowAlpha(alpha)
        try {
            windowManager.updateViewLayout(view, p)
        } catch (e: Exception) {
            AppLog.e("FWM", "updateLayout($id) failed", e)
        }
    }

    fun getView(id: WindowId): View? = slot(id).view

    fun getParams(id: WindowId): WindowManager.LayoutParams? = slot(id).params

    // ── Dynamic keyboard focus toggle (EasyFloat style) ──────────────

    fun setWindowFocusable(windowId: WindowId, focusable: Boolean): Boolean {
        val target = slot(windowId)
        val view = target.view ?: return false
        val params = target.params ?: return false

        if (focusable) {
            params.flags = (params.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()) or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
            @Suppress("DEPRECATION")
            params.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or
                WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE
        } else {
            params.flags = params.flags or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
            params.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN
        }

        return try {
            windowManager.updateViewLayout(view, params)
            true
        } catch (e: Exception) {
            AppLog.e("FWM", "setWindowFocusable($windowId, $focusable) failed", e)
            false
        }
    }

    fun isWindowFocusable(windowId: WindowId): Boolean {
        val target = slot(windowId)
        if (target.view == null) return false
        val params = target.params ?: return false
        return (params.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE) == 0
    }

    // ── Attach (per-window delegates) ────────────────────────────────

    fun attachA(view: View, params: WindowManager.LayoutParams, applySkipScreenshot: Boolean = false) =
        attach(WindowId.A, view, params, applySkipScreenshot)

    fun attachB(view: View, params: WindowManager.LayoutParams, applySkipScreenshot: Boolean = false) =
        attach(WindowId.B, view, params, applySkipScreenshot)

    fun attachC(view: View, params: WindowManager.LayoutParams, applySkipScreenshot: Boolean = false) =
        attach(WindowId.C, view, params, applySkipScreenshot)

    fun attachD(view: View, params: WindowManager.LayoutParams, applySkipScreenshot: Boolean = false) =
        attach(WindowId.D, view, params, applySkipScreenshot)

    fun attachE(view: View, params: WindowManager.LayoutParams, applySkipScreenshot: Boolean = false) =
        attach(WindowId.E, view, params, applySkipScreenshot)

    // ── Detach (per-window delegates) ────────────────────────────────

    fun detachA() = detach(WindowId.A)

    fun detachB() = detach(WindowId.B)

    fun detachC() = detach(WindowId.C)

    fun detachD() = detach(WindowId.D)

    fun detachE() = detach(WindowId.E)

    // ── Per-window layout update delegates ───────────────────────────

    fun updateLayoutA(
        windowX: Int, windowY: Int, width: Int, height: Int,
        alpha: Float, screenW: Float, screenH: Float
    ) = updateLayout(WindowId.A, windowX, windowY, width, height, alpha, screenW, screenH)

    fun updateLayoutB(
        windowX: Int, windowY: Int, width: Int, height: Int,
        alpha: Float, screenW: Float, screenH: Float
    ) = updateLayout(WindowId.B, windowX, windowY, width, height, alpha, screenW, screenH)

    fun updateLayoutC(
        windowX: Int, windowY: Int, width: Int, height: Int,
        alpha: Float, screenW: Float, screenH: Float
    ) = updateLayout(WindowId.C, windowX, windowY, width, height, alpha, screenW, screenH)

    fun updateLayoutD(
        windowX: Int, windowY: Int, width: Int, height: Int,
        alpha: Float, screenW: Float, screenH: Float
    ) = updateLayout(WindowId.D, windowX, windowY, width, height, alpha, screenW, screenH)

    fun updateLayoutE(
        windowX: Int, windowY: Int, width: Int, height: Int,
        alpha: Float, screenW: Float, screenH: Float
    ) = updateLayout(WindowId.E, windowX, windowY, width, height, alpha, screenW, screenH)

    // ── Batch operations ────────────────────────────────────────────

    /** Apply individual actions to matched windows by view identity. */
    fun applyToAllWindows(vararg views: Pair<View?, (WindowManager.LayoutParams) -> Unit>) {
        for ((view, action) in views) {
            val p = findSlotByView(view)?.params
            if (view != null && p != null) {
                action(p)
                p.alpha = windowAlpha(p.alpha)
                try {
                    windowManager.updateViewLayout(view, p)
                } catch (e: Exception) {
                    AppLog.e("FWM", "applyToAllWindows failed", e)
                }
            }
        }
    }

    /** Add or remove FLAG_SECURE on all windows. */
    fun setAllFlagSecure(enabled: Boolean) {
        val flag = WindowManager.LayoutParams.FLAG_SECURE
        slots.values.forEach { target ->
            val view = target.view ?: return@forEach
            val params = target.params ?: return@forEach
            val nextFlags = if (enabled) params.flags or flag else params.flags and flag.inv()
            if (nextFlags == params.flags) return@forEach
            params.flags = nextFlags
            try {
                windowManager.updateViewLayout(view, params)
            } catch (e: Exception) {
                AppLog.e("FWM", "setAllFlagSecure failed", e)
            }
        }
    }

    /**
     * 统一的悬浮窗防截屏隐藏切换：
     * FLAG_SECURE 随窗口保留，保护刚挂载或 Surface 更换期间的内容。
     * Android 12+ 另行尝试 setSkipScreenshot，以便支持的设备从截图中直接省略悬浮层。
     */
    fun setAllStealthProtection(enabled: Boolean) {
        if (stealthSuspendedForCapture && enabled) return
        applyStealthProtectionInternal(enabled)
    }

    private fun applyStealthProtectionInternal(enabled: Boolean) {
        setAllFlagSecure(enabled)
        if (usesSkipScreenshotForStealth) {
            slots.values.forEach { target ->
                val view = target.view ?: return@forEach
                if (enabled) {
                    target.skipScreenshotApplied = true
                    skipScreenshotApplier(view, true)
                } else if (target.skipScreenshotApplied) {
                    target.skipScreenshotApplied = false
                    skipScreenshotApplier(view, false)
                }
            }
        }
    }

    /** Set alpha on all windows. */
    fun setAllAlpha(alpha: Float) {
        slots.values.forEach { target ->
            val view = target.view ?: return@forEach
            val params = target.params ?: return@forEach
            params.alpha = windowAlpha(alpha)
            try {
                windowManager.updateViewLayout(view, params)
            } catch (e: Exception) {
                AppLog.e("FWM", "setAllAlpha failed", e)
            }
        }
    }

    // ── Animation ───────────────────────────────────────────────────

    /** 平滑动画窗口 X 位置（ease-out cubic），用于 Window A 边缘吸附 */
    fun animateWindowX(
        scope: CoroutineScope,
        from: Float,
        to: Float,
        onFrame: (currentX: Float) -> Unit
    ): Job {
        animJob?.cancel()
        val job = scope.launch {
            val duration = 250L
            val start = System.currentTimeMillis()
            try {
                while (isActive) {
                    val elapsed = System.currentTimeMillis() - start
                    val fraction = (elapsed.toFloat() / duration).coerceIn(0f, 1f)
                    val eased = 1f - (1f - fraction) * (1f - fraction) * (1f - fraction)
                    onFrame(from + (to - from) * eased)
                    if (fraction >= 1f) break
                    delay(16)
                }
            } finally {
                onFrame(to)
            }
        }
        animJob = job
        return job
    }

    /** 渐入/渐出单个窗口的透明度（用于折叠动画）。完成后调用 [onDone]。 */
    fun animateWindowAlpha(
        scope: CoroutineScope,
        view: View?,
        from: Float,
        to: Float,
        durationMs: Long = 200L,
        onDone: () -> Unit = {}
    ): Job {
        val job = scope.launch {
            val start = System.currentTimeMillis()
            try {
                while (isActive) {
                    val elapsed = System.currentTimeMillis() - start
                    val fraction = (elapsed.toFloat() / durationMs).coerceIn(0f, 1f)
                    setAlpha(view, from + (to - from) * fraction)
                    if (fraction >= 1f) break
                    delay(16)
                }
            } finally {
                onDone()
            }
        }
        return job
    }

    /**
     * 窗口高度过渡动画:顶部或底部固定,高度从 [fromH] 渐变到 [toH],
     * 可同步渐变透明度。用于 D 窗展开/收起过渡——
     * 收起 = 收缩到紧凑高度 + 淡出,展开 = 从紧凑高度伸展 + 淡入。
     * 无论正常完成还是被取消都会调用 [onDone],由调用方在 onDone 中完成窗口增删收尾。
     */
    fun animateWindowHeight(
        scope: CoroutineScope,
        view: View?,
        fromH: Int,
        toH: Int,
        keepTop: Boolean,
        anchorY: Int,
        fromAlpha: Float? = null,
        toAlpha: Float? = null,
        durationMs: Long = 160L,
        nowMs: () -> Long = { System.currentTimeMillis() },
        onDone: () -> Unit = {}
    ): Job {
        val job = scope.launch {
            val start = nowMs()
            try {
                while (isActive) {
                    val elapsed = nowMs() - start
                    val fraction = (elapsed.toFloat() / durationMs).coerceIn(0f, 1f)
                    // 轻微弹性：back ease-out overshoot 约 3%（用户反馈过强的 10% 已调低），
                    // 避免窗口冲过头造成“抖出”观感
                    val s = 0.5f
                    val t1 = fraction - 1f
                    val eased = t1 * t1 * ((s + 1f) * t1 + s) + 1f
                    val h = (fromH + (toH - fromH) * eased).toInt().coerceAtLeast(0)
                    // keepTop: 顶部固定、底部随高度移动(从下往上收起/展开)
                    // 否则:底部固定(anchorY = 底部 y)、顶部随高度移动
                    val y = if (keepTop) anchorY else anchorY - h
                    val p = if (view == null) null else when (view) {
                        dView -> dParams
                        cView -> cParams
                        else -> null
                    }
                    if (p != null) {
                        p.height = h
                        p.y = y
                        if (fromAlpha != null && toAlpha != null) {
                            p.alpha = windowAlpha(fromAlpha + (toAlpha - fromAlpha) * fraction)
                        }
                        try { windowManager.updateViewLayout(view!!, p) }
                        catch (e: Exception) { AppLog.e("FWM", "animateWindowHeight failed", e) }
                    }
                    if (fraction >= 1f) break
                    // 20ms 帧间隔(约 50fps)：降低动画期间 Compose 重排与 updateViewLayout 的叠加压力
                    delay(20)
                }
            } finally {
                onDone()
            }
        }
        return job
    }

    // ── Backward compat delegates ───────────────────────────────────

    fun attach(view: View, params: WindowManager.LayoutParams) {
        attachA(view, params)
    }

    fun setAlpha(view: View?, alpha: Float) {
        val p = findSlotByView(view)?.params ?: return
        p.alpha = windowAlpha(alpha)
        try {
            windowManager.updateViewLayout(view!!, p)
        } catch (e: Exception) {
            AppLog.e("FWM", "setAlpha failed", e)
        }
    }

    fun detach(view: View?) {
        if (view == null) return
        val id = slots.entries.firstOrNull { it.value.view == view }?.key ?: return
        detach(id)
    }
}
