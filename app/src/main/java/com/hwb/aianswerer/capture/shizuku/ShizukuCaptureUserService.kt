package com.hwb.aianswerer.capture.shizuku

import android.annotation.SuppressLint
import android.app.UiAutomation
import android.graphics.Rect
import android.os.HandlerThread
import android.os.Looper
import android.os.SharedMemory
import android.system.OsConstants
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import org.json.JSONObject
import org.lsposed.hiddenapibypass.HiddenApiBypass
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.system.exitProcess

/**
 * 运行在 Shizuku Shell 进程上下文（UID 2000）的 UserService。
 *
 * 最小权限原则：
 * 1. 不暴露任意 shell 命令执行接口，仅支持专用的 `/system/bin/screencap -p` 截屏；
 * 2. 截屏 PNG 经由 `SharedMemory`（ashmem FD）回传，无 Binder 1MB 上限、无落盘残留、无管道死锁；
 * 3. 读屏采用短生命周期 `UiAutomation`（带 `FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES`），
 *    读完立即释放全局槽位，避免与用户其他自动化/无障碍工具长期冲突。
 */
class ShizukuCaptureUserService : IShizukuCaptureService.Stub() {

    private val captureLock = Any()
    /** 读屏独占锁：仅允许一个 dump 在途，忙时 tryLock 失败立即返回 busy JSON，避免 Binder 线程排队堆积。 */
    private val dumpLock = ReentrantLock()

    @Volatile
    private var lastSharedMemory: SharedMemory? = null

    override fun destroy() {
        synchronized(captureLock) {
            runCatching { lastSharedMemory?.close() }
            lastSharedMemory = null
        }
        exitProcess(0)
    }

    override fun captureScreenPng(): SharedMemory {
        synchronized(captureLock) {
            // 释放上一次调用遗留的 ashmem FD（本次返回值需保持打开以便 Binder 序列化）
            runCatching { lastSharedMemory?.close() }
            lastSharedMemory = null

            val pngBytes = execScreencapPng()
            val shm = SharedMemory.create("floaty_screencap", pngBytes.size)
            try {
                val buffer = shm.mapReadWrite()
                try {
                    buffer.put(pngBytes)
                } finally {
                    runCatching { SharedMemory.unmap(buffer) }
                }
                shm.setProtect(OsConstants.PROT_READ)
                lastSharedMemory = shm
                return shm
            } catch (t: Throwable) {
                runCatching { shm.close() }
                throw IllegalStateException("SharedMemory 写入截屏数据失败: ${t.message}", t)
            }
        }
    }

    override fun dumpScreenNodesJson(
        excludedPackage: String?,
        cropLeft: Int,
        cropTop: Int,
        cropRight: Int,
        cropBottom: Int
    ): String {
        // 忙时立即返回，不阻塞 Binder 线程排队；客户端超时后会主动解绑并重建服务。
        if (!dumpLock.tryLock()) {
            Log.w(TAG, "UiAutomation dump busy, rejecting concurrent request")
            return buildJsonResult(
                status = "unavailable",
                error = "UiAutomation dump busy"
            )
        }
        try {
            ensureHiddenApiExemptions()
            val cropRect = if (cropRight > cropLeft && cropBottom > cropTop) {
                Rect(cropLeft, cropTop, cropRight, cropBottom)
            } else {
                null
            }
            return try {
                dumpWithShortLivedUiAutomation(excludedPackage.orEmpty(), cropRect)
            } catch (t: Throwable) {
                Log.w(TAG, "UiAutomation dump unavailable: ${t.message}")
                buildJsonResult(
                    status = "unavailable",
                    error = t.message ?: t.javaClass.simpleName
                )
            }
        } finally {
            dumpLock.unlock()
        }
    }

    // ── Screencap implementation ──────────────────────────────────────

