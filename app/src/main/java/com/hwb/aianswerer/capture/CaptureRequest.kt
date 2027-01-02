package com.hwb.aianswerer.capture

import android.graphics.Bitmap
import com.hwb.aianswerer.CaptureHandler
import com.hwb.aianswerer.CaptureHandlerCallbacks
import com.hwb.aianswerer.Constants
import com.hwb.aianswerer.capture.root.RootCaptureBackend
import com.hwb.aianswerer.capture.shizuku.ShizukuCaptureBackend
import com.hwb.aianswerer.config.AppConfig
import com.hwb.aianswerer.config.CaptureChannel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout

/** 点击时固定采集范围。即使停止后立即重启，同一通道的新会话也不能接收旧帧。 */
internal class CaptureRequest(private val callbacks: CaptureHandlerCallbacks) {
    private val version = AppConfig.captureSettingsVersion
    private val session = callbacks.captureSessionId()
    private val cropMode = callbacks.getCropMode()
    val channel = AppConfig.getCaptureChannel()
    val recording = callbacks.isRecording()
    val collecting = callbacks.isImageCollecting()
    val accessibility = channel == CaptureChannel.STANDARD && AppConfig.isAccessibilityCaptureMode()
    val needsCropSelection = !accessibility && (cropMode == AppConfig.CROP_MODE_EACH ||
        (cropMode == AppConfig.CROP_MODE_ONCE && callbacks.getSavedCropRect() == null))

    fun isCurrent(): Boolean =
        version == AppConfig.captureSettingsVersion &&
            session == callbacks.captureSessionId() &&
            cropMode == callbacks.getCropMode() &&
            channel == AppConfig.getCaptureChannel() &&
            recording == callbacks.isRecording() && collecting == callbacks.isImageCollecting()

    suspend fun ensureCurrent() {
        currentCoroutineContext().ensureActive()
        if (!isCurrent()) throw CancellationException("Capture session changed")
    }
}

/** 同一服务的所有截图后端串行取帧。预热完成前保留保护，取帧后立即释放锁以便并行识别。 */
internal class CaptureWindow(
    private val callbacks: CaptureHandlerCallbacks,
    private val hasPendingCrop: () -> Boolean
) {
    private val mutex = Mutex()

    suspend fun capture(request: CaptureRequest, backend: ScreenCaptureBackend): Bitmap {
        val timeout = if (request.channel == CaptureChannel.ROOT) 12_000L else 8_000L
        return mutex.withLock {
            request.ensureCurrent()
            // 上一帧可能发现固定选区越界，已转入手动裁剪。
            if (hasPendingCrop()) throw CancellationException("Waiting for crop selection")
            when (backend) {
                is RootCaptureBackend -> {
                    withTimeout(timeout) { backend.prepareServer() }
                    request.ensureCurrent()
                }
                is ShizukuCaptureBackend -> {
                    withTimeout(timeout) { backend.prepareService() }
                    request.ensureCurrent()
                }
            }
            var frame: Bitmap? = null
            try {
                try {
                    callbacks.setWindowAlpha(0f)
                    callbacks.setFlagSecure(false)
                    delay(CaptureHandler.FLAG_SECURE_DELAY_MS)
                    request.ensureCurrent()
                    withTimeout(timeout) { frame = backend.captureScreen() }
                } finally {
                    // 设置观察器可能在预热或取帧中途运行。恢复时以最新配置为准。
                    val stealth = try {
                        callbacks.isStealthModeEnabled()
                    } catch (_: IllegalStateException) {
                        true
                    }
                    try {
                        callbacks.setFlagSecure(stealth)
                    } finally {
                        callbacks.setWindowAlpha(if (stealth) Constants.STEALTH_ALPHA else Constants.VISIBLE_ALPHA)
                    }
                }
                request.ensureCurrent()
                checkNotNull(frame)
            } catch (e: Throwable) {
                frame?.let { if (!it.isRecycled) it.recycle() }
                throw e
            }
        }
    }
}
