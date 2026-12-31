package com.hwb.aianswerer

import android.content.Context
import android.graphics.Bitmap
import com.hwb.aianswerer.api.vision.VisionFilterResult
import com.hwb.aianswerer.capture.CaptureCropCoordinator
import com.hwb.aianswerer.capture.ScreenCaptureBackend
import com.hwb.aianswerer.capture.ShizukuCaptureFlow
import com.hwb.aianswerer.capture.ShizukuScreenReader
import com.hwb.aianswerer.config.AppConfig
import com.hwb.aianswerer.config.BankConfig
import com.hwb.aianswerer.models.AIAnswer
import com.hwb.aianswerer.models.CropRect
import com.hwb.aianswerer.ui.components.FWDims
import com.hwb.aianswerer.models.FloatingStatus
import com.hwb.aianswerer.utils.AppLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

// ── Callbacks (called from capture-related coroutines) ────────────────

interface CaptureHandlerCallbacks {
    // ── State reads ────────────────────────────────────────────────────
    fun isRecording(): Boolean
    fun getCropMode(): String?
    fun getSavedCropRect(): CropRect?
    fun getSavedCropRectEach(): CropRect?
    fun isVisionEnabled(): Boolean
    fun isStealthModeEnabled(): Boolean
    fun getFloatButtonSizeDp(): Int
    fun getDensity(): Float

    // ── State writes ───────────────────────────────────────────────────
    fun setSavedCropRect(rect: CropRect?)
    fun setSavedCropRectEach(rect: CropRect?)
    fun setHasContent(has: Boolean)
    fun setCaptureInProgress(enabled: Boolean)
    fun setShowAnswer(show: Boolean)
    fun getCurrentWindowHeightPx(): Float
    fun setCurrentWindowHeightPx(h: Float)

    // ── Window operations ──────────────────────────────────────────────
    fun setFlagSecure(enabled: Boolean)
    fun setWindowAlpha(alpha: Float)
    fun updateWindowPosition()
    fun updateWindowHeight()

    // ── UI feedback ────────────────────────────────────────────────────
    fun showError(message: String)
    fun showToast(message: String)
    fun setStatus(status: FloatingStatus)
    fun setStatusMessage(msg: String?)
    fun getString(resId: Int, vararg args: Any?): String

    // ── Flow control ───────────────────────────────────────────────────
    /** Called when recognition succeeds — text + optional vision result. */
    fun onTextRecognized(text: String, visionResult: VisionFilterResult?)

    /**
     * Captures the current generation token before starting an async direct-VLM call
     * so stale responses can be discarded without mutating generation counters on arrival.
     */
    fun captureCurrentGeneration(): Int = 0

    /**
     * Called when VLM and LLM are the same model and the screenshot was answered directly
     * in a single multimodal call without forwarding a second time.
     */
    fun onDirectAnswersReady(answers: List<AIAnswer>, expectedGeneration: Int? = null) {}

    /** Called for recording captures — delegates directly to coordinator. */
    fun onRecordingBitmap(bitmap: Bitmap)

    /** Increment recording capture count & return current value. */
    fun incRecordingCaptureCount(): Int

    /** Current recording capture count (for status message). */
    fun getRecordingCaptureCount(): Int

    /** Return a reference to the current recording fetch job (for cancel). */
    fun getCurrentFetchJob(): Job?
    fun setCurrentFetchJob(job: Job?)

    /** Clear all answer state for a fresh capture. */
    fun clearAnswers()

    /** Whether image-collection mode is active. */
    fun isImageCollecting(): Boolean

    /**
     * Called to pass recognized screen text to the image collector (multi-image mode, accessibility path).
     */
    fun onImageText(text: String, pageTicket: Long = 0L)

    /** Reserve page order/session at click time. Returns 0 if no reservation is available. */
    fun beginImageCapture(): Long = 0L

    /**
     * Called to pass a screenshot bitmap to the image collector (multi-image mode).
     */
    fun onImageBitmap(bitmap: Bitmap, pageTicket: Long = 0L)

    /** Current image-collection collected count (for status message). */
    fun getImageCollectCount(): Int

    /** Current image-collection capture count (total captured, for status message x/n). */
    fun getImageCaptureCount(): Int
}

// ── Handler ───────────────────────────────────────────────────────────

/**
 * 悬浮窗采集总调度器（普通 / 录制 / 多图采集）。
 *
 * Shizuku 智能读屏与降级流拆分至 [ShizukuCaptureFlow]，
 * 裁剪校验与 [ImageCropActivity] 分发拆分至 [CaptureCropCoordinator]。
 */
