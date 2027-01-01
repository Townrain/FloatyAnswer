package com.hwb.aianswerer.overlay

import android.annotation.SuppressLint
import android.os.Build
import android.view.SurfaceControl
import android.view.View
import com.hwb.aianswerer.utils.AppLog
import org.lsposed.hiddenapibypass.HiddenApiBypass
import java.util.WeakHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Android 12+ (API 31+) 悬浮窗防截屏/录屏隐藏辅助（Best-Effort）。
 *
 * `FLAG_SECURE` 是窗口级保护回退，截图中可能将受保护窗口区域显示为黑色。
 * `SurfaceControl.Transaction.setSkipScreenshot(sc, true)` 请求系统在截屏/录屏合成时跳过该图层。
 * 厂商实现与权限策略会影响此请求是否生效，因此这里按 Best-Effort 处理。
 *
 * 工程防护：
 * - 仅收窄豁免 `Landroid/view/View;`、`Landroid/view/ViewRootImpl;`、`Landroid/view/SurfaceControl`，
 *   避免全局 `"L"` 放开隐藏 API；
 * - API < 31 或反射在部分定制 ROM 失效时，窗口仍由调用方设置的 FLAG_SECURE 保护。
 */
object AntiScreenshotHelper {
    private const val TAG = "AntiScreenshot"
    internal const val MAX_APPLY_ATTEMPTS = 4
    private val requestLock = Any()
    private val requestVersions = WeakHashMap<View, Long>()
    private val initialized = AtomicBoolean(false)

    internal var immediateApplier: ((View, Boolean) -> String?)? = null

    fun isSupported(sdkInt: Int = Build.VERSION.SDK_INT): Boolean =
        sdkInt >= Build.VERSION_CODES.S

    fun initialize(sdkInt: Int = Build.VERSION.SDK_INT) {
        if (!isSupported(sdkInt)) return
        if (!initialized.compareAndSet(false, true)) return
        runCatching {
            HiddenApiBypass.addHiddenApiExemptions(
                "Landroid/view/View;",
                "Landroid/view/ViewRootImpl;",
                "Landroid/view/SurfaceControl"
            )
            AppLog.d(TAG, "HiddenApiBypass initialized for SurfaceControl")
        }.onFailure { e ->
            initialized.set(false)
            AppLog.w(TAG, "HiddenApiBypass init failed: ${e.message}")
        }
    }

    /**
     * 对通过 `WindowManager.addView()` 挂载的根 View 应用或取消 `setSkipScreenshot`。
     * 必须在 `addView` 之后调用，内部通过 `view.post` 等待 ViewRootImpl 就绪。
     */
    fun applyTo(
        view: View,
        skipScreenshot: Boolean = true,
        sdkInt: Int = Build.VERSION.SDK_INT
    ) {
        if (!isSupported(sdkInt)) return
        initialize(sdkInt)
        val version = synchronized(requestLock) {
            (requestVersions[view] ?: 0L).plus(1L).also { requestVersions[view] = it }
        }
        val attempt = object : Runnable {
            private var attemptNumber = 0

            override fun run() {
                if (!isCurrentRequest(view, version)) return
                if (!view.isAttachedToWindow) return
                val failureReason = applyImmediateWithReason(view, skipScreenshot)
                if (failureReason == null) {
                    AppLog.d(TAG, "setSkipScreenshot($skipScreenshot) transaction submitted")
                    return
                }
                attemptNumber++
                if (attemptNumber < MAX_APPLY_ATTEMPTS && isCurrentRequest(view, version) && view.isAttachedToWindow) {
                    // addView can return before ViewRootImpl publishes a valid SurfaceControl.
                    view.postDelayed(this, 50L * attemptNumber)
                } else if (isCurrentRequest(view, version) && view.isAttachedToWindow) {
                    AppLog.w(
                        TAG,
                        "setSkipScreenshot($skipScreenshot) unavailable after $MAX_APPLY_ATTEMPTS attempts ($failureReason); FLAG_SECURE remains the fallback"
                    )
                }
            }
        }
        view.post(attempt)
    }

    private fun isCurrentRequest(view: View, version: Long): Boolean =
        synchronized(requestLock) { requestVersions[view] == version }

    internal fun applyImmediate(view: View, skipScreenshot: Boolean, logFailure: Boolean = true): Boolean {
        val failureReason = applyImmediateWithReason(view, skipScreenshot)
        if (failureReason != null && logFailure) {
            AppLog.w(TAG, "setSkipScreenshot($skipScreenshot) failed (fallback): $failureReason")
        }
        return failureReason == null
    }

    /** Returns `null` on success, or a short diagnostic reason on failure. */
    @SuppressLint("DiscouragedPrivateApi", "PrivateApi", "SoonBlockedPrivateApi", "BlockedPrivateApi")
    internal fun applyImmediateWithReason(
        view: View,
        skipScreenshot: Boolean,
        sdkInt: Int = Build.VERSION.SDK_INT
    ): String? {
        immediateApplier?.let { return it.invoke(view, skipScreenshot) }
        if (!isSupported(sdkInt)) return "Android 12+ required"
        initialize(sdkInt)
        return try {
            val getVri = View::class.java.getDeclaredMethod("getViewRootImpl")
            getVri.isAccessible = true
            val vri = getVri.invoke(view) ?: return "ViewRootImpl unavailable"

            val getSc = vri.javaClass.getMethod("getSurfaceControl")
            val sc = getSc.invoke(vri) as? SurfaceControl ?: return "SurfaceControl unavailable"
            if (!sc.isValid) return "SurfaceControl invalid"

            val txClass = Class.forName("android.view.SurfaceControl\$Transaction")
            val tx = txClass.getDeclaredConstructor().newInstance()
            val setSkipMethod = txClass.getMethod(
                "setSkipScreenshot",
                SurfaceControl::class.java,
                java.lang.Boolean.TYPE
            )
            try {
                setSkipMethod.invoke(tx, sc, skipScreenshot)
                val applyMethod = txClass.getMethod("apply")
                applyMethod.invoke(tx)
                null
            } finally {
                runCatching { txClass.getMethod("close").invoke(tx) }
            }
        } catch (e: Throwable) {
            val root = if (e is java.lang.reflect.InvocationTargetException && e.cause != null) e.cause!! else e
            "${root.javaClass.simpleName}: ${root.message ?: "unknown"}"
        }
    }
}
