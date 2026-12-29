package com.hwb.aianswerer.capture

import android.content.Context
import android.graphics.Bitmap
import com.hwb.aianswerer.CaptureHandler
import com.hwb.aianswerer.CaptureHandlerCallbacks
import com.hwb.aianswerer.CapturePipeline
import com.hwb.aianswerer.Constants
import com.hwb.aianswerer.RecordingCoordinator
import com.hwb.aianswerer.capture.shizuku.ShizukuCaptureBackend
import com.hwb.aianswerer.capture.shizuku.ShizukuScreenReadAdvisor
import com.hwb.aianswerer.config.AppConfig
import com.hwb.aianswerer.ui.components.FWDims
import com.hwb.aianswerer.ui.components.FloatingStatus
import com.hwb.aianswerer.utils.AppLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout

/**
 * Shizuku 智能采集管道：读屏优先 → 失败 / 含图 / 边界不完整时自动静默截屏降级至 VLM 或 OCR，
 * 覆盖普通、录制与多图采集三种业务流。
 */
internal class ShizukuCaptureFlow(
    private val context: Context,
    private val pipeline: CapturePipeline,
    private val recorder: RecordingCoordinator,
    private val callbacks: CaptureHandlerCallbacks,
    private val shizukuCaptureBackend: ScreenCaptureBackend?,
    private val shizukuScreenReader: ShizukuScreenReader?,
    private val cropCoordinator: CaptureCropCoordinator
) {

    suspend fun handleNormalCapture(wasStealth: Boolean) {
        val backend = shizukuCaptureBackend
        if (backend == null || !backend.isReady) {
            callbacks.showError("Shizuku 未运行或未授权，请启动 Shizuku 或在主页切回默认模式")
            return
        }

        val vlmEnabled = callbacks.isVisionEnabled()
        val vlmConfigured = AppConfig.isVisionConfigValid()
        val forceVision = AppConfig.isShizukuForceVisionEnabled()
        val cropMode = callbacks.getCropMode() ?: AppConfig.CROP_MODE_FULL
        val hasSavedCropRect = callbacks.getSavedCropRect() != null
        val outputLang = AppConfig.getOutputLanguage()

        val skipReason = ShizukuScreenReadAdvisor.shouldSkipScreenRead(
            forceVision = forceVision,
            cropMode = cropMode,
            hasSavedCropRect = hasSavedCropRect
        )

        var fallbackScreenText: String? = null
        val decision: ShizukuScreenReadAdvisor.Decision = if (skipReason != null) {
            ShizukuScreenReadAdvisor.decideDirectScreenshot(
                reason = skipReason,
                vlmEnabled = vlmEnabled,
                vlmConfigured = vlmConfigured,
                outputLanguage = outputLang
            )
        } else {
            callbacks.setStatus(FloatingStatus.Recognizing)
            callbacks.setStatusMessage("Shizuku 读屏中…")
            delay(CaptureHandler.COMPOSE_DELAY_MS)
            val readResult = shizukuScreenReader?.readScreen(
                excludedPackage = context.packageName,
                cropRectPx = resolveCropPixelsForRead()
            ) ?: ShizukuScreenReadResult(status = ScreenReadStatus.UNAVAILABLE)
            // 仅来源、范围、题干检查全部通过的文本才允许在受保护页面截屏失败时兜底
            fallbackScreenText = safeProtectedFallbackText(readResult)
            ShizukuScreenReadAdvisor.decideAfterRead(
                readResult = readResult,
                looksLikeQuestion = { pipeline.looksLikeQuestion(it) },
                vlmEnabled = vlmEnabled,
                vlmConfigured = vlmConfigured,
                outputLanguage = outputLang
            )
        }

        when (decision) {
            is ShizukuScreenReadAdvisor.Decision.UseScreenText -> {
                callbacks.setHasContent(true)
                callbacks.updateWindowHeight()
                callbacks.setStatusMessage(decision.channelLabel)
                callbacks.onTextRecognized(decision.text, null)
            }
            is ShizukuScreenReadAdvisor.Decision.FallbackToScreenshot -> {
                decision.warningMessage?.let { callbacks.showToast(it) }
                callbacks.setStatus(FloatingStatus.Capturing)
                callbacks.setStatusMessage(decision.channelLabel)
                val bitmap = try {
                    captureWithBackend(backend, wasStealth)
                } catch (e: ShizukuCaptureBackend.ProtectedScreenException) {
                    val savedText = fallbackScreenText
                    if (!savedText.isNullOrBlank()) {
                        callbacks.showToast("受保护界面无法截屏，已改用读屏文本作答")
                        callbacks.setHasContent(true)
                        callbacks.updateWindowHeight()
                        callbacks.setStatusMessage("受保护界面 → Shizuku 读屏")
                        callbacks.onTextRecognized(savedText, null)
                    } else {
                        callbacks.showError(e.message ?: "受保护界面无法截屏")
                    }
                    return
                }
                if (bitmap == null) {
                    callbacks.showError("Shizuku 截屏失败")
                    return
                }
                callbacks.setHasContent(true)
                callbacks.updateWindowHeight()
                cropCoordinator.dispatchForNormal(bitmap, forceUseVlm = decision.useVlm)
            }
        }
    }

    suspend fun handleRecordingCapture() {
        val backend = shizukuCaptureBackend
        if (backend == null || !backend.isReady) {
            callbacks.setCaptureInProgress(false)
            callbacks.showError("Shizuku 未运行或未授权")
            return
        }

        val screenText = tryReadScreenTextForBatch()
        if (screenText != null) {
            callbacks.setCaptureInProgress(false)
            if (!callbacks.isRecording()) return
            callbacks.setHasContent(true)
            callbacks.updateWindowHeight()
            callbacks.incRecordingCaptureCount()
            recorder.processText(screenText)
            return
        }

        val bitmap = captureForBatchOrError(backend, "recording") ?: return
        if (!callbacks.isRecording()) {
            if (!bitmap.isRecycled) bitmap.recycle()
            return
        }
        callbacks.setHasContent(true)
        callbacks.updateWindowHeight()
        callbacks.incRecordingCaptureCount()
        cropCoordinator.dispatchForRecording(bitmap)
    }

    suspend fun handleImageCollectCapture(pageTicket: Long) {
        val backend = shizukuCaptureBackend
        if (backend == null || !backend.isReady) {
            callbacks.setCaptureInProgress(false)
            callbacks.showError("Shizuku 未运行或未授权")
            return
        }

        val screenText = tryReadScreenTextForBatch()
        if (screenText != null) {
            callbacks.setCaptureInProgress(false)
            if (!callbacks.isImageCollecting()) return
            callbacks.setHasContent(true)
            callbacks.updateWindowHeight()
            callbacks.onImageText(screenText, pageTicket)
            return
        }

        val bitmap = captureForBatchOrError(backend, "image collect") ?: return
        if (!callbacks.isImageCollecting()) {
            if (!bitmap.isRecycled) bitmap.recycle()
            return
        }
        callbacks.setHasContent(true)
        callbacks.updateWindowHeight()
        callbacks.setStatus(FloatingStatus.Recognizing)
        callbacks.setStatusMessage("识别中…")
        cropCoordinator.dispatchForImageCollecting(bitmap, pageTicket)
    }

    private suspend fun tryReadScreenTextForBatch(): String? {
        val cropMode = callbacks.getCropMode() ?: AppConfig.CROP_MODE_FULL
        val skipReason = ShizukuScreenReadAdvisor.shouldSkipScreenRead(
            forceVision = AppConfig.isShizukuForceVisionEnabled(),
            cropMode = cropMode,
            hasSavedCropRect = callbacks.getSavedCropRect() != null
        )
        if (skipReason != null || shizukuScreenReader == null) return null

        val readResult = shizukuScreenReader.readScreen(
            excludedPackage = context.packageName,
            cropRectPx = resolveCropPixelsForRead()
        )
        val decision = ShizukuScreenReadAdvisor.decideAfterRead(
            readResult = readResult,
            looksLikeQuestion = { pipeline.looksLikeQuestion(it) },
            vlmEnabled = callbacks.isVisionEnabled(),
            vlmConfigured = AppConfig.isVisionConfigValid(),
            outputLanguage = AppConfig.getOutputLanguage()
        )
        return (decision as? ShizukuScreenReadAdvisor.Decision.UseScreenText)?.text
    }

    private suspend fun captureForBatchOrError(backend: ScreenCaptureBackend, label: String): Bitmap? {
        val wasStealth = callbacks.isStealthModeEnabled()
        val bitmap = try {
            captureWithBackend(backend, wasStealth)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.w("CaptureHandler", "Shizuku $label capture failed: ${e.message}")
            callbacks.showError("Shizuku 截屏失败: ${e.message ?: ""}")
            return null
        }
        if (bitmap == null) {
            callbacks.showError("Shizuku 截屏失败")
        }
        return bitmap
    }

    private fun resolveCropPixelsForRead(): ScreenCropPixels? {
        if (callbacks.getCropMode() != AppConfig.CROP_MODE_ONCE) return null
        val rect = callbacks.getSavedCropRect() ?: return null
        return ScreenCropPixels(
            left = rect.topLeft.x.toInt(),
            top = rect.topLeft.y.toInt(),
            right = rect.bottomRight.x.toInt(),
            bottom = rect.bottomRight.y.toInt()
        ).takeIf { it.isValid }
    }

    private suspend fun captureWithBackend(backend: ScreenCaptureBackend, wasStealth: Boolean): Bitmap? {
        callbacks.setCaptureInProgress(true)
        delay(CaptureHandler.COMPOSE_DELAY_MS)
        val idleH = callbacks.getFloatButtonSizeDp() * callbacks.getDensity() +
            FWDims.idleHeightPaddingDp.value * callbacks.getDensity()
        callbacks.setCurrentWindowHeightPx(idleH)
        callbacks.updateWindowPosition()
        return try {
            callbacks.setWindowAlpha(0f)
            callbacks.setFlagSecure(enabled = false)
            delay(CaptureHandler.FLAG_SECURE_DELAY_MS)
            withTimeout(8_000L) {
                backend.captureScreen()
            }
        } finally {
            callbacks.setWindowAlpha(if (wasStealth) Constants.STEALTH_ALPHA else Constants.VISIBLE_ALPHA)
            if (wasStealth) { callbacks.setFlagSecure(enabled = true) }
            callbacks.setCaptureInProgress(false)
        }
    }

    /**
     * 受保护页面无法截屏时可用于兜底的读屏文本。
     * 非题目、缺字/公式乱码、空文本、裁剪边界不完整的文本一律拒绝，避免把页面原文发给模型。
     */
    private fun safeProtectedFallbackText(result: ShizukuScreenReadResult): String? {
        if (result.status != ScreenReadStatus.OK) return null
        if (result.textSelectionIncomplete) return null
        val text = result.text.trim()
        if (text.isEmpty()) return null
        if (ShizukuScreenReadAdvisor.hasFormulaOrGarbledMarkers(text)) return null
        if (!pipeline.looksLikeQuestion(text)) return null
        return text
    }
}
