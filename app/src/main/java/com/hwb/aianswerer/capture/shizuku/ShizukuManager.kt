package com.hwb.aianswerer.capture.shizuku

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import com.hwb.aianswerer.utils.AppLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import rikka.shizuku.Shizuku
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Shizuku 运行与授权状态。
 */
enum class ShizukuStatus {
    /** 设备未安装 Shizuku App */
    NOT_INSTALLED,
    /** 已安装但 Shizuku 服务未启动（无线调试/ADB 未激活） */
    NOT_RUNNING,
    /** Shizuku 版本过低（< v11，不支持 UserService） */
    UNSUPPORTED_VERSION,
    /** Shizuku 已运行但尚未对本应用授权 */
    PERMISSION_REQUIRED,
    /** Shizuku 已运行且已授权，可立即使用 */
    READY
}

/**
 * Shizuku 平台调用门面：把静态 `rikka.shizuku.Shizuku` API 收拢为可注入接口，
 * 便于无设备/无 Robolectric 的纯 JVM 单元测试覆盖权限请求与 binder 生命周期边界。
 */
internal interface ShizukuFacade {
    fun pingBinder(): Boolean
    fun isPreV11(): Boolean
    fun checkSelfPermission(): Int
    fun shouldShowRequestPermissionRationale(): Boolean
    fun requestPermission(requestCode: Int)
    fun addBinderReceivedListenerSticky(listener: Shizuku.OnBinderReceivedListener)
    fun addBinderDeadListener(listener: Shizuku.OnBinderDeadListener)
    fun addRequestPermissionResultListener(listener: Shizuku.OnRequestPermissionResultListener)
    fun removeRequestPermissionResultListener(listener: Shizuku.OnRequestPermissionResultListener)
    fun removeBinderDeadListener(listener: Shizuku.OnBinderDeadListener)
}

internal object RealShizukuFacade : ShizukuFacade {
    override fun pingBinder(): Boolean = Shizuku.pingBinder()
    override fun isPreV11(): Boolean = Shizuku.isPreV11()
    override fun checkSelfPermission(): Int = Shizuku.checkSelfPermission()
    override fun shouldShowRequestPermissionRationale(): Boolean = Shizuku.shouldShowRequestPermissionRationale()
    override fun requestPermission(requestCode: Int) {
        Shizuku.requestPermission(requestCode)
    }
    override fun addBinderReceivedListenerSticky(listener: Shizuku.OnBinderReceivedListener) {
        Shizuku.addBinderReceivedListenerSticky(listener)
    }
    override fun addBinderDeadListener(listener: Shizuku.OnBinderDeadListener) {
        Shizuku.addBinderDeadListener(listener)
    }
    override fun addRequestPermissionResultListener(listener: Shizuku.OnRequestPermissionResultListener) {
        Shizuku.addRequestPermissionResultListener(listener)
    }
    override fun removeRequestPermissionResultListener(listener: Shizuku.OnRequestPermissionResultListener) {
        Shizuku.removeRequestPermissionResultListener(listener)
    }
    override fun removeBinderDeadListener(listener: Shizuku.OnBinderDeadListener) {
        Shizuku.removeBinderDeadListener(listener)
    }
}

/**
 * Shizuku 状态检测、Binder 生命周期监听与权限申请统一入口。
 */
object ShizukuManager {
    const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
    private const val REQUEST_CODE_PERMISSION = 10086
    private const val TAG = "ShizukuMgr"

    private val _status = MutableStateFlow(ShizukuStatus.NOT_RUNNING)
    val status: StateFlow<ShizukuStatus> = _status.asStateFlow()

    /** 测试可替换门面；默认走真实 Shizuku API。 */
    internal var facade: ShizukuFacade = RealShizukuFacade

    /** 当前在途权限请求的等待者；同一时间只允许一次请求，避免旧回调被后续授权误触发。 */
    private val pendingLock = Any()
    private var pendingCallback: OnceCallback? = null

