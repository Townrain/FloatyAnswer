package com.hwb.aianswerer

import android.app.Activity
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import com.hwb.aianswerer.config.AppConfig
import com.hwb.aianswerer.overlay.CapturedStealthFrame
import com.hwb.aianswerer.overlay.StealthFrameCapturer
import com.hwb.aianswerer.overlay.StealthProbeChannel
import com.hwb.aianswerer.utils.AppLog
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeout
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * 防截屏实测专用的短生命周期前台服务（`foregroundServiceType="mediaProjection"`）：
 * - 独立于 [FloatingWindowService]，不触碰答题会话、5 窗口协调器或主服务的录制状态；
 * - 仅执行：启动 mediaProjection 前台服务 → 初始化临时 [ScreenCaptureManager] → 交付单次测试抓帧句柄 → `releaseAll()` + `stopSelf()`；
 * - 内置看门狗兜底，即使调用方异常中断也保证最多 10 秒内自动回收资源并退出。
 */
class StealthProbeService : Service() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var activeSessionId: Long = 0L
    private var screenCaptureManager: ScreenCaptureManager? = null
    private val watchdogRunnable = Runnable {
        AppLog.w(TAG, "StealthProbeService watchdog triggered, releasing and stopping")
        releaseAndStop()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startProbeForeground()

        val sessionId = intent?.getLongExtra(EXTRA_SESSION_ID, 0L) ?: 0L
        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
            ?: Activity.RESULT_CANCELED
        val data = intent?.let { IntentCompat.getParcelableExtra(it, EXTRA_DATA, Intent::class.java) }

        if (sessionId == 0L || resultCode != Activity.RESULT_OK || data == null) {
            completePending(sessionId, Result.failure(IllegalStateException("MediaProjection 授权无效")))
            releaseAndStop()
            return START_NOT_STICKY
        }

        // 若有旧会话残留先清理，避免泄漏旧 VirtualDisplay/MediaProjection
        screenCaptureManager?.releaseAll()
        screenCaptureManager = null
        mainHandler.removeCallbacks(watchdogRunnable)
        activeSessionId = sessionId

        val manager = ScreenCaptureManager(this)
        manager.initMediaProjection(resultCode, data)
        if (!manager.isReady) {
            manager.releaseAll()
            completePending(sessionId, Result.failure(IllegalStateException("MediaProjection 初始化失败")))
            releaseAndStop()
            return START_NOT_STICKY
        }

        screenCaptureManager = manager
        mainHandler.postDelayed(watchdogRunnable, WATCHDOG_TIMEOUT_MS)

        val capturer = object : StealthFrameCapturer {
            private val released = AtomicBoolean(false)
            override val channel: StealthProbeChannel = StealthProbeChannel.MEDIA_PROJECTION

            override suspend fun captureFrame(): CapturedStealthFrame? {
                if (released.get() || !manager.isReady) return null
                val bitmap = manager.captureScreen()
                return CapturedStealthFrame.fromBitmap(bitmap)
            }

            override fun release() {
                if (!released.compareAndSet(false, true)) return
                mainHandler.post {
                    if (screenCaptureManager === manager) {
                        releaseAndStop()
                    } else {
                        runCatching { manager.releaseAll() }
                    }
                }
            }
        }

        if (!completePending(sessionId, Result.success(capturer))) {
            // 调用方已取消等待：立即回收并自毁
            capturer.release()
        }
        return START_NOT_STICKY
    }

    private fun startProbeForeground() {
        NotificationHelper.createChannel(this)
        NotificationHelper.ensurePermission(this)
        val isStealth = runCatching { AppConfig.isStealthModeEnabled() }.getOrDefault(false)
        val notification = NotificationHelper.buildStealthProbeNotification(this, isStealth = isStealth)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                Constants.STEALTH_PROBE_NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            )
        } else {
            startForeground(Constants.STEALTH_PROBE_NOTIFICATION_ID, notification)
        }
    }

    private fun releaseAndStop() {
        mainHandler.removeCallbacks(watchdogRunnable)
        val mgr = screenCaptureManager
        screenCaptureManager = null
        runCatching { mgr?.releaseAll() }
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        stopSelf()
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(watchdogRunnable)
        val sessionId = activeSessionId
        activeSessionId = 0L
        if (sessionId != 0L) {
            completePending(sessionId, Result.failure(IllegalStateException("实测服务已提前停止")))
        }
        val mgr = screenCaptureManager
        screenCaptureManager = null
        runCatching { mgr?.releaseAll() }
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val TAG = "StealthProbeSvc"
        private const val EXTRA_SESSION_ID = "stealth_probe_session_id"
        private const val EXTRA_RESULT_CODE = "stealth_probe_result_code"
        private const val EXTRA_DATA = "stealth_probe_data"
        private const val START_TIMEOUT_MS = 5_000L
        private const val WATCHDOG_TIMEOUT_MS = 10_000L

        private class PendingSession(val id: Long) {
            val deferred = CompletableDeferred<Result<StealthFrameCapturer>>()
            var cancelled: Boolean = false
            var deliveredCapturer: StealthFrameCapturer? = null
        }

        private val sessionSeq = AtomicLong(0L)
        private val pendingLock = Any()
        private var pendingSession: PendingSession? = null

        private fun completePending(sessionId: Long, result: Result<StealthFrameCapturer>): Boolean {
            val target = synchronized(pendingLock) {
                val current = pendingSession
                if (current == null || current.id != sessionId || current.cancelled) {
                    return false
                }
                current.deliveredCapturer = result.getOrNull()
                pendingSession = null
                current
            }
            return target.deferred.complete(result)
        }

        /**
         * 启动独立临时 [StealthProbeService]，等待其完成 `startForeground(mediaProjection)` 与
         * `initMediaProjection` 后返回 [StealthFrameCapturer]。调用方必须在 `finally` 中调用 `release()`。
         */
        suspend fun openSession(
            context: Context,
            resultCode: Int,
            data: Intent
        ): StealthFrameCapturer {
            val appCtx = context.applicationContext
            val session = PendingSession(sessionSeq.incrementAndGet())
            val previous = synchronized(pendingLock) {
                val old = pendingSession
                pendingSession = session
                old
            }
            previous?.deferred?.complete(Result.failure(IllegalStateException("被新的实测请求替代")))

            val intent = Intent(appCtx, StealthProbeService::class.java).apply {
                putExtra(EXTRA_SESSION_ID, session.id)
                putExtra(EXTRA_RESULT_CODE, resultCode)
                putExtra(EXTRA_DATA, data)
            }
            try {
                ContextCompat.startForegroundService(appCtx, intent)
                return withTimeout(START_TIMEOUT_MS) {
                    session.deferred.await().getOrThrow()
                }
            } catch (t: Throwable) {
                val delivered = synchronized(pendingLock) {
                    session.cancelled = true
                    if (pendingSession === session) {
                        pendingSession = null
                    }
                    session.deliveredCapturer
                }
                if (delivered != null) {
                    runCatching { delivered.release() }
                } else {
                    runCatching { appCtx.stopService(Intent(appCtx, StealthProbeService::class.java)) }
                }
                throw t
            }
        }
    }
}