class CaptureHandler(
    private val screenCaptureManager: ScreenCaptureBackend?,
    private val pipeline: CapturePipeline,
    private val recorder: RecordingCoordinator,
    private val serviceScope: CoroutineScope,
    private val callbacks: CaptureHandlerCallbacks,
    private val context: Context,
    private val shizukuCaptureBackend: ScreenCaptureBackend? = null,
    private val shizukuScreenReader: ShizukuScreenReader? = null
) {
    private var captureCounter = 0

    private val cropCoordinator = CaptureCropCoordinator(
        context = context,
        serviceScope = serviceScope,
        callbacks = callbacks,
        onProcessBitmap = { bitmap, forceUseVlm -> processBitmap(bitmap, forceUseVlm) }
    )

    private val shizukuFlow = ShizukuCaptureFlow(
        context = context,
        pipeline = pipeline,
        recorder = recorder,
        callbacks = callbacks,
        shizukuCaptureBackend = shizukuCaptureBackend,
        shizukuScreenReader = shizukuScreenReader,
        cropCoordinator = cropCoordinator,
        onResetToIdleHeight = { resetToIdleHeight() }
    )

    companion object {
        /** Wait for Compose recomposition before screenshotting. */
        const val COMPOSE_DELAY_MS = 50L
        /** Wait for FLAG_SECURE to take effect (2 frames @ 60 fps). */
        const val FLAG_SECURE_DELAY_MS = 33L
    }

    // ── Main entry ─────────────────────────────────────────────────────

    fun handleCapture() {
        captureCounter++
        AppLog.enter("CaptureHandler", "handleCapture recording=${callbacks.isRecording()}")

        if (callbacks.isRecording()) {
            handleRecordingMode()
            return
        }
        if (callbacks.isImageCollecting()) {
            handleImageCollectingMode()
            return
        }
        handleNormalMode()
    }

    /** Called when ImageCropActivity result arrives (normal mode). */
    fun handleCroppedImage(imagePath: String, cropRect: CropRect) {
        cropCoordinator.handleCroppedImage(imagePath, cropRect)
    }

    private fun isVisionAllowed(): Boolean =
        callbacks.isVisionEnabled() && !BankConfig.isOfflineOnly()

    // ── Recording branch ──────────────────────────────────────────────

    private fun handleRecordingMode() {
        val maxConcurrency = AppConfig.getMaxConcurrency()
        val activeJobs = recorder.getActiveJobCount()
        if (activeJobs >= maxConcurrency) {
            val msg = context.getString(R.string.recording_concurrency_limit, activeJobs, maxConcurrency)
            callbacks.setStatus(FloatingStatus.Error)
            callbacks.setStatusMessage(msg)
            callbacks.showToast(msg)
            return
        }
        callbacks.setCaptureInProgress(true)
        callbacks.setShowAnswer(false)
        val isShizukuMode = AppConfig.isShizukuModeEnabled()
        val useAccessibilityText = !isShizukuMode && AppConfig.isAccessibilityCaptureMode() && !isVisionAllowed()
        serviceScope.launch {
            delay(COMPOSE_DELAY_MS)
            resetToIdleHeight()
            if (isShizukuMode) {
                if (!shizukuFlow.handleRecordingCapture()) return@launch
            } else if (useAccessibilityText) {
                val screenText = readScreenWithRetry()
                callbacks.setCaptureInProgress(false)
                if (screenText.isNullOrBlank()) {
                    callbacks.showError("屏幕读取失败")
                    return@launch
                }
                if (!pipeline.looksLikeQuestion(screenText)) {
                    callbacks.showError("未识别到题目")
                    return@launch
                }
                if (!callbacks.isRecording()) return@launch
                callbacks.setHasContent(true)
                callbacks.updateWindowHeight()
                callbacks.incRecordingCaptureCount()
                recorder.processText(screenText)
            } else {
                val bitmap = captureScreenWithRetry("Recording")
                if (bitmap == null) {
                    if (AppConfig.isAccessibilityCaptureMode()) {
                        val screenText = readScreenWithRetry()
                        if (screenText.isNullOrBlank()) {
                            callbacks.showError("截图失败且屏幕读取失败")
                            return@launch
                        }
                        if (!pipeline.looksLikeQuestion(screenText)) {
                            callbacks.showError("未识别到题目")
                            return@launch
                        }
                        if (!callbacks.isRecording()) return@launch
                        callbacks.setHasContent(true)
                        callbacks.updateWindowHeight()
                        callbacks.showToast("视觉模型截图失败，已使用屏幕文字")
                        callbacks.incRecordingCaptureCount()
                        recorder.processText(screenText)
                    } else {
                        callbacks.showError("截图失败")
                        return@launch
                    }
                } else {
                    if (!callbacks.isRecording()) {
                        if (!bitmap.isRecycled) bitmap.recycle()
                        return@launch
                    }
                    callbacks.setHasContent(true)
                    callbacks.updateWindowHeight()
                    callbacks.incRecordingCaptureCount()
                    cropCoordinator.dispatchForRecording(bitmap)
                }
            }
            callbacks.setStatus(FloatingStatus.Idle)
            delay(50)
            callbacks.setStatusMessage(
                context.getString(R.string.recording_indicator, callbacks.getRecordingCaptureCount())
            )
        }
    }

    // ── Image collection branch ───────────────────────────────────────

    private fun handleImageCollectingMode() {
        AppLog.enter("CaptureHandler", "handleCapture imageMode #$captureCounter")
        val pageTicket = callbacks.beginImageCapture()
        callbacks.setCaptureInProgress(true)
        callbacks.setShowAnswer(false)
        serviceScope.launch {
            delay(COMPOSE_DELAY_MS)
            resetToIdleHeight()

            val isShizukuMode = AppConfig.isShizukuModeEnabled()
            val useAccessibilityText = !isShizukuMode && AppConfig.isAccessibilityCaptureMode() && !isVisionAllowed()
            if (isShizukuMode) {
                if (!shizukuFlow.handleImageCollectCapture(pageTicket)) return@launch
                callbacks.setStatus(FloatingStatus.Idle)
                delay(50)
                return@launch
            }
            if (useAccessibilityText) {
                val screenText = readScreenWithRetry()
                callbacks.setCaptureInProgress(false)
                if (screenText.isNullOrBlank()) {
                    callbacks.showError("屏幕读取失败")
                    return@launch
                }
                if (!callbacks.isImageCollecting()) return@launch
                callbacks.setHasContent(true)
                callbacks.updateWindowHeight()
                callbacks.onImageText(screenText, pageTicket)
                callbacks.setStatus(FloatingStatus.Idle)
                return@launch
            }

            val bitmap = captureScreenWithRetry("Image collecting")
            if (bitmap == null) {
                if (AppConfig.isAccessibilityCaptureMode()) {
                    val screenText = readScreenWithRetry()
                    if (screenText.isNullOrBlank()) {
                        callbacks.showError("截图失败且屏幕读取失败")
                        return@launch
                    }
                    if (!callbacks.isImageCollecting()) return@launch
                    callbacks.setHasContent(true)
                    callbacks.updateWindowHeight()
                    callbacks.showToast("视觉模型截图失败，已使用屏幕文字")
                    callbacks.onImageText(screenText, pageTicket)
                } else {
                    callbacks.showError("截图失败")
                    return@launch
                }
            } else {
                if (!callbacks.isImageCollecting()) {
                    if (!bitmap.isRecycled) bitmap.recycle()
                    return@launch
                }
                callbacks.setHasContent(true)
                callbacks.updateWindowHeight()
                callbacks.setStatus(FloatingStatus.Recognizing)
                callbacks.setStatusMessage("识别中…")
                cropCoordinator.dispatchForImageCollecting(bitmap, pageTicket)
            }
            callbacks.setStatus(FloatingStatus.Idle)
            delay(50)
        }
    }

    // ── Normal branch ─────────────────────────────────────────────────

    private fun handleNormalMode() {
        val isBusy = callbacks.getCurrentFetchJob()?.isActive == true
        if (isBusy) {
            callbacks.getCurrentFetchJob()?.cancel()
            callbacks.setCurrentFetchJob(null)
            callbacks.setShowAnswer(false)
            callbacks.setStatus(FloatingStatus.Idle)
            callbacks.setStatusMessage(null)
            return
        }

        callbacks.getCurrentFetchJob()?.cancel()
        callbacks.clearAnswers()
        val job = serviceScope.launch {
            val wasStealth = callbacks.isStealthModeEnabled()
            try {
                callbacks.setShowAnswer(false)
                callbacks.setStatus(FloatingStatus.Idle)

                if (AppConfig.isShizukuModeEnabled()) {
                    shizukuFlow.handleNormalCapture(wasStealth)
                    return@launch
                }

                if (AppConfig.isAccessibilityCaptureMode()) {
                    handleAccessibilityCapture()
                    return@launch
                }

                if (screenCaptureManager?.isReady != true) {
                    callbacks.showError("截图权限未授权，请在主页重新点击\"进入答题模式\"")
                    return@launch
                }

                AppLog.d("CaptureHandler", "starting captureScreen…")
                callbacks.setCaptureInProgress(true)
                delay(COMPOSE_DELAY_MS)
                resetToIdleHeight()

                val bitmap = try {
                    callbacks.setWindowAlpha(0f)
                    callbacks.setFlagSecure(enabled = false)
                    delay(FLAG_SECURE_DELAY_MS)
                    withTimeout(8_000L) {
                        screenCaptureManager.captureScreen()
                    }
                } finally {
                    if (wasStealth) { callbacks.setFlagSecure(enabled = true) }
                    callbacks.setWindowAlpha(if (wasStealth) Constants.STEALTH_ALPHA else Constants.VISIBLE_ALPHA)
                    callbacks.setCaptureInProgress(false)
                }

                AppLog.d("CaptureHandler", "captureScreen done")
                callbacks.setHasContent(true)
                callbacks.updateWindowHeight()
                cropCoordinator.dispatchForNormal(bitmap)
            } catch (_: kotlinx.coroutines.TimeoutCancellationException) {
                callbacks.setStatus(FloatingStatus.Idle)
                callbacks.setStatusMessage(null)
                callbacks.showToast("截图超时，请重试")
            } catch (e: CancellationException) {
                callbacks.setStatus(FloatingStatus.Idle)
                callbacks.setStatusMessage(null)
                throw e
            } catch (e: Exception) {
                callbacks.showError("操作失败: ${e.message ?: ""}")
            }
        }
        callbacks.setCurrentFetchJob(job)
    }

    // ── Shared capture helpers ────────────────────────────────────────

    private fun resetToIdleHeight() {
        val idleH = callbacks.getFloatButtonSizeDp() * callbacks.getDensity() +
            FWDims.idleHeightPaddingDp.value * callbacks.getDensity()
        callbacks.setCurrentWindowHeightPx(idleH)
        callbacks.updateWindowPosition()
    }

    /** 录制与多图模式共用的 2 次重试 MediaProjection 隐身截图。 */
    private suspend fun captureScreenWithRetry(logLabel: String): Bitmap? {
        val wasStealth = callbacks.isStealthModeEnabled()
        return try {
            callbacks.setWindowAlpha(0f)
            callbacks.setFlagSecure(enabled = false)
            delay(FLAG_SECURE_DELAY_MS)
            var bitmap = try {
                screenCaptureManager?.captureScreen()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.w("CaptureHandler", "$logLabel capture attempt 1 failed: ${e.message}")
                null
            }
            if (bitmap == null) {
                delay(300)
                bitmap = try {
                    screenCaptureManager?.captureScreen()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    AppLog.w("CaptureHandler", "$logLabel capture attempt 2 failed: ${e.message}")
                    null
                }
            }
            bitmap
        } finally {
            if (wasStealth) { callbacks.setFlagSecure(enabled = true) }
            callbacks.setWindowAlpha(if (wasStealth) Constants.STEALTH_ALPHA else Constants.VISIBLE_ALPHA)
            callbacks.setCaptureInProgress(false)
        }
    }

    // ── Accessibility ──────────────────────────────────────────────────

    private suspend fun handleAccessibilityCapture() {
        callbacks.setStatus(FloatingStatus.Recognizing)
        callbacks.setStatusMessage("正在读取屏幕…")
        delay(COMPOSE_DELAY_MS)

        val screenText = readScreenWithRetry()
        if (screenText.isNullOrBlank()) {
            val enabled = ScreenReaderService.isAccessibilityServiceEnabled(context)
            val msg = when {
                !enabled -> "无障碍服务未启用"
                !ScreenReaderService.isActive -> "无障碍服务已启用但未连接，请在系统设置中关闭后重新开启"
                else -> "无法读取屏幕内容，请确保当前页面有可见文字"
            }
            callbacks.showError(msg)
            return
        }
        val hasQuestionText = pipeline.looksLikeQuestion(screenText)

        if (isVisionAllowed() && screenCaptureManager?.isReady == true) {
            callbacks.setCaptureInProgress(true)
            callbacks.setStatus(FloatingStatus.Capturing)
            delay(COMPOSE_DELAY_MS)
            val wasStealth = callbacks.isStealthModeEnabled()
            val bitmap = try {
                callbacks.setWindowAlpha(0f)
                callbacks.setFlagSecure(enabled = false)
                delay(FLAG_SECURE_DELAY_MS)
                screenCaptureManager.captureScreen()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.w("CaptureHandler", "Accessibility+VLM capture failed: ${e.message}")
                null
            } finally {
                if (wasStealth) { callbacks.setFlagSecure(enabled = true) }
                callbacks.setWindowAlpha(if (wasStealth) Constants.STEALTH_ALPHA else Constants.VISIBLE_ALPHA)
                callbacks.setCaptureInProgress(false)
            }
            if (bitmap != null) {
                processBitmapWithVlm(bitmap)
            } else if (hasQuestionText) {
                callbacks.setStatusMessage("识别完成")
                callbacks.onTextRecognized(screenText, null)
            } else {
                callbacks.showError("截图失败，且未识别到题目文本")
            }
        } else {
            if (!hasQuestionText) {
                callbacks.showError("未识别到题目")
                return
            }
            callbacks.setStatusMessage("识别完成")
            callbacks.onTextRecognized(screenText, null)
        }
    }

    private suspend fun readScreenWithRetry(): String? {
        delay(100)
        var text = ScreenReaderService.readScreenText()
        if (text.isNullOrBlank()) {
            delay(500)
            text = ScreenReaderService.readScreenText()
        }
        return text
    }

    // ── Recognition dispatch ───────────────────────────────────────────

    private suspend fun processBitmap(bitmap: Bitmap, forceUseVlm: Boolean? = null) {
        try {
            // 仅本地离线模式下跳过云端 VLM，强制走本地 OCR 查题库；混合模式下同模型 VLM 直答按用户配置正常执行
            val useVlm = if (BankConfig.isOfflineOnly()) false else (forceUseVlm ?: AppConfig.isVisionEnabled())
            if (useVlm) {
                processBitmapWithVlm(bitmap)
            } else {
                processBitmapWithOcr(bitmap)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            callbacks.showError("识别失败: ${e.message ?: ""}")
        }
    }

    private suspend fun processBitmapWithOcr(bitmap: Bitmap) {
        callbacks.setStatus(FloatingStatus.Recognizing)
        callbacks.setStatusMessage("识别中…")

        pipeline.recognizeOcr(bitmap)
            .onSuccess { recognizedText ->
                bitmap.recycle()
                callbacks.setStatusMessage("识别完成")
                if (!pipeline.looksLikeQuestion(recognizedText)) {
                    callbacks.showError("未识别到题目")
                    return
                }
                callbacks.onTextRecognized(recognizedText, null)
            }
            .onFailure { error ->
                bitmap.recycle()
                callbacks.showError("识别失败: ${error.message ?: ""}")
            }
    }

    private suspend fun processBitmapWithVlm(bitmap: Bitmap) {
        if (AppConfig.isVlmSameAsLlm()) {
            val expectedGen = callbacks.captureCurrentGeneration()
            callbacks.setStatus(FloatingStatus.GettingAnswer)
            callbacks.setStatusMessage("视觉模型直接答题中…")
            pipeline.askVlmDirect(bitmap, AppConfig.getQuestionTypes())
                .onSuccess { answers ->
                    bitmap.recycle()
                    if (answers.isEmpty()) {
                        callbacks.showError("未识别到题目")
                        return
                    }
                    callbacks.onDirectAnswersReady(answers, expectedGen)
                }
                .onFailure { e ->
                    AppLog.w("CaptureHandler", "VLM直答失败，降级为OCR模式", e)
                    callbacks.setStatusMessage("视觉模型失败，降级为OCR…")
                    processBitmapWithOcr(bitmap)
                }
            return
        }

        callbacks.setStatus(FloatingStatus.Recognizing)
        callbacks.setStatusMessage("视觉模型分析中…")

        pipeline.recognizeVlm(bitmap)
            .onSuccess { filter ->
                bitmap.recycle()
                if (!filter.hasQuestions) {
                    callbacks.showError("未识别到题目")
                    return
                }
                callbacks.setStatusMessage(
                    if (filter.questionCount > 1) "检测到 ${filter.questionCount} 道题目"
                    else "检测到题目"
                )
                if (filter.extractedText.isBlank()) {
                    callbacks.showError("视觉模型未提取到文本")
                    return
                }
                callbacks.onTextRecognized(filter.extractedText, filter)
            }
            .onFailure { e ->
                AppLog.w("CaptureHandler", "VLM分析失败，降级为OCR模式", e)
                callbacks.setStatusMessage("视觉模型失败，降级为OCR…")
                processBitmapWithOcr(bitmap)
            }
    }
}
