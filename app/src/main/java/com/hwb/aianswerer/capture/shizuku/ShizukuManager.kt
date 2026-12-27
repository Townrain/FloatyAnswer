package com.hwb.aianswerer.capture.shizuku

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import com.hwb.aianswerer.utils.AppLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import rikka.shizuku.Shizuku
import java.util.concurrent.CopyOnWriteArrayList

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
 * Shizuku 状态检测、Binder 生命周期监听与权限申请统一入口。
 */
object ShizukuManager {
    const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
    private const val REQUEST_CODE_PERMISSION = 10086
    private const val TAG = "ShizukuMgr"

    private val _status = MutableStateFlow(ShizukuStatus.NOT_RUNNING)
    val status: StateFlow<ShizukuStatus> = _status.asStateFlow()

    private val pendingPermissionCallbacks = CopyOnWriteArrayList<(Boolean) -> Unit>()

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
        appContext?.let { refreshStatus(it) }
    }

    private val permissionResultListener =
        Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
            if (requestCode != REQUEST_CODE_PERMISSION) return@OnRequestPermissionResultListener
            val granted = grantResult == PackageManager.PERMISSION_GRANTED
            AppLog.i(TAG, "Shizuku permission result: granted=$granted")
            appContext?.let { refreshStatus(it) }
            val callbacks = ArrayList(pendingPermissionCallbacks)
            pendingPermissionCallbacks.clear()
            callbacks.forEach { cb ->
                runCatching { cb(granted) }
            }
        }

    fun init(context: Context) {
        appContext = context.applicationContext
        if (!listenersRegistered) {
            synchronized(this) {
                if (!listenersRegistered) {
                    runCatching {
                        Shizuku.addBinderReceivedListenerSticky(binderReceivedListener)
                        Shizuku.addBinderDeadListener(binderDeadListener)
                        Shizuku.addRequestPermissionResultListener(permissionResultListener)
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
        val binderAlive = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        if (!binderAlive) {
            return if (isShizukuInstalled(context)) {
                ShizukuStatus.NOT_RUNNING
            } else {
                ShizukuStatus.NOT_INSTALLED
            }
        }
        val preV11 = runCatching { Shizuku.isPreV11() }.getOrDefault(true)
        if (preV11) {
            return ShizukuStatus.UNSUPPORTED_VERSION
        }
        val granted = runCatching {
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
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
        return runCatching {
            if (Shizuku.shouldShowRequestPermissionRationale()) {
                AppLog.w(TAG, "Shizuku permission permanently denied; open Shizuku app to grant")
                onResult(false)
                false
            } else {
                pendingPermissionCallbacks.add(onResult)
                Shizuku.requestPermission(REQUEST_CODE_PERMISSION)
                true
            }
        }.getOrElse { e ->
            AppLog.e(TAG, "requestPermission failed", e)
            onResult(false)
            false
        }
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
