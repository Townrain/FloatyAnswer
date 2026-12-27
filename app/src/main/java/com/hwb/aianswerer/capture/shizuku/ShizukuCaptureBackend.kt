package com.hwb.aianswerer.capture.shizuku

import android.content.ComponentName
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.os.IBinder
import android.os.RemoteException
import android.os.SharedMemory
import com.hwb.aianswerer.BuildConfig
import com.hwb.aianswerer.capture.ScreenCaptureBackend
import com.hwb.aianswerer.capture.ScreenCropPixels
import com.hwb.aianswerer.capture.ScreenReadStatus
import com.hwb.aianswerer.capture.ShizukuScreenReadResult
import com.hwb.aianswerer.capture.ShizukuScreenReader
import com.hwb.aianswerer.utils.AppLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import rikka.shizuku.Shizuku
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Shizuku 截屏与读屏后端：
 * - 使用 [BuildConfig.APPLICATION_ID] 与 [BuildConfig.DEBUG] 构造 UserServiceArgs，完整兼容 `.debug` 构建；
 * - 协程 [Mutex] 保护绑定与截屏，防止录制/连点时并发重复 `bindUserService`；
 * - 通过 `SharedMemory` 读取 PNG（无 Binder 1MB 限制），并在 `finally` 中严格 unmap + close；
 * - 监听 Shizuku Binder 死亡自动清缓存，断连后下一次操作自动尝试重连或清晰报错。
 */
class ShizukuCaptureBackend : ScreenCaptureBackend, ShizukuScreenReader {

    class ProtectedScreenException(message: String) : IllegalStateException(message)

    private val bindMutex = Mutex()
    private val captureMutex = Mutex()

    @Volatile
    private var remoteService: IShizukuCaptureService? = null

    @Volatile
    private var activeConnection: ServiceConnection? = null

