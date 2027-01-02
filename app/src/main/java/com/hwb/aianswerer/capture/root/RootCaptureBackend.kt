package com.hwb.aianswerer.capture.root

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.os.Build
import android.os.Process
import com.hwb.aianswerer.R
import com.hwb.aianswerer.capture.ScreenCaptureBackend
import com.hwb.aianswerer.utils.AppLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.InputStream
import java.util.UUID
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Root 静默截屏后端：
 * - 按需以 root 拉起受控 `app_process`（不脱离托管），使用每次启动随机生成的 abstract socket 与对端 UID 校验通信；
 * - 支持 `prepareServer()` 在隐藏悬浮窗之前完成冷启动预热，避免隐身窗口长时间消失或失去保护；
 * - 协程 [Mutex] 串行化访问，并在协程取消时立刻关闭当前 socket 以中断阻塞读写；
 * - `releaseAll()` 永不阻塞调用线程（避免 `Service.onDestroy()` 触发主线程 ANR），后台发送 STOP 并销毁子进程。
 */
class RootCaptureBackend(
    private val context: Context,
    private val sdkIntProvider: () -> Int = { Build.VERSION.SDK_INT },
    private val revokeGrantOnRelease: Boolean = true,
    private val includeSystemOverlays: Boolean = false
) : ScreenCaptureBackend {

    class ProtectedScreenException(message: String) : IllegalStateException(message)

    /** 服务端协议级错误（连接本身仍然完好，可继续复用会话）。 */
    private class ProtocolErrorException(message: String) : IllegalStateException(message)

    internal interface SessionTransport {
        val isConnected: Boolean
        val input: DataInputStream
        val output: DataOutputStream
        fun setSoTimeout(timeoutMs: Int)
        fun close()
    }

    private class LocalSocketTransport(private val socket: LocalSocket) : SessionTransport {
        override val isConnected: Boolean get() = socket.isConnected
        override val input: DataInputStream = DataInputStream(socket.inputStream)
        override val output: DataOutputStream = DataOutputStream(socket.outputStream)
        override fun setSoTimeout(timeoutMs: Int) { socket.soTimeout = timeoutMs }
        override fun close() { socket.close() }
    }

    private class ActiveSession(
        val transport: SessionTransport,
        val process: java.lang.Process?
    ) {
        val inFlight = AtomicBoolean(false)
        val closeScheduled = AtomicBoolean(false)
    }

    private val captureMutex = Mutex()
    private val stateLock = Any()
    // 服务只能使用和撤销启动时取得的授权，旧服务的迟到清理不影响后续授权。
    private val grant = RootCaptureAccess.currentGrant()
    private val hasCurrentGrant: Boolean
        get() = grant != null && grant == RootCaptureAccess.currentGrant()

    @Volatile
    private var released = false

    @Volatile
    private var activeSession: ActiveSession? = null

    /** 测试可注入：替换底层连接建立/帧采集（默认使用真实 su + LocalSocket）。 */
    internal var sessionOpener: (() -> ActiveSessionHandle)? = null

    /** 测试可注入：保留协议帧读写逻辑，仅替换底层流传输。 */
    internal var transportOpener: (() -> SessionTransport)? = null

    internal interface ActiveSessionHandle {
        val isConnected: Boolean
        fun capturePngBytes(): ByteArray
        fun stopAndClose()
        fun closeNow()
    }

    @Volatile
    private var testSession: ActiveSessionHandle? = null

    override val isReady: Boolean
        get() = !released && sdkIntProvider() >= Build.VERSION_CODES.S && hasCurrentGrant

    /**
     * 预热 Root `app_process` 并在隐藏悬浮窗前完成连接建立，
     * 避免冷启动 `su` 耗时期间悬浮窗长时间处于透明且撤除保护的状态。
     */
    suspend fun prepareServer() = withContext(Dispatchers.IO) {
        captureMutex.withLock {
            ensurePreconditions()
            ensureSessionReadyLocked()
        }
    }

    override suspend fun captureScreen(): Bitmap = withContext(Dispatchers.IO) {
        captureMutex.withLock {
            ensurePreconditions()
            ensureSessionReadyLocked()
            currentCoroutineContext().ensureActive()
            ensurePreconditions()
            val pngBytes = requestPngBytesCancellable()
            currentCoroutineContext().ensureActive()
            ensurePreconditions()
            decodeAndValidateFrame(pngBytes)
        }
    }

    override fun releaseAll() {
        val sessionToStop: ActiveSession?
        val testHandleToStop: ActiveSessionHandle?
        synchronized(stateLock) {
            released = true
            sessionToStop = activeSession
            activeSession = null
            testHandleToStop = testSession
            testSession = null
        }
        if (revokeGrantOnRelease) {
            RootCaptureAccess.invalidateGrant(grant)
        }
        if (sessionToStop == null && testHandleToStop == null) return
        cleanupExecutor.execute {
            runCatching { testHandleToStop?.stopAndClose() }
            sessionToStop?.let { stopOrForceCloseSession(it) }
        }
    }

    private fun ensurePreconditions() {
        if (released) {
            throw IllegalStateException(str(R.string.root_capture_released, "Root 截屏服务已停止"))
        }
        if (sdkIntProvider() < Build.VERSION_CODES.S) {
            throw IllegalStateException(str(R.string.root_requires_android_12, "Root 静默截屏需要 Android 12 或更高版本"))
        }
        if (!hasCurrentGrant) {
            throw IllegalStateException(str(R.string.root_capture_not_authorized, "Root 尚未授权，请返回主页重新启动答题模式"))
        }
    }

    private suspend fun ensureSessionReadyLocked() {
        currentCoroutineContext().ensureActive()
        val opener = sessionOpener
        if (opener != null) {
            val existing = synchronized(stateLock) { testSession }
            if (existing?.isConnected == true) return
            val opened = opener.invoke()
            try {
                currentCoroutineContext().ensureActive()
                synchronized(stateLock) {
                    ensurePreconditions()
                    testSession = opened
                }
            } catch (e: Exception) {
                runCatching { opened.stopAndClose() }
                throw e
            }
            return
        }

        val existing = synchronized(stateLock) { activeSession }
        if (existing != null && existing.transport.isConnected && existing.process?.isAlive != false) {
            return
        }
        detachAndCloseCurrentSession()

        val customTransport = transportOpener
        if (customTransport != null) {
            val opened = customTransport.invoke()
            try {
                currentCoroutineContext().ensureActive()
                val session = ActiveSession(opened, null)
                synchronized(stateLock) {
                    ensurePreconditions()
                    activeSession = session
                }
            } catch (t: Throwable) {
                runCatching { opened.close() }
                throw t
            }
            return
        }

        val socketName = "display_svc_" + UUID.randomUUID().toString().replace("-", "")
        val apk = context.applicationInfo.sourceDir
        val uid = Process.myUid()
        val command = "export CLASSPATH=${quote(apk)}; exec /system/bin/app_process /system/bin " +
            "--nice-name=display-capture-svc ${RootCaptureMain::class.java.name} " +
            "serve ${quote(socketName)} $uid"

        val process = try {
            ProcessBuilder("su", "-c", command).redirectErrorStream(true).start()
        } catch (e: Exception) {
            if (revokeGrantOnRelease) RootCaptureAccess.invalidateGrant(grant)
            throw IllegalStateException(
                str(R.string.root_capture_launch_failed, "无法启动 Root 截屏服务") +
                    e.message?.takeIf { it.isNotBlank() }?.let { "：$it" }.orEmpty(),
                e
            )
        }

        val outputBuffer = BoundedOutputCollector(process.inputStream, MAX_DIAGNOSTIC_CHARS)
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(SERVER_READY_TIMEOUT_SEC)
        try {
            while (System.nanoTime() < deadline) {
                currentCoroutineContext().ensureActive()
                ensurePreconditions()
                if (!process.isAlive) {
                    val exitCode = runCatching { process.exitValue() }.getOrDefault(-1)
                    if (exitCode != 0 && revokeGrantOnRelease) RootCaptureAccess.invalidateGrant(grant)
                    val detail = outputBuffer.snapshot()
                    throw IllegalStateException(
                        str(R.string.root_capture_launch_failed, "无法启动 Root 截屏服务") +
                            if (detail.isNotBlank()) "：$detail" else " (exit=$exitCode)"
                    )
                }

                var readySession: ActiveSession? = null
                val candidate = LocalSocket()
                try {
                    // Android AOSP LocalSocket.connect(address, timeout) throws UnsupportedOperationException;
                    // always use the single-arg connect(address) overload.
                    candidate.connect(LocalSocketAddress(socketName, LocalSocketAddress.Namespace.ABSTRACT))
                    candidate.soTimeout = 2_000
                    val transport = LocalSocketTransport(candidate)
                    if (transport.input.readUTF() == "READY") {
                        transport.setSoTimeout(SOCKET_READ_TIMEOUT_MS)
                        readySession = ActiveSession(transport, process)
                    } else {
                        runCatching { candidate.close() }
                    }
                } catch (e: CancellationException) {
                    runCatching { candidate.close() }
                    throw e
                } catch (_: Exception) {
                    runCatching { candidate.close() }
                }
                if (readySession != null) {
                    try {
                        currentCoroutineContext().ensureActive()
                        synchronized(stateLock) {
                            ensurePreconditions()
                            activeSession = readySession
                        }
                    } catch (t: Throwable) {
                        runCatching { readySession.transport.close() }
                        throw t
                    }
                    AppLog.i(TAG, "Root capture server ready")
                    return
                }
                delay(40)
            }
            val detail = outputBuffer.snapshot()
            throw IllegalStateException(
                str(R.string.root_capture_not_ready, "Root 截屏服务未就绪，请检查系统 Root 管理器授权") +
                    detail.takeIf { it.isNotBlank() }?.let { "：$it" }.orEmpty()
            )
        } catch (t: Throwable) {
            runCatching { process.destroyForcibly() }
            throw t
        }
    }

    private suspend fun requestPngBytesCancellable(): ByteArray =
        suspendCancellableCoroutine { cont ->
            val testHandle: ActiveSessionHandle?
            val session: ActiveSession?
            synchronized(stateLock) {
                testHandle = testSession
                session = activeSession?.also { it.inFlight.set(true) }
            }
            if (testHandle == null && session == null) {
                cont.resumeWith(Result.failure(IllegalStateException(str(R.string.root_capture_disconnected, "Root 截屏服务已断开"))))
                return@suspendCancellableCoroutine
            }

            cont.invokeOnCancellation {
                // 立刻关闭当前 socket 以解除底层阻塞 read，防止协程取消后线程长期卡死
                if (testHandle != null) {
                    synchronized(stateLock) { if (testSession === testHandle) testSession = null }
                    runCatching { testHandle.closeNow() }
                }
                if (session != null) {
                    synchronized(stateLock) { if (activeSession === session) activeSession = null }
                    scheduleForceClose(session)
                }
            }

            ioExecutor.execute {
                if (!cont.isActive) {
                    session?.inFlight?.set(false)
                    return@execute
                }
                val outcome = runCatching {
                    try {
                        ensurePreconditions()
                        if (testHandle != null) {
                            try {
                                testHandle.capturePngBytes()
                            } catch (error: Exception) {
                                synchronized(stateLock) { if (testSession === testHandle) testSession = null }
                                runCatching { testHandle.closeNow() }
                                throw error
                            }
                        } else {
                            val active = session!!
                            try {
                                active.transport.output.writeUTF(
                                    if (includeSystemOverlays) "CAPTURE_WITH_OVERLAYS" else "CAPTURE"
                                )
                                active.transport.output.flush()
                                val status = active.transport.input.readUTF()
                                if (status != "OK") {
                                    val reason = status.removePrefix("ERROR:")
                                    throw ProtocolErrorException(
                                        str(R.string.root_capture_failed_reason, "Root 截屏失败：%1\$s", reason)
                                    )
                                }
                                val length = active.transport.input.readInt()
                                if (length !in 1..MAX_FRAME_BYTES) {
                                    throw IllegalStateException(str(R.string.root_capture_invalid_frame, "Root 截屏返回了无效图像"))
                                }
                                val bytes = ByteArray(length)
                                active.transport.input.readFully(bytes)
                                bytes
                            } catch (error: ProtocolErrorException) {
                                // 服务端协议内报错（如锁屏/息屏）后仍保持健康循环，保留会话复用。
                                throw error
                            } catch (error: Exception) {
                                synchronized(stateLock) { if (activeSession === active) activeSession = null }
                                scheduleForceClose(active)
                                throw error
                            }
                        }
                    } finally {
                        session?.inFlight?.set(false)
                    }
                }
                if (cont.isActive) {
                    cont.resumeWith(outcome)
                }
            }
        }

    private fun decodeAndValidateFrame(bytes: ByteArray): Bitmap {
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            ?: throw IllegalStateException(str(R.string.root_capture_decode_failed, "无法解码 Root 截屏图像"))
        if (isLikelyProtectedBlackFrame(bitmap)) {
            bitmap.recycle()
            throw ProtectedScreenException(
                str(
                    R.string.root_capture_protected_screen,
                    "当前页面受系统安全限制（FLAG_SECURE），Root 截屏返回纯黑画面"
                )
            )
        }
        return bitmap
    }

    private fun detachAndCloseCurrentSession() {
        val old = synchronized(stateLock) {
            val prev = activeSession
            activeSession = null
            prev
        }
        if (old != null) {
            cleanupExecutor.execute { stopOrForceCloseSession(old) }
        }
    }

    /** 仅在无在途采集时发送 STOP 优雅停机；若存在在途读写，直接关 socket 避免并发读写流。 */
    private fun stopOrForceCloseSession(session: ActiveSession) {
        if (!session.closeScheduled.compareAndSet(false, true)) return
        if (session.inFlight.compareAndSet(false, true)) {
            runCatching {
                session.transport.setSoTimeout(STOP_ACK_TIMEOUT_MS)
                session.transport.output.writeUTF("STOP")
                session.transport.output.flush()
                session.transport.input.readUTF()
            }
        }
        forceCloseSession(session)
    }

    private fun scheduleForceClose(session: ActiveSession) {
        if (!session.closeScheduled.compareAndSet(false, true)) return
        cleanupExecutor.execute { forceCloseSession(session) }
    }

    private fun forceCloseSession(session: ActiveSession) {
        runCatching { session.transport.close() }
        val proc = session.process ?: return
        runCatching {
            if (!proc.waitFor(300, TimeUnit.MILLISECONDS)) {
                proc.destroyForcibly()
            }
        }
    }

    private fun str(resId: Int, fallback: String, vararg args: Any): String =
        runCatching {
            val resolved = if (args.isEmpty()) context.getString(resId) else context.getString(resId, *args)
            resolved.takeIf { it.isNotBlank() } ?: fallback
        }.getOrDefault(if (args.isEmpty()) fallback else runCatching { String.format(fallback, *args) }.getOrDefault(fallback))

    private fun quote(value: String): String = "'${value.replace("'", "'\"'\"'")}'"

    private class BoundedOutputCollector(input: InputStream, private val maxChars: Int) {
        private val buffer = StringBuilder()

        init {
            val readerThread = Thread({
                runCatching {
                    input.bufferedReader().use { reader ->
                        val chunk = CharArray(256)
                        while (true) {
                            val read = reader.read(chunk)
                            if (read < 0) break
                            synchronized(buffer) {
                                buffer.append(chunk, 0, read)
                                if (buffer.length > maxChars) {
                                    buffer.delete(0, buffer.length - maxChars)
                                }
                            }
                        }
                    }
                }
            }, "root-stderr-drain")
            readerThread.isDaemon = true
            readerThread.start()
        }

        fun snapshot(): String = synchronized(buffer) {
            buffer.toString().replace('\r', ' ').replace('\n', ' ').trim()
        }
    }

    internal companion object {
        private const val TAG = "RootCaptureBackend"
        private const val MAX_FRAME_BYTES = 48 * 1024 * 1024
        private const val MAX_DIAGNOSTIC_CHARS = 300
        private const val SERVER_READY_TIMEOUT_SEC = 8L
        private const val SOCKET_READ_TIMEOUT_MS = 15_000
        private const val STOP_ACK_TIMEOUT_MS = 500

        private val ioExecutor: ExecutorService = Executors.newCachedThreadPool { r ->
            Thread(r, "floaty-root-io").apply { isDaemon = true }
        }
        private val cleanupExecutor: ExecutorService = Executors.newSingleThreadExecutor { r ->
            Thread(r, "floaty-root-cleanup").apply { isDaemon = true }
        }

        /** 与 ShizukuCaptureBackend 一致的 12×12 采样全黑帧检测，用于识别 FLAG_SECURE 保护页。 */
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

/** Root shell permission check is deliberately initiated only when the user starts Root mode. */
object RootCaptureAccess {
    private val authorized = MutableStateFlow(false)
    val authorization = authorized.asStateFlow()
    val isAuthorized: Boolean get() = authorized.value
    private var generation = 0L

    internal var accessProbe: (() -> Boolean)? = null

    @Synchronized
    internal fun currentGrant(): Long? = generation.takeIf { isAuthorized }

    @Synchronized
    internal fun invalidateGrant(grant: Long?) {
        if (grant == generation) invalidate()
    }

    @Synchronized
    fun invalidate() {
        generation++
        authorized.value = false
    }

    @Synchronized
    internal fun setAuthorizedForTest(granted: Boolean) {
        generation++
        authorized.value = granted
    }

    /**
     * 轻量校验 Root 授权（供首页「一键测试」使用）：
     * - 若当前已处于授权状态（例如答题模式运行中），直接返回 true 且不推进 generation，
     *   避免破坏运行中 [RootCaptureBackend] 持有的授权句柄；
     * - 否则在 [timeoutMs] 内执行一次可取消的 `su -c id -u` 探测，通过后即发布授权态。
     */
    suspend fun probeIfNotAuthorized(
        timeoutMs: Long = 10_000L,
        isCurrent: () -> Boolean = { true }
    ): Boolean {
        if (isAuthorized) return true
        return withTimeoutOrNull(timeoutMs) {
            checkAccessCancellable(isCurrent)
        } ?: false
    }

    /**
     * 进程启动和等待均在 IO 线程执行。协程取消会中断 waitFor 并清理进程。
     * 只有最新、未失效的请求才能在调用方线程提交授权结果。
     */
    suspend fun checkAccessCancellable(isCurrent: () -> Boolean = { true }): Boolean {
        val request = synchronized(this) {
            authorized.value = false
            ++generation
        }
        val granted = try {
            runInterruptible(Dispatchers.IO) { accessProbe?.invoke() ?: probeRootAccess() }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
        currentCoroutineContext().ensureActive()
        if (!isCurrent()) return false
        return synchronized(this) {
            if (request != generation) return@synchronized false
            authorized.value = granted
            granted
        }
    }

    private fun probeRootAccess(): Boolean {
        val process = ProcessBuilder("su", "-c", "id -u").redirectErrorStream(true).start()
        return try {
            process.waitFor(60, TimeUnit.SECONDS) && process.exitValue() == 0 &&
                process.inputStream.bufferedReader().useLines { lines -> lines.any { it.trim() == "0" } }
        } finally {
            if (process.isAlive) runCatching { process.destroyForcibly() }
            runCatching { process.inputStream.close() }
            runCatching { process.outputStream.close() }
        }
    }
}
