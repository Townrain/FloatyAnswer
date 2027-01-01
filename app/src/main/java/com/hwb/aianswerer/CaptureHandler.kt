package com.hwb.aianswerer

import android.content.Context
import android.graphics.Bitmap
import com.hwb.aianswerer.api.vision.VisionFilterResult
import com.hwb.aianswerer.capture.CaptureCropCoordinator
import com.hwb.aianswerer.capture.ScreenCaptureBackend
import com.hwb.aianswerer.capture.ShizukuCaptureFlow
import com.hwb.aianswerer.capture.ShizukuScreenReader
import com.hwb.aianswerer.capture.CaptureRequest
import com.hwb.aianswerer.capture.CaptureWindow
import com.hwb.aianswerer.config.CaptureChannel
import com.hwb.aianswerer.config.AppConfig
import com.hwb.aianswerer.config.BankConfig
import com.hwb.aianswerer.models.AIAnswer
import com.hwb.aianswerer.models.CropRect
import com.hwb.aianswerer.ui.components.FWDims
import com.hwb.aianswerer.models.FloatingStatus
import com.hwb.aianswerer.utils.AppLog
import com.hwb.aianswerer.utils.ImageCropUtil
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.TimeoutCancellationException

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

    /** 会话标识随采集范围、通道、录制和多图会话变化，供裁剪页原样返回。 */
    fun captureSessionId(): String = ""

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
    private val shizukuScreenReader: ShizukuScreenReader? = null,
    rootCaptureBackend: ScreenCaptureBackend? = null,
    private val rootCaptureBackendProvider: () -> ScreenCaptureBackend? = { rootCaptureBackend }
) {
    private var captureCounter = 0

    private val cropCoordinator = CaptureCropCoordinator(
        context = context,
        callbacks = callbacks,
        onProcessBitmap = ::processBitmap
    )

    private val captureWindow = CaptureWindow(callbacks, cropCoordinator::hasPendingCrop)

    private val shizukuFlow = ShizukuCaptureFlow(
        context = context,
        pipeline = pipeline,
        recorder = recorder,
        callbacks = callbacks,
        shizukuCaptureBackend = shizukuCaptureBackend,
        shizukuScreenReader = shizukuScreenReader,
        cropCoordinator = cropCoordinator,
        captureWindow = captureWindow,
        onResetToIdleHeight = { resetToIdleHeight() }
    )

    companion object {
        /** Wait for Compose recomposition before screenshotting. */
        const val COMPOSE_DELAY_MS = 50L
        /** Wait for FLAG_SECURE to take effect (2 frames @ 60 fps). */
        const val FLAG_SECURE_DELAY_MS = 33L
    }

    // ── Main entry ─────────────────────────────────────────────────────

    private val pendingCaptures = mutableSetOf<Job>()
    private var preparingCrop: Job? = null

    /** Called on the service main thread when the user changes capture session or area. */
    fun cancelPendingCaptures() {
        cropCoordinator.cancelPendingCrop()
        callbacks.getCurrentFetchJob()?.takeIf { it in pendingCaptures }?.let {
            callbacks.setCurrentFetchJob(null)
            resetCancelledCapture()
        }
        pendingCaptures.toList().forEach { it.cancel() }
    }

    private fun resetCancelledCapture() {
        callbacks.setStatus(FloatingStatus.Idle)
        callbacks.setStatusMessage(null)
        callbacks.setHasContent(false)
    }

    private fun launchCapture(
        request: CaptureRequest,
        fromCropResult: Boolean = false,
        block: suspend () -> Unit
    ): Job {
        val job = serviceScope.launch(start = CoroutineStart.LAZY) {
            request.ensureCurrent()
            block()
        }
        pendingCaptures.add(job)
        if (!fromCropResult && request.needsCropSelection) preparingCrop = job
        val normal = !request.recording && !request.collecting
        if (normal) callbacks.setCurrentFetchJob(job)
        callbacks.setCaptureInProgress(true)
        job.invokeOnCompletion { cause ->
            pendingCaptures.remove(job)
            if (preparingCrop === job) preparingCrop = null
            // 旧任务迟到的清理不能覆盖下一次采集或新录制的界面。
            if (normal && callbacks.getCurrentFetchJob() === job) {
                callbacks.setCurrentFetchJob(null)
                if (cause is CancellationException) resetCancelledCapture()
            }
            if (pendingCaptures.isEmpty()) callbacks.setCaptureInProgress(false)
        }
        job.start()
        return job
    }

    fun handleCapture() {
        // 裁剪页已打开时直接拉回并拦截连点，避免截到正在显示的裁剪页。
        if (cropCoordinator.resumePendingCrop()) {
            callbacks.showToast(context.getString(R.string.crop_pending))
            return
        }
        // 批量模式（录制/多图）下正在准备裁剪时拦截连点，避免预占多图页码；
        // 普通模式在裁剪页弹出前保留再次点击取消耗时截图（如 Root 冷启动）的能力。
        val batchMode = callbacks.isRecording() || callbacks.isImageCollecting()
        val activePreparingCrop = preparingCrop?.takeIf { it.isActive }
        if (activePreparingCrop != null && (batchMode || callbacks.getCurrentFetchJob() !== activePreparingCrop)) {
            callbacks.showToast(context.getString(R.string.crop_pending))
            return
        }
        captureCounter++
        val request = CaptureRequest(callbacks)
        AppLog.enter("CaptureHandler", "handleCapture recording=${request.recording}")
        when {
            request.recording -> handleRecordingMode(request)
            request.collecting -> handleImageCollectingMode(request)
            else -> handleNormalMode(request)
        }
    }

    internal fun takePendingCrop(path: String): Boolean = cropCoordinator.takePendingCrop(path)

    /** Called when ImageCropActivity result arrives (normal mode). */
    fun handleCroppedImage(imagePath: String, cropRect: CropRect) {
        callbacks.getCurrentFetchJob()?.cancel()
        val request = CaptureRequest(callbacks)
        launchCapture(request, fromCropResult = true) {
            cropCoordinator.handleCroppedImage(request, imagePath, cropRect)
        }.invokeOnCompletion { ImageCropUtil.deleteTempFile(imagePath) }
    }

    private fun isVisionAllowed(): Boolean =
        callbacks.isVisionEnabled() && !BankConfig.isOfflineOnly()

    private fun backendFor(request: CaptureRequest): ScreenCaptureBackend? =
        if (request.channel == CaptureChannel.ROOT) rootCaptureBackendProvider() else screenCaptureManager

    private fun rootUnavailableMessage(): String = context.getString(R.string.root_capture_unavailable)

    // ── Recording and image collection ─────────────────────────────────

    private fun handleRecordingMode(request: CaptureRequest) {
        val maxConcurrency = AppConfig.getMaxConcurrency()
        val activeJobs = recorder.getActiveJobCount()
        if (activeJobs >= maxConcurrency) {
            val msg = context.getString(R.string.recording_concurrency_limit, activeJobs, maxConcurrency)
            callbacks.setStatus(FloatingStatus.Error)
            callbacks.setStatusMessage(msg)
            callbacks.showToast(msg)
            return
        }
        callbacks.setShowAnswer(false)
        launchCapture(request) {
            delay(COMPOSE_DELAY_MS)
            request.ensureCurrent()
            resetToIdleHeight()
            if (request.channel == CaptureChannel.SHIZUKU) {
                if (!shizukuFlow.handleRecordingCapture(request)) return@launchCapture
            } else if (!captureBatch(request)) {
                return@launchCapture
            }
            callbacks.setStatus(FloatingStatus.Idle)
            delay(50)
            request.ensureCurrent()
            callbacks.setStatusMessage(
                context.getString(R.string.recording_indicator, callbacks.getRecordingCaptureCount())
            )
        }
    }

    private fun handleImageCollectingMode(request: CaptureRequest) {
        AppLog.enter("CaptureHandler", "handleCapture imageMode #$captureCounter")
        val pageTicket = callbacks.beginImageCapture()
        callbacks.setShowAnswer(false)
        launchCapture(request) {
            delay(COMPOSE_DELAY_MS)
            request.ensureCurrent()
            resetToIdleHeight()
            if (request.channel == CaptureChannel.SHIZUKU) {
                if (!shizukuFlow.handleImageCollectCapture(request, pageTicket)) return@launchCapture
            } else if (!captureBatch(request, pageTicket)) {
                return@launchCapture
            }
            callbacks.setStatus(FloatingStatus.Idle)
        }
    }

    private suspend fun captureBatch(request: CaptureRequest, pageTicket: Long = 0L): Boolean {
        val useText = request.accessibility && !isVisionAllowed()
        val root = request.channel == CaptureChannel.ROOT
        val backend = backendFor(request)
        if (root && backend?.isReady != true) {
            callbacks.showError(rootUnavailableMessage())
            return false
        }

        val bitmap = if (useText || backend == null) null else captureBatchFrame(request, backend)
        if (bitmap == null) {
            if (!request.accessibility) {
                // Root errors are reported at the source. Never fall back to another channel.
                if (!root) callbacks.showError("截图失败")
                return false
            }
            val text = readScreenWithRetry(request)
            if (text.isNullOrBlank()) {
                callbacks.showError(if (useText) "屏幕读取失败" else "截图失败且屏幕读取失败")
                return false
            }
            if (request.recording && !pipeline.looksLikeQuestion(text)) {
                callbacks.showError("未识别到题目")
                return false
            }
            callbacks.setHasContent(true)
            callbacks.updateWindowHeight()
            if (!useText) callbacks.showToast("视觉模型截图失败，已使用屏幕文字")
            if (request.recording) {
                callbacks.incRecordingCaptureCount()
                recorder.processText(text)
            } else {
                callbacks.onImageText(text, pageTicket)
            }
            return true
        }

        callbacks.setHasContent(true)
        callbacks.updateWindowHeight()
        if (request.recording) {
            callbacks.incRecordingCaptureCount()
            cropCoordinator.dispatchForRecording(bitmap)
        } else {
            callbacks.setStatus(FloatingStatus.Recognizing)
            callbacks.setStatusMessage("识别中…")
            cropCoordinator.dispatchForImageCollecting(bitmap, pageTicket)
        }
        return true
    }

    /** Retry MediaProjection once. Root failures must not launch a second access request. */
    private suspend fun captureBatchFrame(request: CaptureRequest, backend: ScreenCaptureBackend): Bitmap? {
        val root = request.channel == CaptureChannel.ROOT
        repeat(if (root) 1 else 2) { attempt ->
            if (attempt > 0) delay(300)
            try {
                return captureWindow.capture(request, backend)
            } catch (_: TimeoutCancellationException) {
                request.ensureCurrent()
                if (root) callbacks.showError("截图超时，请重试")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                request.ensureCurrent()
                AppLog.w("CaptureHandler", "Capture attempt ${attempt + 1} failed: ${e.message}")
                if (root) callbacks.showError(e.message ?: "截图失败")
            }
        }
        return null
    }

    // ── Normal branch ─────────────────────────────────────────────────

    private fun handleNormalMode(request: CaptureRequest) {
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
        launchCapture(request) {
            try {
                callbacks.setShowAnswer(false)
                callbacks.setStatus(FloatingStatus.Idle)

                if (request.channel == CaptureChannel.SHIZUKU) {
                    shizukuFlow.handleNormalCapture(request)
                    return@launchCapture
                }

                val isRootMode = request.channel == CaptureChannel.ROOT
                if (request.accessibility) {
                    handleAccessibilityCapture(request)
                    return@launchCapture
                }

                val captureBackend = backendFor(request)
                if (captureBackend?.isReady != true) {
                    callbacks.showError(
                        if (isRootMode) rootUnavailableMessage()
                        else "截图权限未授权，请在主页重新点击\"进入答题模式\""
                    )
                    return@launchCapture
                }

                AppLog.d("CaptureHandler", "starting captureScreen…")
                delay(COMPOSE_DELAY_MS)
                request.ensureCurrent()
                resetToIdleHeight()
                val bitmap = captureWindow.capture(request, captureBackend)
                AppLog.d("CaptureHandler", "captureScreen done")
                callbacks.setHasContent(true)
                callbacks.updateWindowHeight()
                cropCoordinator.dispatchForNormal(request, bitmap)
            } catch (_: TimeoutCancellationException) {
                request.ensureCurrent()
                callbacks.setStatus(FloatingStatus.Idle)
                callbacks.setStatusMessage(null)
                callbacks.showToast("截图超时，请重试")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                request.ensureCurrent()
                val msg = if (request.channel == CaptureChannel.ROOT) {
                    e.message?.takeIf { it.isNotBlank() } ?: rootUnavailableMessage()
                } else {
                    "操作失败: ${e.message ?: ""}"
                }
                callbacks.showError(msg)
            }
        }
    }

    // ── Shared capture helpers ────────────────────────────────────────

    private fun resetToIdleHeight() {
        val idleH = callbacks.getFloatButtonSizeDp() * callbacks.getDensity() +
            FWDims.idleHeightPaddingDp.value * callbacks.getDensity()
        callbacks.setCurrentWindowHeightPx(idleH)
        callbacks.updateWindowPosition()
    }

    // ── Accessibility ──────────────────────────────────────────────────

    private suspend fun handleAccessibilityCapture(request: CaptureRequest) {
        callbacks.setStatus(FloatingStatus.Recognizing)
        callbacks.setStatusMessage("正在读取屏幕…")
        delay(COMPOSE_DELAY_MS)

        val screenText = readScreenWithRetry(request)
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

        val captureBackend = screenCaptureManager
        if (isVisionAllowed() && captureBackend?.isReady == true) {
            callbacks.setStatus(FloatingStatus.Capturing)
            delay(COMPOSE_DELAY_MS)
            val bitmap = try {
                captureWindow.capture(request, captureBackend)
            } catch (_: TimeoutCancellationException) {
                request.ensureCurrent()
                null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                request.ensureCurrent()
                AppLog.w("CaptureHandler", "Accessibility+VLM capture failed: ${e.message}")
                null
            }
            if (bitmap != null) {
                // 无障碍读屏模式下范围设置不可用，沿用该模式的整屏视觉识别。
                try {
                    processBitmap(request, bitmap, forceUseVlm = true)
                } finally {
                    if (!bitmap.isRecycled) bitmap.recycle()
                }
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

    private suspend fun readScreenWithRetry(request: CaptureRequest): String? {
        delay(100)
        request.ensureCurrent()
        var text = ScreenReaderService.readScreenText()
        if (text.isNullOrBlank()) {
            delay(500)
            request.ensureCurrent()
            text = ScreenReaderService.readScreenText()
        }
        request.ensureCurrent()
        return text
    }

    // ── Recognition dispatch ───────────────────────────────────────────

    private suspend fun processBitmap(request: CaptureRequest, bitmap: Bitmap, forceUseVlm: Boolean?) {
        try {
            request.ensureCurrent()
            // 仅本地离线模式下跳过云端 VLM，强制走本地 OCR 查题库；混合模式下同模型 VLM 直答按用户配置正常执行
            val useVlm = if (BankConfig.isOfflineOnly()) false else (forceUseVlm ?: AppConfig.isVisionEnabled())
            if (useVlm) {
                processBitmapWithVlm(request, bitmap)
            } else {
                processBitmapWithOcr(request, bitmap)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            request.ensureCurrent()
            callbacks.showError("识别失败: ${e.message ?: ""}")
        }
    }

    private suspend fun processBitmapWithOcr(request: CaptureRequest, bitmap: Bitmap) {
        callbacks.setStatus(FloatingStatus.Recognizing)
        callbacks.setStatusMessage("识别中…")

        pipeline.recognizeOcr(bitmap)
            .also { request.ensureCurrent() }
            .onSuccess { recognizedText ->
                callbacks.setStatusMessage("识别完成")
                if (!pipeline.looksLikeQuestion(recognizedText)) {
                    callbacks.showError("未识别到题目")
                    return
                }
                callbacks.onTextRecognized(recognizedText, null)
            }
            .onFailure { error ->
                if (error is CancellationException) throw error
                callbacks.showError("识别失败: ${error.message ?: ""}")
            }
    }

    private suspend fun processBitmapWithVlm(request: CaptureRequest, bitmap: Bitmap) {
        if (AppConfig.isVlmSameAsLlm()) {
            val expectedGen = callbacks.captureCurrentGeneration()
            callbacks.setStatus(FloatingStatus.GettingAnswer)
            callbacks.setStatusMessage("视觉模型直接答题中…")
            pipeline.askVlmDirect(bitmap, AppConfig.getQuestionTypes())
                .also { request.ensureCurrent() }
                .onSuccess { answers ->
                    if (answers.isEmpty()) {
                        callbacks.showError("未识别到题目")
                        return
                    }
                    callbacks.onDirectAnswersReady(answers, expectedGen)
                }
                .onFailure { e ->
                    if (e is CancellationException) throw e
                    AppLog.w("CaptureHandler", "VLM直答失败，降级为OCR模式", e)
                    callbacks.setStatusMessage("视觉模型失败，降级为OCR…")
                    processBitmapWithOcr(request, bitmap)
                }
            return
        }

        callbacks.setStatus(FloatingStatus.Recognizing)
        callbacks.setStatusMessage("视觉模型分析中…")

        pipeline.recognizeVlm(bitmap)
            .also { request.ensureCurrent() }
            .onSuccess { filter ->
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
                if (e is CancellationException) throw e
                AppLog.w("CaptureHandler", "VLM分析失败，降级为OCR模式", e)
                callbacks.setStatusMessage("视觉模型失败，降级为OCR…")
                processBitmapWithOcr(request, bitmap)
            }
    }
}