    private fun execScreencapPng(): ByteArray {
        val process = ProcessBuilder(SCREENCAP_BIN, "-p")
            .redirectErrorStream(false)
            .start()

        val stdoutRef = AtomicReference<ByteArray>()
        val stderrRef = AtomicReference("")
        val stdoutErr = AtomicReference<Throwable?>()

        val stdoutThread = Thread({
            runCatching { process.inputStream.use(::readAllBytes) }
                .onSuccess(stdoutRef::set)
                .onFailure(stdoutErr::set)
        }, "floaty-screencap-stdout").apply {
            isDaemon = true
            start()
        }

        val stderrThread = Thread({
            runCatching { process.errorStream.bufferedReader().use { it.readText() } }
                .onSuccess(stderrRef::set)
        }, "floaty-screencap-stderr").apply {
            isDaemon = true
            start()
        }

        val exited = process.waitFor(SCREENCAP_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        if (!exited) {
            process.destroyForcibly()
            stdoutThread.join(STREAM_JOIN_TIMEOUT_MS)
            stderrThread.join(STREAM_JOIN_TIMEOUT_MS)
            throw IllegalStateException("Shizuku 截屏超时（>${SCREENCAP_TIMEOUT_MS}ms）")
        }

        stdoutThread.join(STREAM_JOIN_TIMEOUT_MS)
        stderrThread.join(STREAM_JOIN_TIMEOUT_MS)
        stdoutErr.get()?.let { throw IllegalStateException("读取 screencap 输出失败: ${it.message}", it) }

        val exitCode = process.exitValue()
        val output = stdoutRef.get() ?: ByteArray(0)
        if (exitCode != 0) {
            val err = stderrRef.get().trim()
            throw IllegalStateException(err.ifEmpty { "screencap 执行失败，退出码=$exitCode" })
        }
        if (output.isEmpty()) {
            throw IllegalStateException("受保护界面或系统限制，截屏返回空数据")
        }
        return output
    }

    // ── UiAutomation screen reader ────────────────────────────────────

    private fun dumpWithShortLivedUiAutomation(
        excludedPackage: String,
        cropRect: Rect?
    ): String {
        val handlerThread = HandlerThread("floaty-uiautomation").apply { start() }
        var uiAutomation: UiAutomation? = null
        try {
            uiAutomation = createAndConnectUiAutomation(handlerThread.looper)

            var windows = runCatching { uiAutomation.windows }.getOrNull().orEmpty()
            var activeRoot = runCatching { uiAutomation.rootInActiveWindow }.getOrNull()
            if (windows.isEmpty() && activeRoot == null) {
                Thread.sleep(UIAUTOMATION_WARMUP_MS)
                windows = runCatching { uiAutomation.windows }.getOrNull().orEmpty()
                activeRoot = runCatching { uiAutomation.rootInActiveWindow }.getOrNull()
            }

            // 优先遍历目标应用窗口，跳过自身悬浮窗/状态栏/输入法
            for (window in windows) {
                if (window == null) continue
                if (window.type != AccessibilityWindowInfo.TYPE_APPLICATION) continue
                val root = runCatching { window.root }.getOrNull() ?: continue
                try {
                    val pkg = root.packageName?.toString().orEmpty()
                    if (excludedPackage.isNotEmpty() && pkg == excludedPackage) continue
                    val summary = inspectRootNode(root, cropRect)
                    if (summary.text.isNotEmpty() || summary.hasContentImage) {
                        return buildJsonResult(
                            status = "ok",
                            text = summary.text,
                            hasContentImage = summary.hasContentImage,
                            imageReason = summary.imageReason,
                            nodeCount = summary.nodeCount,
                            textSelectionIncomplete = summary.textSelectionIncomplete
                        )
                    }
                } finally {
                    @Suppress("DEPRECATION")
                    runCatching { root.recycle() }
                }
            }

            // 回退到 rootInActiveWindow
            if (activeRoot != null) {
                try {
                    val pkg = activeRoot.packageName?.toString().orEmpty()
                    if (excludedPackage.isEmpty() || pkg != excludedPackage) {
                        val summary = inspectRootNode(activeRoot, cropRect)
                        if (summary.text.isNotEmpty() || summary.hasContentImage) {
                            return buildJsonResult(
                                status = "ok",
                                text = summary.text,
                                hasContentImage = summary.hasContentImage,
                                imageReason = summary.imageReason,
                                nodeCount = summary.nodeCount,
                                textSelectionIncomplete = summary.textSelectionIncomplete
                            )
                        }
                    }
                } finally {
                    @Suppress("DEPRECATION")
                    runCatching { activeRoot.recycle() }
                }
            }

            return buildJsonResult(status = "empty")
        } finally {
            uiAutomation?.let { disconnectUiAutomation(it) }
            handlerThread.quitSafely()
        }
    }

    @SuppressLint("PrivateApi", "SoonBlockedPrivateApi", "BlockedPrivateApi")
    private fun createAndConnectUiAutomation(looper: Looper): UiAutomation {
        val connClass = Class.forName("android.app.UiAutomationConnection")
        val connInterface = Class.forName("android.app.IUiAutomationConnection")
        val connection = connClass.getDeclaredConstructor().apply { isAccessible = true }.newInstance()

        val ctor = UiAutomation::class.java.getDeclaredConstructor(Looper::class.java, connInterface).apply {
            isAccessible = true
        }
        val automation = ctor.newInstance(looper, connection)

        // 优先调用 connect(FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES) 避免压制用户其他无障碍服务
        val connectedWithFlags = runCatching {
            val connectWithFlags = UiAutomation::class.java.getDeclaredMethod("connect", Int::class.javaPrimitiveType)
            connectWithFlags.isAccessible = true
            connectWithFlags.invoke(automation, UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
            true
        }.getOrDefault(false)

        if (!connectedWithFlags) {
            val connectNoArg = UiAutomation::class.java.getDeclaredMethod("connect")
            connectNoArg.isAccessible = true
            connectNoArg.invoke(automation)
        }
        return automation
    }

    @SuppressLint("PrivateApi", "SoonBlockedPrivateApi", "BlockedPrivateApi")
    private fun disconnectUiAutomation(automation: UiAutomation) {
        runCatching {
            val disconnectMethod = UiAutomation::class.java.getDeclaredMethod("disconnect")
            disconnectMethod.isAccessible = true
            disconnectMethod.invoke(automation)
        }
    }

    private data class NodeInspectSummary(
        val text: String,
        val hasContentImage: Boolean,
        val imageReason: String,
        val nodeCount: Int,
        val textSelectionIncomplete: Boolean = false
    )

    private fun inspectRootNode(root: AccessibilityNodeInfo, cropRect: Rect?): NodeInspectSummary {
        val rootBounds = Rect()
        root.getBoundsInScreen(rootBounds)
        val refBounds = cropRect ?: rootBounds.takeIf { it.width() > 0 && it.height() > 0 } ?: Rect(0, 0, 1080, 2400)

        val textBuilder = StringBuilder()
        var lastLine = ""
        var hasContentImage = false
        var imageReason = ""
        var nodeCount = 0
        var textSelectionIncomplete = false

        fun walk(node: AccessibilityNodeInfo, depth: Int) {
            if (depth > MAX_TREE_DEPTH || nodeCount >= MAX_NODES_VISITED) return
            if (!node.isVisibleToUser) return
            nodeCount++

            val bounds = Rect()
            node.getBoundsInScreen(bounds)
            val hasValidBounds = bounds.width() > 0 && bounds.height() > 0

            // 若设置了单次固定裁剪区，与裁剪区完全不相交的容器/节点直接剪枝
            if (cropRect != null && hasValidBounds && !Rect.intersects(bounds, cropRect)) {
                return
            }

            // 1. 提取文本（去重连续相同行）
            val rawText = node.text?.toString()?.trim().orEmpty()
            if (rawText.isNotEmpty()) {
                val appendText = if (cropRect == null) {
                    true
                } else {
                    val fullyWithinCrop = hasValidBounds && isTextBoundsWithinCrop(bounds, cropRect)
                    if (!fullyWithinCrop) textSelectionIncomplete = true
                    fullyWithinCrop
                }
                // 固定裁剪下：部分相交或 bounds 无效的文本节点不追加自身文本，但继续递归子节点。
                if (appendText && rawText != lastLine) {
                    if (textBuilder.isNotEmpty()) textBuilder.append('\n')
                    textBuilder.append(rawText)
                    lastLine = rawText
                }
            }

            // 2. 主体区题图/公式图/画布启发式检测
            if (!hasContentImage && hasValidBounds) {
                val className = node.className?.toString().orEmpty()
                val reason = detectSubstantialImageNode(
                    className = className,
                    bounds = bounds,
                    refBounds = refBounds,
                    isExplicitCrop = cropRect != null
                )
                if (reason != null) {
                    hasContentImage = true
                    imageReason = reason
                }
            }

            val childCount = node.childCount
            for (i in 0 until childCount) {
                val child = node.getChild(i) ?: continue
                try {
                    walk(child, depth + 1)
                } finally {
                    @Suppress("DEPRECATION")
                    runCatching { child.recycle() }
                }
            }
        }

        walk(root, 0)
        return NodeInspectSummary(
            text = textBuilder.toString().trim(),
            hasContentImage = hasContentImage,
            imageReason = imageReason,
            nodeCount = nodeCount,
            textSelectionIncomplete = textSelectionIncomplete
        )
    }

    private fun buildJsonResult(
        status: String,
        text: String = "",
        hasContentImage: Boolean = false,
        imageReason: String = "",
        nodeCount: Int = 0,
        error: String = "",
        textSelectionIncomplete: Boolean = false
    ): String {
        return JSONObject().apply {
            put("status", status)
            put("text", text)
            put("hasContentImage", hasContentImage)
            put("imageReason", imageReason)
            put("nodeCount", nodeCount)
            put("error", error)
            put("textSelectionIncomplete", textSelectionIncomplete)
        }.toString()
    }

    companion object {
        private const val TAG = "FloatyShizukuSvc"
        private const val SCREENCAP_BIN = "/system/bin/screencap"
        private const val SCREENCAP_TIMEOUT_MS = 5_000L
        private const val STREAM_JOIN_TIMEOUT_MS = 1_000L
        private const val UIAUTOMATION_WARMUP_MS = 60L
        private const val MAX_TREE_DEPTH = 48
        private const val MAX_NODES_VISITED = 1_500

        private val hiddenApiInitialized = AtomicBoolean(false)

        private fun ensureHiddenApiExemptions() {
            if (!hiddenApiInitialized.compareAndSet(false, true)) return
            runCatching {
                HiddenApiBypass.addHiddenApiExemptions(
                    "Landroid/app/UiAutomation",
                    "Landroid/app/UiAutomationConnection",
                    "Landroid/app/IUiAutomationConnection",
                    "Landroid/view/accessibility/"
                )
            }.onFailure {
                Log.w(TAG, "HiddenApiBypass init in UserService failed: ${it.message}")
            }
        }

        /**
         * 固定裁剪模式下文本节点的 bounds 是否有效且完全落在裁剪区内。
         * 仅当 bounds 宽高 > 0 且四边均不越出 cropRect 时返回 true；
         * 部分相交、完全在外或 bounds 无效（宽/高 <= 0）一律返回 false。
         */
        internal fun isTextBoundsWithinCrop(
            left: Int,
            top: Int,
            right: Int,
            bottom: Int,
            cropLeft: Int,
            cropTop: Int,
            cropRight: Int,
            cropBottom: Int
        ): Boolean {
            val width = right - left
            val height = bottom - top
            if (width <= 0 || height <= 0) return false
            if (cropRight <= cropLeft || cropBottom <= cropTop) return false
            return left >= cropLeft && top >= cropTop && right <= cropRight && bottom <= cropBottom
        }

        internal fun isTextBoundsWithinCrop(bounds: Rect, cropRect: Rect): Boolean =
            isTextBoundsWithinCrop(
                left = bounds.left,
                top = bounds.top,
                right = bounds.right,
                bottom = bounds.bottom,
                cropLeft = cropRect.left,
                cropTop = cropRect.top,
                cropRight = cropRect.right,
                cropBottom = cropRect.bottom
            )

        /**
         * 判断节点是否像「题目内容中的图片 / 公式图 / 图形画布」，过滤导航栏小图标、头像与纯装饰图。
         * 提取为纯函数以便单元测试直接验证边界。
         */
        internal fun detectSubstantialImageNode(
            className: String,
            bounds: Rect,
            refBounds: Rect,
            isExplicitCrop: Boolean
        ): String? = detectSubstantialImageNode(
            className = className,
            left = bounds.left,
            top = bounds.top,
            right = bounds.right,
            bottom = bounds.bottom,
            refLeft = refBounds.left,
            refTop = refBounds.top,
            refRight = refBounds.right,
            refBottom = refBounds.bottom,
            isExplicitCrop = isExplicitCrop
        )

        internal fun detectSubstantialImageNode(
            className: String,
            left: Int,
            top: Int,
            right: Int,
            bottom: Int,
            refLeft: Int,
            refTop: Int,
            refRight: Int,
            refBottom: Int,
            isExplicitCrop: Boolean
        ): String? {
            val w = right - left
            val h = bottom - top
            val refW = (refRight - refLeft).coerceAtLeast(1)
            val refH = (refBottom - refTop).coerceAtLeast(1)
            if (w <= 0 || h <= 0) return null

            // 未手动框选时，忽略顶部 8% 状态/标题栏与底部 8% 导航栏内的小图标
            if (!isExplicitCrop) {
                val centerY = (top + bottom) / 2f
                val relY = (centerY - refTop) / refH.toFloat()
                if (relY < 0.08f || relY > 0.92f) return null
            }

            val lower = className.lowercase()
            val isWebImage = className == "android.widget.Image"
            val isMathWidget = lower.contains("math") || lower.contains("latex") || lower.contains("formula")
            val isSurfaceCanvas = lower.contains("surfaceview") || lower.contains("textureview")
            val isImageView = lower.contains("imageview") || lower.endsWith(".image")

            if (!isWebImage && !isMathWidget && !isSurfaceCanvas && !isImageView) return null

            // 数学公式控件：只要可见且非极小噪点即触发
            if (isMathWidget && w >= 48 && h >= 24) {
                return "math_widget(${w}x${h})"
            }

            // WebView <img> 节点（含行内公式图片 / 几何图）放宽阈值
            if (isWebImage && w >= 64 && h >= 32) {
                return "web_image(${w}x${h})"
            }

            // SurfaceView / TextureView（常见于画板、视频题、游戏化题面）
            if (isSurfaceCanvas && w >= refW * 0.20f && h >= refH * 0.08f) {
                return "surface_canvas(${w}x${h})"
            }

            // 普通 ImageView：按比例 + 像素底线过滤小按钮与头像
            val areaRatio = (w.toLong() * h.toLong()).toDouble() / (refW.toLong() * refH.toLong()).toDouble()
            val meetsProportionalSize = w >= refW * 0.14f && h >= refH * 0.045f && w >= 120 && h >= 64
            if (meetsProportionalSize || areaRatio >= 0.025) {
                return "content_image(${w}x${h})"
            }

            return null
        }

        private fun readAllBytes(input: InputStream): ByteArray {
            val out = ByteArrayOutputStream()
            val buf = ByteArray(16 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                out.write(buf, 0, n)
            }
            return out.toByteArray()
        }
    }
}
