package com.hwb.aianswerer.utils

import android.util.Log
import com.hwb.aianswerer.BuildConfig
import com.hwb.aianswerer.config.AppConfig
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.FileWriter
import java.io.PrintWriter
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * 全链路日志系统 — 同时写 logcat（仅 Debug）和文件（始终），方便排查疑难问题。
 *
 * 文件路径: cacheDir/aianswerer_<timestamp>.log
 * 格式:      [时间] [级别] [线程] [位置] 消息
 *
 * 可通过 adb pull 或应用内「关于」页面查看/导出日志文件。
 */
object AppLog {

    private const val TAG = "AIAnswerer"
    private val ioLock = Any()
    @Volatile
    private var logFile: File? = null
    @Volatile
    private var logDir: File? = null
    private val dateFormatter: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS", Locale.ROOT)

    /** 初始化日志 — 在 MyApplication.onCreate 中调用 */
    fun init(dir: File) {
        logDir = dir
        // 清理 7 天前的旧日志
        val cutoff = System.currentTimeMillis() - 7 * 24 * 3600_000L
        dir.listFiles()?.forEach { f ->
            if (f.name.startsWith("aianswerer_") && f.lastModified() < cutoff) f.delete()
        }
        logFile = File(dir, "aianswerer_${System.currentTimeMillis()}.log")
        raw("══════════ AIAnswerer Log Start ══════════")
        raw("Version: ${BuildConfig.VERSION_NAME}, Debug: ${BuildConfig.DEBUG}")
        raw("Device: ${android.os.Build.MODEL}, SDK: ${android.os.Build.VERSION.SDK_INT}")
    }

    fun getLogFile(): File? = logFile
    fun getLogDir(): File? = logDir

    /** 搜索所有历史日志文件 */
    fun getLogFiles(): List<File> {
        return logDir?.listFiles { f ->
            f.name.startsWith("aianswerer_") && f.name.endsWith(".log")
        }?.sortedByDescending { it.lastModified() }?.toList() ?: emptyList()
    }

    // ── 文件写入（始终执行） ──

    private fun raw(msg: String) {
        synchronized(ioLock) {
            try {
                logFile?.let { f ->
                    PrintWriter(FileWriter(f, true)).use { it.println(msg) }
                }
            } catch (_: Exception) { /* 绝不 crash */ }
        }
    }

    private fun write(level: String, tag: String, msg: String, th: Throwable? = null) {
        val thread = Thread.currentThread().name
        val ts = LocalDateTime.now().format(dateFormatter)
        val line = "[$ts] [$level] [$thread] [$tag] $msg"
        synchronized(ioLock) {
            raw(line)
            th?.let { raw(it.stackTraceToString()) }
        }
    }

    private fun logcat(level: Int, msg: String, th: Throwable? = null) {
        if (BuildConfig.DEBUG) {
            when (level) {
                Log.DEBUG -> Log.d(TAG, msg)
                Log.INFO  -> Log.i(TAG, msg)
                Log.WARN  -> Log.w(TAG, msg, th)
                Log.ERROR -> Log.e(TAG, msg, th)
            }
        }
    }

    // ── 公开 API ──

    /** 调试信息 — 仅当调试日志开关开启时才写文件 / logcat */
    fun d(tag: String, msg: String) {
        if (isDebugEnabled()) {
            write("DEBUG", tag, msg)
            logcat(Log.DEBUG, "[$tag] $msg")
        }
    }

    /** 关键流程节点 */
    fun i(tag: String, msg: String) {
        write("INFO", tag, msg)
        logcat(Log.INFO, "[$tag] $msg")
    }

    /** 警告 */
    fun w(tag: String, msg: String, th: Throwable? = null) {
        write("WARN", tag, msg, th)
        logcat(Log.WARN, "[$tag] $msg", th)
    }

    /** 错误 */
    fun e(tag: String, msg: String, th: Throwable? = null) {
        write("ERROR", tag, msg, th)
        logcat(Log.ERROR, "[$tag] $msg", th)
    }

    /** 网络请求/响应追踪 */
    fun net(tag: String, msg: String) {
        write("NET", tag, msg)
        logcat(Log.INFO, "[NET-$tag] $msg")
    }

    /** 进入函数 */
    fun enter(tag: String, fn: String) {
        write("TRACE", tag, "→ $fn")
        logcat(Log.DEBUG, "[$tag] → $fn")
    }

    /** 离开函数（含耗时） */
    fun leave(tag: String, fn: String, startMs: Long) {
        val elapsed = System.currentTimeMillis() - startMs
        write("TRACE", tag, "← $fn (${elapsed}ms)")
        logcat(Log.DEBUG, "[$tag] ← $fn (${elapsed}ms)")
    }

    // ── 调试日志开关 ──

    /** 获取当前调试日志状态。在频繁路径中避免每次都读 MMKV，此处做了缓存。 */
    @Volatile
    private var debugEnabledCache: Boolean? = null
    private var lastDebugCheckTime: Long = 0L

    private fun isDebugEnabled(): Boolean {
        // 如果是从 IDE 编译的 Debug 包，始终开启详细日志
        if (BuildConfig.DEBUG) return true
        val now = System.currentTimeMillis()
        if (debugEnabledCache == null || now - lastDebugCheckTime > 10_000L) {
            debugEnabledCache = try { AppConfig.isDebugLogEnabled() } catch (_: Exception) { false }
            lastDebugCheckTime = now
        }
        return debugEnabledCache == true
    }

    /** 强制刷新调试状态缓存（用户切换开关后调用） */
    fun refreshDebugState() {
        debugEnabledCache = null
    }

    // ── 日志导出 ──

    /**
     * 将所有日志文件打包为 ZIP 写入临时文件，返回该 ZIP 文件。
     * 调用方负责通过 Intent 分享或清理临时文件。
     */
    fun exportLogsZip(): File? {
        return synchronized(ioLock) {
            try {
                val files = getLogFiles()
                if (files.isEmpty()) return@synchronized null

                // 先将当前日志缓冲区刷盘
                logFile?.let {
                    try { raw("═══ Export triggered ═══") } catch (_: Exception) {}
                }

                val zipFile = File(logDir, "aianswerer_logs_export.zip")
                ZipOutputStream(BufferedOutputStream(FileOutputStream(zipFile))).use { zos ->
                    for (f in files.take(10)) {  // 最多导出最近 10 个文件
                        if (!f.exists() || f.length() == 0L) continue
                        zos.putNextEntry(ZipEntry(f.name))
                        FileInputStream(f).use { input ->
                            input.copyTo(zos, 4096)
                        }
                        zos.closeEntry()
                    }
                }
                zipFile
            } catch (e: Exception) {
                android.util.Log.e(TAG, "exportLogsZip failed", e)
                null
            }
        }
    }

    // ── 兼容旧 API（无 tag 参数） ──

    @Deprecated("Use d(tag, msg) instead", ReplaceWith("d(\"APP\", message)"))
    fun d(message: String) = d("APP", message)

    @Deprecated("Use e(tag, msg, th) instead", ReplaceWith("e(\"APP\", message, throwable)"))
    fun e(message: String, throwable: Throwable? = null) = e("APP", message, throwable)

    @Deprecated("Use w(tag, msg, th) instead", ReplaceWith("w(\"APP\", message, throwable)"))
    fun w(message: String, throwable: Throwable? = null) = w("APP", message, throwable)

    @Deprecated("Use i(tag, msg) instead", ReplaceWith("i(\"APP\", message)"))
    fun i(message: String) = i("APP", message)
}