    private val userServiceArgs: Shizuku.UserServiceArgs by lazy {
        Shizuku.UserServiceArgs(
            ComponentName(BuildConfig.APPLICATION_ID, ShizukuCaptureUserService::class.java.name)
        )
            .daemon(false)
            .processNameSuffix("shizuku_capture")
            .tag("floaty_shizuku_capture")
            .debuggable(BuildConfig.DEBUG)
            .version(BuildConfig.VERSION_CODE)
    }

    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        AppLog.w(TAG, "Shizuku binder dead, invalidating cached user service")
        remoteService = null
        activeConnection = null
    }

    init {
        runCatching { Shizuku.addBinderDeadListener(binderDeadListener) }
    }

    override val isReady: Boolean
        get() = runCatching {
            Shizuku.pingBinder() &&
                !Shizuku.isPreV11() &&
                Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)

    override suspend fun captureScreen(): Bitmap = withContext(Dispatchers.IO) {
        captureMutex.withLock {
            ensureShizukuReady()
            val startMs = System.currentTimeMillis()
            val shm: SharedMemory = try {
                val service = acquireService()
                service.captureScreenPng()
                    ?: throw IllegalStateException("Shizuku 截屏返回空数据")
            } catch (e: RemoteException) {
                invalidateBinding()
                throw IllegalStateException("Shizuku 服务连接中断，请检查 Shizuku 运行状态", e)
            }

            val pngBytes = try {
                readBytesFromSharedMemory(shm)
            } finally {
                runCatching { shm.close() }
            }

            if (pngBytes.isEmpty()) {
                throw ProtectedScreenException("受保护界面或系统限制，截屏返回空数据")
            }

            val bitmap = BitmapFactory.decodeByteArray(pngBytes, 0, pngBytes.size)
                ?: throw IllegalStateException("无法解码 Shizuku 截屏 PNG 数据")

            if (isLikelyProtectedBlackFrame(bitmap)) {
                bitmap.recycle()
                throw ProtectedScreenException("当前页面受系统安全限制（FLAG_SECURE），Shizuku 截屏被拦截为纯黑画面")
            }

            AppLog.d(
                TAG,
                "Shizuku captureScreen ok: ${bitmap.width}x${bitmap.height}, ${pngBytes.size}B in ${System.currentTimeMillis() - startMs}ms"
            )
            bitmap
        }
    }

    override suspend fun readScreen(
        excludedPackage: String,
        cropRectPx: ScreenCropPixels?
    ): ShizukuScreenReadResult = withContext(Dispatchers.IO) {
        if (!isReady) {
            return@withContext ShizukuScreenReadResult(
                status = ScreenReadStatus.UNAVAILABLE,
                errorMessage = "Shizuku 未就绪"
            )
        }
        try {
            val rawJson = withTimeout(READ_TIMEOUT_MS) {
                val service = acquireService()
                val left = cropRectPx?.takeIf { it.isValid }?.left ?: 0
                val top = cropRectPx?.takeIf { it.isValid }?.top ?: 0
                val right = cropRectPx?.takeIf { it.isValid }?.right ?: 0
                val bottom = cropRectPx?.takeIf { it.isValid }?.bottom ?: 0
                service.dumpScreenNodesJson(excludedPackage, left, top, right, bottom)
            }
            parseScreenReadJson(rawJson)
        } catch (e: RemoteException) {
            invalidateBinding()
            AppLog.w(TAG, "Shizuku readScreen RemoteException: ${e.message}")
            ShizukuScreenReadResult(
                status = ScreenReadStatus.UNAVAILABLE,
                errorMessage = "Shizuku 服务断开"
            )
        } catch (e: TimeoutCancellationException) {
            AppLog.w(TAG, "Shizuku readScreen timed out after ${READ_TIMEOUT_MS}ms")
            ShizukuScreenReadResult(
                status = ScreenReadStatus.ERROR,
                errorMessage = "Shizuku 读屏超时"
            )
        } catch (e: Exception) {
            AppLog.w(TAG, "Shizuku readScreen failed: ${e.message}")
            ShizukuScreenReadResult(
                status = ScreenReadStatus.ERROR,
                errorMessage = e.message ?: "读屏失败"
            )
        }
    }

    override fun releaseAll() {
        runCatching { Shizuku.removeBinderDeadListener(binderDeadListener) }
        invalidateBinding()
    }

    // ── Binding management ────────────────────────────────────────────

    private fun ensureShizukuReady() {
        val pingOk = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        if (!pingOk) {
            invalidateBinding()
            throw IllegalStateException("Shizuku 未运行，请先启动 Shizuku 或切回默认模式")
        }
        if (runCatching { Shizuku.isPreV11() }.getOrDefault(true)) {
            throw IllegalStateException("Shizuku 版本过低，请更新 Shizuku 至 v11 及以上")
        }
        val granted = runCatching {
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)
        if (!granted) {
            invalidateBinding()
            throw IllegalStateException("Shizuku 尚未授权，请在主页授权后重试")
        }
    }

    private suspend fun acquireService(): IShizukuCaptureService = bindMutex.withLock {
        remoteService?.takeIf { it.asBinder().isBinderAlive }?.let { return it }
        remoteService = null
        ensureShizukuReady()

        AppLog.i(TAG, "Binding ShizukuCaptureUserService...")
        try {
            withTimeout(BIND_TIMEOUT_MS) {
                suspendCancellableCoroutine { continuation ->
                    val conn = object : ServiceConnection {
                        override fun onServiceConnected(name: ComponentName, service: IBinder) {
                            AppLog.i(TAG, "ShizukuCaptureUserService connected: $name")
                            val remote = IShizukuCaptureService.Stub.asInterface(service)
                            remoteService = remote
                            activeConnection = this
                            if (continuation.isActive) {
                                continuation.resume(remote)
                            }
                        }

                        override fun onServiceDisconnected(name: ComponentName) {
                            AppLog.w(TAG, "ShizukuCaptureUserService disconnected: $name")
                            remoteService = null
                            if (activeConnection === this) activeConnection = null
                        }
                    }

                    runCatching {
                        Shizuku.bindUserService(userServiceArgs, conn)
                    }.onFailure { error ->
                        if (continuation.isActive) continuation.resumeWithException(error)
                    }

                    continuation.invokeOnCancellation {
                        runCatching { Shizuku.unbindUserService(userServiceArgs, conn, false) }
                    }
                }
            }
        } catch (e: TimeoutCancellationException) {
            throw IllegalStateException("连接 Shizuku 服务超时，请重启 Shizuku 后重试", e)
        }
    }

    private fun invalidateBinding() {
        remoteService = null
        val conn = activeConnection
        activeConnection = null
        if (conn != null) {
            runCatching { Shizuku.unbindUserService(userServiceArgs, conn, true) }
        }
    }

    companion object {
        private const val TAG = "ShizukuBackend"
        private const val BIND_TIMEOUT_MS = 8_000L
        private const val READ_TIMEOUT_MS = 4_000L

        internal fun readBytesFromSharedMemory(shm: SharedMemory): ByteArray {
            val size = shm.size
            if (size <= 0) return ByteArray(0)
            val buffer = shm.mapReadOnly()
            return try {
                val bytes = ByteArray(size)
                buffer.get(bytes)
                bytes
            } finally {
                SharedMemory.unmap(buffer)
            }
        }

        internal fun parseScreenReadJson(raw: String?): ShizukuScreenReadResult {
            if (raw.isNullOrBlank()) {
                return ShizukuScreenReadResult(status = ScreenReadStatus.EMPTY)
            }
            return runCatching {
                val obj = JSONObject(raw)
                val status = when (obj.optString("status").lowercase()) {
                    "ok" -> ScreenReadStatus.OK
                    "empty" -> ScreenReadStatus.EMPTY
                    "unavailable" -> ScreenReadStatus.UNAVAILABLE
                    else -> ScreenReadStatus.ERROR
                }
                ShizukuScreenReadResult(
                    status = status,
                    text = obj.optString("text", ""),
                    hasContentImage = obj.optBoolean("hasContentImage", false),
                    imageReason = obj.optString("imageReason", ""),
                    nodeCount = obj.optInt("nodeCount", 0),
                    errorMessage = obj.optString("error", "")
                )
            }.getOrElse { e ->
                ShizukuScreenReadResult(
                    status = ScreenReadStatus.ERROR,
                    errorMessage = "解析读屏结果失败: ${e.message}"
                )
            }
        }

        /**
         * 极速网格采样检测 `FLAG_SECURE` 导致的全黑截屏（12×12 采样点全部为纯 #000000 才判定）。
         * 正常深色模式界面必然包含状态栏/文字/边框等非纯黑像素，不会误判。
         */
        internal fun isLikelyProtectedBlackFrame(bitmap: Bitmap): Boolean {
            val w = bitmap.width
            val h = bitmap.height
            if (w <= 0 || h <= 0) return true
            val cols = 12
            val rows = 12
            for (r in 0 until rows) {
                val y = ((r + 0.5f) * h / rows).toInt().coerceIn(0, h - 1)
                for (c in 0 until cols) {
                    val x = ((c + 0.5f) * w / cols).toInt().coerceIn(0, w - 1)
                    val pixel = bitmap.getPixel(x, y)
                    if (Color.red(pixel) != 0 || Color.green(pixel) != 0 || Color.blue(pixel) != 0) {
                        return false
                    }
                }
            }
            return true
        }
    }
}
