package com.hwb.aianswerer.overlay

import android.annotation.SuppressLint
import android.os.Build
import android.view.SurfaceControl
import android.view.View
import com.hwb.aianswerer.utils.AppLog
import org.lsposed.hiddenapibypass.HiddenApiBypass
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Android 12+ (API 31+) 悬浮窗防截屏/录屏隐藏辅助（Best-Effort）。
 *
 * 与 `FLAG_SECURE` 的本质区别：
 * - `FLAG_SECURE` 会在截屏/录屏里留下黑块，且自身截屏前需要临时撤除；
 * - `SurfaceControl.Transaction.setSkipScreenshot(sc, true)` 指示 SurfaceFlinger 在截屏/录屏合成时
 *   直接跳过该悬浮窗图层，露出底层页面画面（无黑块）。
 *
 * 工程防护：
 * - 仅收窄豁免 `Landroid/view/View;`、`Landroid/view/ViewRootImpl;`、`Landroid/view/SurfaceControl`，
 *   避免全局 `"L"` 放开隐藏 API；
 * - API < 31 或反射在部分定制 ROM 失效时，窗口仍由调用方设置的 FLAG_SECURE 保护。
 */
object AntiScreenshotHelper {
    private const val TAG = "AntiScreenshot"
    private val initialized = AtomicBoolean(false)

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
        view.post {
            applyImmediate(view, skipScreenshot)
        }
    }

    @SuppressLint("DiscouragedPrivateApi", "PrivateApi", "SoonBlockedPrivateApi", "BlockedPrivateApi")
    internal fun applyImmediate(view: View, skipScreenshot: Boolean): Boolean {
        return runCatching {
            val getVri = View::class.java.getDeclaredMethod("getViewRootImpl")
            getVri.isAccessible = true
            val vri = getVri.invoke(view) ?: return false

            val getSc = vri.javaClass.getMethod("getSurfaceControl")
            val sc = getSc.invoke(vri) as? SurfaceControl ?: return false
            if (!sc.isValid) return false

            val txClass = Class.forName("android.view.SurfaceControl\$Transaction")
            val tx = txClass.getDeclaredConstructor().newInstance()
            val setSkipMethod = txClass.getMethod(
                "setSkipScreenshot",
                SurfaceControl::class.java,
                java.lang.Boolean.TYPE
            )
            setSkipMethod.invoke(tx, sc, skipScreenshot)
            val applyMethod = txClass.getMethod("apply")
            applyMethod.invoke(tx)
            true
        }.onFailure { e ->
            AppLog.w(TAG, "setSkipScreenshot($skipScreenshot) failed (fallback): ${e.message}")
        }.getOrDefault(false)
    }
}