    /** 一次性回调包装：保证每个请求的 onResult 最多执行一次。 */
    private class OnceCallback(private val delegate: (Boolean) -> Unit) {
        private val delivered = AtomicBoolean(false)
        fun deliver(granted: Boolean) {
            if (!delivered.compareAndSet(false, true)) return
            runCatching { delegate(granted) }
        }
    }

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var listenersRegistered = false

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener {
        AppLog.i(TAG, "Shizuku binder received")
        appContext?.let { refreshStatus(it) }
    }

    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        AppLog.w(TAG, "Shizuku binder dead")
        // binder 死亡意味着旧授权会话结束：清理尚未完成的 pending，避免旧回调在后续授权时被误触发。
        drainPending(granted = false)
        appContext?.let { refreshStatus(it) }
    }

    private val permissionResultListener =
        Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
            if (requestCode != REQUEST_CODE_PERMISSION) return@OnRequestPermissionResultListener
            val granted = grantResult == PackageManager.PERMISSION_GRANTED
            AppLog.i(TAG, "Shizuku permission result: granted=$granted")
            appContext?.let { refreshStatus(it) }
            drainPending(granted)
        }

    fun init(context: Context) {
        appContext = context.applicationContext
        if (!listenersRegistered) {
            synchronized(this) {
                if (!listenersRegistered) {
                    runCatching {
                        facade.addBinderReceivedListenerSticky(binderReceivedListener)
                        facade.addBinderDeadListener(binderDeadListener)
                        facade.addRequestPermissionResultListener(permissionResultListener)
                        listenersRegistered = true
                    }.onFailure { e ->
                        AppLog.w(TAG, "Failed to register Shizuku listeners: ${e.message}")
                    }
                }
            }
        }
        refreshStatus(context)
    }

    fun isShizukuInstalled(context: Context): Boolean {
        return runCatching {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(SHIZUKU_PACKAGE, 0)
            true
        }.getOrDefault(false)
    }

    fun getStatus(context: Context): ShizukuStatus {
        val binderAlive = runCatching { facade.pingBinder() }.getOrDefault(false)
        if (!binderAlive) {
            return if (isShizukuInstalled(context)) {
                ShizukuStatus.NOT_RUNNING
            } else {
                ShizukuStatus.NOT_INSTALLED
            }
        }
        val preV11 = runCatching { facade.isPreV11() }.getOrDefault(true)
        if (preV11) {
            return ShizukuStatus.UNSUPPORTED_VERSION
        }
        val granted = runCatching {
            facade.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)
        return if (granted) ShizukuStatus.READY else ShizukuStatus.PERMISSION_REQUIRED
    }

    fun refreshStatus(context: Context): ShizukuStatus {
        val current = getStatus(context)
        _status.value = current
        return current
    }

    /**
     * 发起 Shizuku 运行时权限申请。
     *
     * 约束：
     * - 一次请求最多触发一次 `onResult`（成功/拒绝/异常/取消/重复结果均保证幂等）；
     * - `requestPermission` 抛异常时移除已登记的 pending 并回调 false，不残留旧回调；
     * - 并发请求时若已有 pending，则先以 false 结束旧回调并替换，避免旧回调被后续授权触发；
     * - binder dead 时清理 pending 并回调 false；
     * - 未发起请求（已就绪/不可用/永久拒绝）直接同步回调，不加入 pending。
     *
     * @return 是否成功发起请求（或已拥有权限直接回调 true）
     */
    fun requestPermission(context: Context, onResult: (Boolean) -> Unit): Boolean {
        init(context)
        val current = refreshStatus(context)
        if (current == ShizukuStatus.READY) {
            onResult(true)
            return true
        }
        if (current != ShizukuStatus.PERMISSION_REQUIRED) {
            onResult(false)
            return false
        }
        val callback = OnceCallback(onResult)
        return runCatching {
            if (facade.shouldShowRequestPermissionRationale()) {
                AppLog.w(TAG, "Shizuku permission permanently denied; open Shizuku app to grant")
                callback.deliver(false)
                false
            } else {
                // 先替换并结束旧 pending，再登记新回调，保证旧回调不会搭后续授权结果的便车。
                replacePending(callback)
                try {
                    facade.requestPermission(REQUEST_CODE_PERMISSION)
                    true
                } catch (t: Throwable) {
                    clearPendingIfSame(callback)
                    callback.deliver(false)
                    throw t
                }
            }
        }.getOrElse { e ->
            AppLog.e(TAG, "requestPermission failed", e)
            // 防御性兜底：即使 remove 后回调已在上面投递，OnceCallback 仍保证只触发一次。
            clearPendingIfSame(callback)
            callback.deliver(false)
            false
        }
    }

    /** 仅测试可用：重置单例内部状态，避免测试间互相污染。 */
    internal fun resetForTest(facade: ShizukuFacade = RealShizukuFacade) {
        this.facade = facade
        synchronized(pendingLock) {
            pendingCallback = null
        }
        listenersRegistered = false
        appContext = null
        _status.value = ShizukuStatus.NOT_RUNNING
    }

    /** 供测试直接触发现有 listener（真实链路中由 Shizuku 回调）。 */
    internal fun onPermissionResultForTest(requestCode: Int, grantResult: Int) {
        permissionResultListener.onRequestPermissionResult(requestCode, grantResult)
    }

    internal fun onBinderDeadForTest() {
        binderDeadListener.onBinderDead()
    }

    private fun replacePending(callback: OnceCallback) {
        val previous: OnceCallback?
        synchronized(pendingLock) {
            previous = pendingCallback
            pendingCallback = callback
        }
        previous?.deliver(false)
    }

    private fun clearPendingIfSame(callback: OnceCallback) {
        synchronized(pendingLock) {
            if (pendingCallback === callback) {
                pendingCallback = null
            }
        }
    }

    private fun drainPending(granted: Boolean) {
        val callback: OnceCallback?
        synchronized(pendingLock) {
            callback = pendingCallback
            pendingCallback = null
        }
        callback?.deliver(granted)
    }

    /**
     * 尝试拉起 Shizuku 主界面，方便用户启动无线调试服务或手动授权。
     */
    fun openShizukuApp(context: Context): Boolean {
        return runCatching {
            val intent = context.packageManager.getLaunchIntentForPackage(SHIZUKU_PACKAGE)
                ?: return false
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }
}
