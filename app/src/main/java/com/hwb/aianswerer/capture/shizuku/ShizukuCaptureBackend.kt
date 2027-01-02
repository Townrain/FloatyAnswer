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
import com.google.gson.JsonParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import rikka.shizuku.Shizuku
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ExecutorService
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadFactory
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Shizuku 截屏与读屏后端：
 * - 使用 [BuildConfig.APPLICATION_ID] 与 [BuildConfig.DEBUG] 构造 UserServiceArgs，完整兼容 `.debug` 构建；
 * - 协程 [Mutex] 保护绑定与截屏，防止录制/连点时并发重复 `bindUserService`；
 * - 通过 `SharedMemory` 读取 PNG（无 Binder 1MB 限制），并在 `finally` 中严格 unmap + close；
 * - 读屏同步 AIDL 调用隔离到专用单线程有界执行器（队列容量 1 + AbortPolicy），协程 withTimeout 只等待结果；
 *   超时立即返回 ERROR 并失效绑定；阻塞任务未真正结束前单飞槽位保持 busy，新请求立即返回忙，
 *   不排队堆积；
 * - 监听 Shizuku Binder 死亡自动清缓存，断连后下一次操作自动尝试重连或清晰报错。
 */
class ShizukuCaptureBackend(
    private val serviceTag: String = DEFAULT_USER_SERVICE_TAG,
    private val processNameSuffix: String = DEFAULT_PROCESS_NAME_SUFFIX,
    private val removeServiceOnRelease: Boolean = true
) : ScreenCaptureBackend, ShizukuScreenReader {

    class ProtectedScreenException(message: String) : IllegalStateException(message)

    internal val userServiceTag: String get() = serviceTag
    internal val userServiceProcessSuffix: String get() = processNameSuffix

    private val bindMutex = Mutex()
    private val captureMutex = Mutex()

    @Volatile
    private var remoteService: IShizukuCaptureService? = null

    @Volatile
    private var activeConnection: ServiceConnection? = null

    /** 读屏单飞：只由执行器任务开始/结束与超时解绑路径更新，防止并发重复调用。 */
    private val readBusy = AtomicBoolean(false)

    @Volatile
    private var released = false

    /**
     * 读屏专用有界执行器：单线程 + 容量 1 的队列 + AbortPolicy。
     * 即使旧同步 AIDL 调用仍卡在阻塞中，新任务最多排队 1 个，超过立即拒绝，
     * 绝不向无界队列堆积阻塞任务。
     */
    private val dumpExecutor: ExecutorService = ThreadPoolExecutor(
        1,
        1,
        0L,
        TimeUnit.MILLISECONDS,
        ArrayBlockingQueue<Runnable>(1),
        ThreadFactory { runnable ->
            Thread(runnable, "floaty-shizuku-dump").apply { isDaemon = true }
        },
        ThreadPoolExecutor.AbortPolicy()
    )

    /** 测试可注入：模拟 Shizuku 就绪、绑定/服务提供与变更通知。 */
    internal var readinessProvider: (() -> Boolean)? = null
    internal var serviceProvider: (suspend () -> IShizukuCaptureService)? = null
    internal var onBindingInvalidated: (() -> Unit)? = null
    internal var readTimeoutMs: Long = READ_TIMEOUT_MS

    /** 测试可注入：替换同步 AIDL dump 调用（默认真实 service.dumpScreenNodesJson）。 */
    internal var dumpCall: ((
        IShizukuCaptureService,
        String,
        Int,
        Int,
        Int,
        Int
    ) -> String)? = null

    private val userServiceArgs: Shizuku.UserServiceArgs by lazy {
        Shizuku.UserServiceArgs(
            ComponentName(BuildConfig.APPLICATION_ID, ShizukuCaptureUserService::class.java.name)
        )
            .daemon(false)
            .processNameSuffix(processNameSuffix)
            .tag(serviceTag)
            .debuggable(BuildConfig.DEBUG)
            .version(BuildConfig.VERSION_CODE)
    }

    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        AppLog.w(TAG, "Shizuku binder dead, invalidating cached user service")
        remoteService = null
        activeConnection = null
        readBusy.set(false)
    }

    init {
        runCatching { Shizuku.addBinderDeadListener(binderDeadListener) }
    }

    override val isReady: Boolean
        get() = runCatching { readinessProvider?.invoke() ?: computeReady() }.getOrDefault(false)

    private fun computeReady(): Boolean =
        Shizuku.pingBinder() &&
        !Shizuku.isPreV11() &&
        Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED

    /**
     * 预热 Shizuku UserService 绑定连接：
     * - 正常截屏前在隐藏悬浮窗与撤除保护之前完成冷绑定，缩短去保护空窗；
     * - 防截屏实测前预热临时通道，避免冷绑定占用 3 秒像素实测超时窗口。
     */
    suspend fun prepareService() = withContext(Dispatchers.IO) {
        captureMutex.withLock {
            if (released) {
                throw IllegalStateException("Shizuku 截屏后端已释放")
            }
            if (serviceProvider != null) {
                if (!isReady) throw IllegalStateException("Shizuku 未就绪")
            } else {
                ensureShizukuReady()
            }
            acquireService()
            Unit
        }
    }

    override suspend fun captureScreen(): Bitmap = withContext(Dispatchers.IO) {
        captureMutex.withLock {
            if (released) {
                throw IllegalStateException("Shizuku 截屏后端已释放")
            }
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
        if (released) {
            return@withContext ShizukuScreenReadResult(
                status = ScreenReadStatus.UNAVAILABLE,
                errorMessage = "Shizuku 读屏后端已释放"
            )
        }
        // 单飞非阻塞：如果上一次同步 dump 仍阻塞在执行器里（协程超时无法打断它），
        // 立即返回忙，而不是排队等同一卡死线程。
        if (!readBusy.compareAndSet(false, true)) {
            AppLog.w(TAG, "Shizuku readScreen rejected: previous blocking dump still in flight")
            return@withContext ShizukuScreenReadResult(
                status = ScreenReadStatus.UNAVAILABLE,
                errorMessage = "Shizuku 读屏正忙，请稍后重试"
            )
        }
        val left = cropRectPx?.takeIf { it.isValid }?.left ?: 0
        val top = cropRectPx?.takeIf { it.isValid }?.top ?: 0
        val right = cropRectPx?.takeIf { it.isValid }?.right ?: 0
        val bottom = cropRectPx?.takeIf { it.isValid }?.bottom ?: 0
        var handedOffToWorker = false
        try {
            val rawJson = withTimeout(readTimeoutMs) {
                val service = acquireService()
                awaitIsolatedDump(service, excludedPackage, left, top, right, bottom) {
                    handedOffToWorker = true
                }
            }
            parseScreenReadJson(rawJson)
        } catch (e: RemoteException) {
            if (!handedOffToWorker) readBusy.set(false)
            invalidateBinding()
            AppLog.w(TAG, "Shizuku readScreen RemoteException: ${e.message}")
            ShizukuScreenReadResult(
                status = ScreenReadStatus.UNAVAILABLE,
                errorMessage = "Shizuku 服务断开"
            )
        } catch (e: TimeoutCancellationException) {
            // 阻塞任务尚未真正结束前保持 readBusy=true；立即失效绑定，避免复用卡死服务。
            // 后续请求在旧任务结束前会快速返回“读屏正忙”，不会入队堆积。
            invalidateBinding()
            AppLog.w(TAG, "Shizuku readScreen timed out after ${readTimeoutMs}ms, binding invalidated")
            ShizukuScreenReadResult(
                status = ScreenReadStatus.ERROR,
                errorMessage = "Shizuku 读屏超时"
            )
        } catch (e: CancellationException) {
            if (!handedOffToWorker) readBusy.set(false)
            invalidateBinding()
            throw e
        } catch (e: Exception) {
            if (!handedOffToWorker) readBusy.set(false)
            AppLog.w(TAG, "Shizuku readScreen failed: ${e.message}")
            ShizukuScreenReadResult(
                status = ScreenReadStatus.ERROR,
                errorMessage = e.message ?: "读屏失败"
            )
        } finally {
            // handedOffToWorker=true 时，由执行器任务结束回调负责释放 readBusy；
            // 超时后 readBusy 保持 busy 直到阻塞任务真正退出，防止无限堆积。
            if (!handedOffToWorker) {
                readBusy.set(false)
            }
        }
    }

    override fun releaseAll() {
        released = true
        runCatching { Shizuku.removeBinderDeadListener(binderDeadListener) }
        invalidateBinding(removeRemote = removeServiceOnRelease)
        readBusy.set(false)
        runCatching { dumpExecutor.shutdownNow() }
        runCatching { dumpExecutor.awaitTermination(500L, TimeUnit.MILLISECONDS) }
    }

    // ── Isolated blocking dump ────────────────────────────────────────

    private suspend fun awaitIsolatedDump(
        service: IShizukuCaptureService,
        excludedPackage: String,
        left: Int,
        top: Int,
        right: Int,
        bottom: Int,
        onHandedOff: () -> Unit
    ): String {
        val result = CompletableDeferred<Result<String>>()
        try {
            dumpExecutor.execute {
                val outcome = try {
                    val raw = dumpCall?.invoke(service, excludedPackage, left, top, right, bottom)
                        ?: service.dumpScreenNodesJson(excludedPackage, left, top, right, bottom)
                    Result.success(raw)
                } catch (t: Throwable) {
                    Result.failure(t)
                }
                // 先释放单飞槽位再交付结果：阻塞调用已真正结束，后续顺序调用不应看到过期 busy。
                readBusy.set(false)
                result.complete(outcome)
            }
            onHandedOff()
        } catch (e: RejectedExecutionException) {
            readBusy.set(false)
            AppLog.w(TAG, "Shizuku dump executor saturated or closed, rejecting request")
            throw IllegalStateException("Shizuku 读屏执行器繁忙或已关闭", e)
        }
        return result.await().getOrThrow()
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

    private suspend fun acquireService(): IShizukuCaptureService {
        if (released) {
            throw IllegalStateException("Shizuku 截屏后端已释放")
        }
        serviceProvider?.let { return it.invoke() }
        return bindMutex.withLock {
            if (released) {
                throw IllegalStateException("Shizuku 截屏后端已释放")
            }
            remoteService?.takeIf { it.asBinder().isBinderAlive }?.let { return it }
            remoteService = null
            ensureShizukuReady()

            AppLog.i(TAG, "Binding ShizukuCaptureUserService...")
            try {
                withTimeout(BIND_TIMEOUT_MS) {
                    suspendCancellableCoroutine { continuation ->
                        val conn = object : ServiceConnection {
                            override fun onServiceConnected(name: ComponentName, service: IBinder) {
                                if (released) {
                                    AppLog.d(TAG, "ShizukuCaptureUserService connected after release; unbinding")
                                    runCatching { Shizuku.unbindUserService(userServiceArgs, this, removeServiceOnRelease) }
                                    if (continuation.isActive) {
                                        continuation.resumeWithException(IllegalStateException("Shizuku 截屏后端已释放"))
                                    }
                                    return
                                }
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
                            runCatching { Shizuku.unbindUserService(userServiceArgs, conn, false) }
                            if (continuation.isActive) continuation.resumeWithException(error)
                        }

                        continuation.invokeOnCancellation {
                            val removeOnCancel = removeServiceOnRelease &&
                                (released || serviceTag == PROBE_USER_SERVICE_TAG)
                            runCatching { Shizuku.unbindUserService(userServiceArgs, conn, removeOnCancel) }
                        }
                    }
                }
            } catch (e: TimeoutCancellationException) {
                throw IllegalStateException("连接 Shizuku 服务超时，请重启 Shizuku 后重试", e)
            }
        }
    }

    private fun invalidateBinding(removeRemote: Boolean = true) {
        remoteService = null
        val conn = activeConnection
        activeConnection = null
        if (conn != null) {
            runCatching { Shizuku.unbindUserService(userServiceArgs, conn, removeRemote) }
        }
        runCatching { onBindingInvalidated?.invoke() }
    }

    companion object {
        private const val TAG = "ShizukuBackend"
        internal const val DEFAULT_USER_SERVICE_TAG = "floaty_shizuku_capture"
        internal const val DEFAULT_PROCESS_NAME_SUFFIX = "shizuku_capture"
        internal const val PROBE_USER_SERVICE_TAG = "floaty_shizuku_probe"
        internal const val PROBE_PROCESS_NAME_SUFFIX = "shizuku_probe"
        internal const val BIND_TIMEOUT_MS = 8_000L
        internal const val READ_TIMEOUT_MS = 4_000L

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
                // 使用 Gson 解析，避免依赖 Android 框架 org.json（同时便于纯 JVM 单测）。
                val obj = JsonParser.parseString(raw).asJsonObject
                fun stringValue(key: String): String =
                    obj.get(key)?.takeIf { !it.isJsonNull }?.asString ?: ""
                fun booleanValue(key: String): Boolean =
                    obj.get(key)?.takeIf { !it.isJsonNull }?.asBoolean ?: false
                fun intValue(key: String): Int =
                    obj.get(key)?.takeIf { !it.isJsonNull }?.asInt ?: 0
                val status = when (stringValue("status").lowercase()) {
                    "ok" -> ScreenReadStatus.OK
                    "empty" -> ScreenReadStatus.EMPTY
                    "unavailable" -> ScreenReadStatus.UNAVAILABLE
                    else -> ScreenReadStatus.ERROR
                }
                ShizukuScreenReadResult(
                    status = status,
                    text = stringValue("text"),
                    hasContentImage = booleanValue("hasContentImage"),
                    imageReason = stringValue("imageReason"),
                    nodeCount = intValue("nodeCount"),
                    errorMessage = stringValue("error"),
                    textSelectionIncomplete = booleanValue("textSelectionIncomplete")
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
