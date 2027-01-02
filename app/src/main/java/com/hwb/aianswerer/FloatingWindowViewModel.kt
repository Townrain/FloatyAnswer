package com.hwb.aianswerer

import android.graphics.Bitmap
import android.widget.Toast
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.ViewModel
import com.hwb.aianswerer.api.vision.VisionFilterResult
import com.hwb.aianswerer.bank.AnswerSource
import com.hwb.aianswerer.bank.BankRepository
import com.hwb.aianswerer.bank.BankSaveBackHelper
import com.hwb.aianswerer.config.AppConfig
import com.hwb.aianswerer.config.BankConfig
import com.hwb.aianswerer.models.AIAnswer
import com.hwb.aianswerer.models.CropRect
import com.hwb.aianswerer.models.FollowUpTurn
import com.hwb.aianswerer.models.buildAutoCopyText
import com.hwb.aianswerer.models.formatAnswerWithConfig
import com.hwb.aianswerer.models.toPureCopyAnswer
import com.hwb.aianswerer.models.FloatingStatus
import com.hwb.aianswerer.models.AudioHealthState
import com.hwb.aianswerer.utils.AppLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.cancel
import java.util.UUID

class FloatingWindowViewModel : ViewModel() {

    // ===== ServiceContext =====
    /** Bridge between ViewModel and Service for operations that require platform/context.
     *
     *  Window operations are now per-window via FloatingWindowManager.
     *  Removed: updateWindowPosition, updateWindowHeight, getCurrentWindowHeightPx,
     *  setCurrentWindowHeightPx, updateFloatingWindowHeight — 3-window arch manages
     *  window geometry independently per window. */
    interface ServiceContext {
        fun showToast(msg: String)
        fun getString(id: Int): String
        fun getString(id: Int, vararg args: Any): String
        fun showErrorToUser(message: String)
        fun copyToClipboard(text: String): Boolean
        fun isLeftSide(): Boolean
        fun getDensity(): Float
        fun setFlagSecure(enabled: Boolean)
        fun setWindowAlpha(alpha: Float)
        fun animateWindowX(targetX: Float, animated: Boolean)
        fun setHasContent(has: Boolean)
        fun onRecordingBitmap(bitmap: Bitmap)
        fun onImageText(text: String)
        fun onImageBitmap(bitmap: Bitmap)
        fun onCaptureSessionChanged() {}
        fun beginImageCapture(): Long = 0L
        fun onImageTextWithTicket(text: String, pageTicket: Long) = onImageText(text)
        fun onImageBitmapWithTicket(bitmap: Bitmap, pageTicket: Long) = onImageBitmap(bitmap)
        fun onRecordingSessionIdle() {}
    }

    private var ctx: ServiceContext? = null
    private val vmScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    var answerFetcher: AnswerFetcher? = null
    var recordingCoordinator: RecordingCoordinator? = null

    // ===== Generation counter (S3/M8) =====
    // 每次发起新捕获/新录制时递增；旧异步结果回调时校验代次，不匹配则丢弃
    @Volatile private var captureGeneration = 0
    @Volatile private var recordingGeneration = 0
    @Volatile private var followUpGeneration = 0
    @Volatile private var answerDisplayGeneration = 0
    @Volatile private var recordingDisplayGeneration = 0

    private fun nextGeneration(): Int = ++captureGeneration
    private fun isCurrentGeneration(gen: Int): Boolean = gen == captureGeneration
    private fun nextAnswerDisplayGeneration(): Int = ++answerDisplayGeneration
    private fun isCurrentAnswerDisplayGeneration(gen: Int): Boolean = gen == answerDisplayGeneration


    fun initialize(context: ServiceContext) { ctx = context }

    /** Invalidates asynchronous answer callbacks when the currently displayed card is dismissed. */
    fun invalidateAnswerDisplay() {
        nextAnswerDisplayGeneration()
        isAudioSubmitting.value = false
        audioSubmitError.value = null
    }

    // ===== Compose state =====
    var answerText = mutableStateOf<String?>(null)
    var showAnswer = mutableStateOf(false)
    var statusMessage = mutableStateOf<String?>(null)
    var floatingStatus = mutableStateOf<FloatingStatus>(FloatingStatus.Idle)
    var isAudioMode = mutableStateOf(false)
    var isAudioListening = mutableStateOf(false)
    var isAudioFinalizing = mutableStateOf(false)
    var audioHealthState = mutableStateOf(AudioHealthState.SILENT_IDLE)
    var audioTranscript = mutableStateOf("")
    var audioTranscriptEditor = mutableStateOf("")
    var isAudioQuestion = mutableStateOf(false)
    var isAudioSubmitting = mutableStateOf(false)
    var audioSubmitError = mutableStateOf<String?>(null)

    // ===== Window geometry =====
    var isArcExpanded = false
    var hasContent = false
    var currentWindowHeightPx = 0f
    var currentWindowWidthPx = 0f
    var measuredContentHeightPx = 0f
    var captureInProgress = false

    var displayWindowX = mutableFloatStateOf(0f)
    var windowXAnimJob: Job? = null
    var floatOffsetX = mutableFloatStateOf(0f)
    var floatOffsetY = mutableFloatStateOf(200f)

    // ===== Crop state =====
    internal var captureSessionId = UUID.randomUUID().toString()
        private set
    private var captureSettingsVersion = AppConfig.captureSettingsVersion
    var cropMode = AppConfig.CROP_MODE_FULL
    @Volatile var savedCropRect: CropRect? = null
    @Volatile var savedCropRectEach: CropRect? = null

    // ===== Network =====
    var currentFetchJob: Job? = null

    // ===== Recording mode state =====
    var isRecording = mutableStateOf(false)
    var recordingCaptureCount = mutableStateOf(0)
    var isProcessingRecording = mutableStateOf(false)
    var recordingProcessedCount = mutableStateOf(0)
    var recordingAnswers = mutableStateOf<List<Pair<Int, String>>>(emptyList())
    var recordingCopyTexts = mutableStateOf<List<Pair<Int, String>>>(emptyList())
    var recordingSkippedCount = mutableStateOf(0)
    var recordingFailedCount = mutableStateOf(0)

    // ===== Image collection mode state =====
    var isImageCollecting = mutableStateOf(false)
    var imageCollectCount = mutableStateOf(0)
    /** 已进站截图总数（含识别中/失败的），用于 x/n 显示 */
    var imageCaptureCount = mutableStateOf(0)
    var isProcessingImages = mutableStateOf(false)
    /** P0-5: 多图结果展示期 — stop 后至关闭/新答题前；普通答题/录制会复位，
     *   header 据此区分多图答案卡（用进站截图数）与普通答案卡（用答案数） */
    var isImageResultActive = mutableStateOf(false)

    // ===== Paginated answers =====
    var paginatedAnswers = mutableStateOf<List<Pair<Int, String>>>(emptyList())
    var paginatedCopyTexts = mutableStateOf<List<Pair<Int, String>>>(emptyList())

    // ===== Local question bank answer metadata & cloud retry =====
    /** 各展示位（1-based 序号）对应的本地题库来源徽标文案（如 1 -> "题库精确"），不改变 paginatedAnswers/recordingAnswers 类型。 */
    var answerSourceBadges = mutableStateOf<Map<Int, String>>(emptyMap())
    /** 当前答案是否支持一键「改用主模型重答」。 */
    var canRetryWithMainModel = mutableStateOf(false)
    /** 当前是否正在执行「改用主模型重答」（供 Window D 展示内联加载态）。 */
    var isRetryingWithMainModel = mutableStateOf(false)
    /** 「改用主模型重答」失败时的内联错误提示（Window D 展开期间可直接展示）。 */
    var retryError = mutableStateOf<String?>(null)
    /** 当前展示中已执行过「存入本地题库」的展示位序号（1-based）集合。 */
    var savedBankQuestionNums = mutableStateOf<Set<Int>>(emptySet())
    /** 与当前展示卡片（1-based 展示位）一一对应的原始 AIAnswer 列表（兼容一图多题共用题号）。 */
    private var lastDisplayedAiAnswersBySlot: Map<Int, List<AIAnswer>> = emptyMap()
    private val savingSlots = mutableSetOf<Int>()
    private var lastRecognizedText: String? = null
    private var lastVisionResult: VisionFilterResult? = null

    fun clearAnswerSourceMetadata() {
        isAudioQuestion.value = false
        isAudioSubmitting.value = false
        audioSubmitError.value = null
        answerSourceBadges.value = emptyMap()
        canRetryWithMainModel.value = false
        isRetryingWithMainModel.value = false
        retryError.value = null
        savedBankQuestionNums.value = emptySet()
        lastDisplayedAiAnswersBySlot = emptyMap()
        savingSlots.clear()
        lastRecognizedText = null
        lastVisionResult = null
    }

    /** 将悬浮窗中指定展示位（1-based）的解答一键存入本地题库（支持普通、多图与录题一图多题模式）。 */
    fun saveQuestionToLocalBank(slotNum: Int) {
        if (slotNum in savedBankQuestionNums.value) {
            ctx?.showToast("该题目已存入本地题库")
            return
        }
        if (slotNum in savingSlots) return
        val targets = lastDisplayedAiAnswersBySlot[slotNum]
            ?: recordingCoordinator?.getStoredAiAnswers(slotNum).orEmpty()
        if (targets.isEmpty()) {
            ctx?.showToast("当前题目数据不可用，无法存入题库")
            return
        }
        savingSlots.add(slotNum)
        val gen = captureGeneration
        val displayGen = answerDisplayGeneration
        vmScope.launch {
            try {
                val outcome = withContext(Dispatchers.IO) {
                    runCatching {
                        val repo = BankRepository.getInstance()
                        var insertedCount = 0
                        var duplicateCount = 0
                        var bankName = BankSaveBackHelper.DEFAULT_COLLECTION_BANK_NAME
                        var firstError: String? = null
                        for (ans in targets) {
                            val res = BankSaveBackHelper.saveAiAnswer(repo, ans)
                            bankName = res.bankName
                            if (res.inserted) insertedCount++
                            else if (res.alreadyExisted) duplicateCount++
                            else if (firstError == null) firstError = res.errorMessage
                        }
                        Triple(bankName, insertedCount to duplicateCount, firstError)
                    }
                }
                if (!isCurrentGeneration(gen) || !isCurrentAnswerDisplayGeneration(displayGen)) return@launch
                outcome.fold(
                    onSuccess = { (bankName, counts, err) ->
                        val (inserted, dupes) = counts
                        when {
                            inserted > 0 -> {
                                savedBankQuestionNums.value = savedBankQuestionNums.value + slotNum
                                ctx?.showToast("已存入「$bankName」")
                            }
                            dupes > 0 -> {
                                savedBankQuestionNums.value = savedBankQuestionNums.value + slotNum
                                ctx?.showToast("题目已存在于「$bankName」")
                            }
                            else -> {
                                ctx?.showToast(err ?: "存入本地题库失败")
                            }
                        }
                    },
                    onFailure = { e ->
                        AppLog.e("VM", "saveQuestionToLocalBank failed: ${e.message}", e)
                        ctx?.showToast("存入题库失败：${e.message ?: "未知错误"}")
                    }
                )
            } finally {
                savingSlots.remove(slotNum)
            }
        }
    }

    /** 跳过本地题库，使用主推理模型重新作答当前题目（Window D 展示加载态，失败后展示错误并恢复按钮允许重试）。 */
    fun retryWithMainModel() {
        if (isRetryingWithMainModel.value) return
        val fetcher = answerFetcher ?: return
        val text = lastRecognizedText ?: return
        val vision = lastVisionResult
        val gen = nextGeneration()
        val displayGen = nextAnswerDisplayGeneration()
        val retryAudioQuestion = isAudioQuestion.value
        resetFollowUpState()
        canRetryWithMainModel.value = false
        isRetryingWithMainModel.value = true
        retryError.value = null
        floatingStatus.value = FloatingStatus.GettingAnswer
        statusMessage.value = "主模型重答中…"
        val onResult: (AnswerResult) -> Unit = { result ->
            vmScope.launch {
                if (!isCurrentGeneration(gen) || !isCurrentAnswerDisplayGeneration(displayGen)) {
                    AppLog.d("VM", "drop stale cloud retry result (capture=$gen/$captureGeneration display=$displayGen/$answerDisplayGeneration)")
                    return@launch
                }
                isRetryingWithMainModel.value = false
                when (result) {
                    is AnswerResult.Success -> {
                        retryError.value = null
                        handleAnswerSuccess(result.answers, preserveRetryInput = false)
                    }
                    is AnswerResult.Error -> {
                        retryError.value = result.message
                        floatingStatus.value = FloatingStatus.Success
                        statusMessage.value = null
                        canRetryWithMainModel.value = !BankConfig.isOfflineOnly() &&
                            runCatching { AppConfig.isApiConfigValid() }.getOrDefault(false)
                        ctx?.showToast("主模型重答失败：${result.message}")
                        ctx?.showErrorToUser(result.message)
                    }
                }
            }
        }
        if (retryAudioQuestion) {
            val prompt = Constants.buildAudioSystemPrompt(
                questionMode = AppConfig.isAudioQuestionModeEnabled(),
                questionTypes = AppConfig.getQuestionTypes()
            )
            fetcher.fetchAudioAnswer(text, prompt, bypassLocalBank = true, callback = onResult)
        } else {
            fetcher.fetchAnswer(text, vision, bypassLocalBank = true, callback = onResult)
        }
    }

    // ===== In-overlay follow-up Q&A state =====
    var followUpTurns = mutableStateOf<List<FollowUpTurn>>(emptyList())
    var isFollowUpLoading = mutableStateOf(false)
    var followUpError = mutableStateOf<String?>(null)
    var isFollowUpInputVisible = mutableStateOf(false)
    /** 独立于答案卡显示开关的原始追问上下文；仅 normal/image 结果写入，recording 回退到 recordingAnswers。 */
    private var followUpOriginalContext: String? = null

    fun resetFollowUpState() {
        followUpGeneration++
        followUpTurns.value = emptyList()
        isFollowUpLoading.value = false
        followUpError.value = null
        isFollowUpInputVisible.value = false
        followUpOriginalContext = null
    }

    internal fun buildFollowUpContext(): String {
        followUpOriginalContext?.takeIf { it.isNotBlank() }?.let { return it }
        val entries = when {
            paginatedAnswers.value.isNotEmpty() -> paginatedAnswers.value
            recordingAnswers.value.isNotEmpty() -> recordingAnswers.value
            else -> return answerText.value.orEmpty()
        }
        return if (entries.size == 1) {
            entries.first().second
        } else {
            entries.joinToString("\n\n") { (idx, text) -> "第 $idx 题：\n$text" }
        }
    }

    /** 由原始 AIAnswer 构造追问上下文；始终包含题目/选项/答案，不受卡片显示开关影响。 */
    private fun buildFollowUpContextFromAnswers(answers: List<AIAnswer>): String? {
        if (answers.isEmpty()) return null
        val entries = answers.mapIndexed { index, answer ->
            (index + 1) to answer.formatAnswerWithConfig(showQuestion = true, showOptions = true)
        }
        val context = if (entries.size == 1) {
            entries.first().second
        } else {
            entries.joinToString("\n\n") { (idx, text) -> "第 $idx 题：\n$text" }
        }
        return context.takeIf { it.isNotBlank() }
    }

    fun submitFollowUp(question: String, contextOverride: String? = null) {
        val trimmed = question.trim()
        if (trimmed.isBlank() || isFollowUpLoading.value) return
        val fetcher = answerFetcher ?: return
        val gen = captureGeneration
        val followUpGen = followUpGeneration
        val context = contextOverride?.takeIf { it.isNotBlank() } ?: buildFollowUpContext()
        val historySnapshot = followUpTurns.value.toList()
        isFollowUpLoading.value = true
        followUpError.value = null
        fetcher.fetchFollowUp(context, historySnapshot, trimmed) { result ->
            vmScope.launch {
                if (!isCurrentGeneration(gen) || followUpGen != followUpGeneration) {
                    AppLog.d(
                        "VM",
                        "drop stale follow-up result (gen=$gen/$followUpGen, current=$captureGeneration/$followUpGeneration)"
                    )
                    return@launch
                }
                isFollowUpLoading.value = false
                when (result) {
                    is FollowUpResult.Success -> {
                        followUpTurns.value = followUpTurns.value + FollowUpTurn(trimmed, result.answer)
                        followUpError.value = null
                    }
                    is FollowUpResult.Error -> {
                        followUpError.value = result.message
                    }
                }
            }
        }
    }

    // ===== RecordingCoordinator.Callbacks =====
    val recordingCallbacks = object : RecordingCoordinator.Callbacks {
        override fun onError(message: String) { ctx?.showErrorToUser(message) }
        override fun onToast(message: String) { ctx?.showToast(message) }
        override fun onResultsAvailable(answers: List<Pair<Int, String>>, copyTexts: List<Pair<Int, String>>, total: Int, skipped: Int, failed: Int, isFinal: Boolean) {
            showRecordingResultsFromCoordinator(answers, copyTexts, total, skipped, failed, isFinal)
        }
        override fun onProgressUpdate(processed: Int, total: Int) {
            // P1-2b: 分母钳制——协调器可能先发来一图多题时的 maxOf 分母，避免卡片 header 回落
            recordingCaptureCount.value = maxOf(recordingCaptureCount.value, total)
            statusMessage.value = ctx?.getString(R.string.recording_processing, processed, total)
            recordingProcessedCount.value = processed
        }
        @Suppress("UNCHECKED_CAST")
        override fun getString(resId: Int, vararg args: Any?): String = ctx?.getString(resId, *(args as Array<out Any>)) ?: ""
    }

    // ===== ImageCollector.Callbacks =====
    val imageCallbacks = object : ImageCollector.Callbacks {
        override fun onError(message: String) { ctx?.showErrorToUser(message) }
        override fun onToast(message: String) { ctx?.showToast(message) }
        override fun onResult(answers: List<AIAnswer>) {
            // P0-5: 仅当多图结果展示期（stop 后至关闭/新答题前）才接受结果，
            //       防止旧会话结果覆盖后续普通答题的答案卡
            if (!isImageResultActive.value) {
                AppLog.d("VM", "drop image result: no active image result window"); return
            }
            isAudioQuestion.value = false
            resetFollowUpState()
            followUpOriginalContext = buildFollowUpContextFromAnswers(answers)
            val autoCopy = AppConfig.getAutoCopy()
            // Reuse the existing answer display pipeline
            // NOTE: paginatedAnswers MUST be set BEFORE showAnswer, otherwise
            // the snapshotFlow observer in FloatingWindowService creates
            // Window D with empty data before content arrives.
            paginatedAnswers.value = answers.mapIndexed { i, a ->
                (i + 1) to a.formatAnswerWithConfig(
                    AppConfig.getShowAnswerCardQuestion(),
                    AppConfig.getShowAnswerCardOptions()
                )
            }
            paginatedCopyTexts.value = answers.mapIndexed { i, a ->
                (i + 1) to "第 ${i + 1} 题：${a.answer}"
            }
            answerSourceBadges.value = extractSourceBadges(answers)
            savedBankQuestionNums.value = emptySet()
            savingSlots.clear()
            lastDisplayedAiAnswersBySlot = answers.mapIndexed { idx, a -> (idx + 1) to listOf(a) }.toMap()
            canRetryWithMainModel.value = false
            isRetryingWithMainModel.value = false
            retryError.value = null
            showAnswer.value = true
            val copied = if (autoCopy) {
                // 多图模式按一道题处理：即使模型返回多条答案，也只复制首份非空纯答案。
                val copyText = answers.asSequence()
                    .map { it.toPureCopyAnswer() }
                    .firstOrNull { it.isNotBlank() }
                    .orEmpty()
                copyText.isNotBlank() && ctx?.copyToClipboard(copyText) == true
            } else {
                false
            }
            if (autoCopy && !copied) AppLog.w("VM", "image auto-copy failed or empty answer")
            floatingStatus.value = FloatingStatus.Success
            statusMessage.value = if (copied) "答案已复制" else "答案已生成"
            isProcessingImages.value = false
        }
        override fun onProgressUpdate(collected: Int, total: Int) {
            imageCollectCount.value = collected
            imageCaptureCount.value = total
            if (collected >= 0) {
                statusMessage.value = ctx?.getString(R.string.image_collecting, collected, total)
            } else {
                statusMessage.value = ctx?.getString(R.string.image_analyzing)
            }
        }
    }

    // ===== AnswerFetcherCallbacks =====
    val answerCallbacks = object : AnswerFetcherCallbacks {
        override fun onStatus(status: FloatingStatus, message: String?) {
            floatingStatus.value = status
            statusMessage.value = message
        }
        override fun onToast(message: String) { ctx?.showToast(message) }
        override fun onError(message: String) { ctx?.showErrorToUser(message) }
    }


    // ===== CaptureHandlerCallbacks =====
    val captureCallbacks = object : CaptureHandlerCallbacks {
        override fun isRecording() = isRecording.value
        override fun isImageCollecting() = isImageCollecting.value
        override fun getImageCollectCount() = imageCollectCount.value
        override fun getImageCaptureCount() = imageCaptureCount.value
        override fun getCropMode() = cropMode
        override fun getSavedCropRect() = savedCropRect
        override fun getSavedCropRectEach() = savedCropRectEach
        override fun isVisionEnabled() = com.hwb.aianswerer.config.AppConfig.isVisionEnabled()
        override fun isStealthModeEnabled(): Boolean {
            return AppConfig.isStealthModeEnabled()
        }
        override fun getFloatButtonSizeDp(): Int {
            return try {
                AppConfig.getFloatButtonSize()
            } catch (_: Exception) { 40 }
        }
        override fun getDensity() = ctx?.getDensity() ?: 3f

        override fun setSavedCropRect(rect: CropRect?) { savedCropRect = rect }
        override fun setSavedCropRectEach(rect: CropRect?) { savedCropRectEach = rect }
        override fun setHasContent(has: Boolean) { hasContent = has; ctx?.setHasContent(has) }
        override fun setCaptureInProgress(enabled: Boolean) { captureInProgress = enabled }
        override fun setShowAnswer(show: Boolean) { showAnswer.value = show }
        override fun getCurrentWindowHeightPx(): Float = currentWindowHeightPx
        override fun setCurrentWindowHeightPx(h: Float) { currentWindowHeightPx = h }

        override fun setFlagSecure(enabled: Boolean) { ctx?.setFlagSecure(enabled) }
        override fun setWindowAlpha(alpha: Float) { ctx?.setWindowAlpha(alpha) }
        // 下两个回调被 CaptureHandler 中 12 处调用，但在 3-window 架构下已 noop：
        // 窗口位置/尺寸由 service.dragWindowBy + ComposeView onMeasuredSize + snapshotFlow
        // 响应式处理。留空实现避免破坏 CaptureHandlerCallbacks 接口；如果某场景下窗口
        // 没被响应式调整读取，优先在 service 里补 snapshotFlow 监听，不要这里偷改几何。
        override fun updateWindowPosition() { /* noop — 3-window architecture: 窗口位置由 service.dragWindowBy + animateWindowX 直接控制 */ }
        override fun updateWindowHeight() { /* noop — 3-window architecture: 每窗口高度由 ComposeView onMeasuredSize 响应式上报 */ }
        override fun showError(message: String) { ctx?.showErrorToUser(message) }
        override fun showToast(message: String) { ctx?.showToast(message) }
        override fun setStatus(status: FloatingStatus) { floatingStatus.value = status }
        override fun setStatusMessage(msg: String?) { statusMessage.value = msg }
        @Suppress("UNCHECKED_CAST")
        override fun getString(resId: Int, vararg args: Any?): String = ctx?.getString(resId, *(args as Array<out Any>)) ?: ""

        override fun onTextRecognized(text: String, visionResult: VisionFilterResult?) {
            onTextRecognized(text, visionResult, answerFetcher)
        }
        override fun captureCurrentGeneration(): Int = captureGeneration
        override fun captureSessionId(): String = captureSessionId

        override fun onDirectAnswersReady(answers: List<AIAnswer>, expectedGeneration: Int?) {
            val gen = expectedGeneration ?: captureGeneration
            vmScope.launch {
                if (!isCurrentGeneration(gen)) {
                    AppLog.d("VM", "drop stale direct VLM answer (gen=$gen, current=$captureGeneration)")
                    return@launch
                }
                if (isAudioQuestion.value) {
                    AppLog.d("VM", "drop direct VLM answer while an audio question owns the display")
                    return@launch
                }
                // A direct VLM result is the newest display request for this capture. Advance
                // the display generation so a speech answer already in flight cannot replace it.
                nextAnswerDisplayGeneration()
                isAudioQuestion.value = false
                handleAnswerSuccess(answers)
            }
        }
        override fun onRecordingBitmap(bitmap: Bitmap) { ctx?.onRecordingBitmap(bitmap) }
        override fun beginImageCapture(): Long = ctx?.beginImageCapture() ?: 0L
        override fun onImageText(text: String, pageTicket: Long) {
            ctx?.onImageTextWithTicket(text, pageTicket)
        }
        override fun onImageBitmap(bitmap: Bitmap, pageTicket: Long) {
            ctx?.onImageBitmapWithTicket(bitmap, pageTicket)
        }
        override fun incRecordingCaptureCount(): Int {
            recordingCaptureCount.value++
            return recordingCaptureCount.value
        }
        override fun getRecordingCaptureCount(): Int = recordingCaptureCount.value
        override fun getCurrentFetchJob(): Job? = currentFetchJob
        override fun setCurrentFetchJob(job: Job?) { currentFetchJob = job }
        override fun clearAnswers() {
            // 防呆：录制结果仍在处理/展示中时，跳过清理，避免误触主按钮清空录制答案
            if (isProcessingRecording.value) {
                AppLog.d("VM", "clearAnswers skipped: recording results processing"); return
            }
            // S3: 新捕获开始即递增代次，让仍在途的旧 fetch/录制回调立即失效
            nextGeneration()
            nextAnswerDisplayGeneration()
            resetFollowUpState()
            // m5: 普通截图开始 → 关闭多图结果窗口，与 handleAnswerSuccess/startRecording 对齐
            isImageResultActive.value = false
            answerText.value = null
            paginatedAnswers.value = emptyList()
            paginatedCopyTexts.value = emptyList()
            recordingAnswers.value = emptyList()
            recordingCopyTexts.value = emptyList()
            clearAnswerSourceMetadata()
            floatingStatus.value = FloatingStatus.Idle
            showAnswer.value = false
            statusMessage.value = null
            hasContent = false
        }
    }

    // ===== Business methods =====

    fun onTextRecognized(text: String, visionResult: VisionFilterResult?, answerFetcher: AnswerFetcher?) {
        if (answerFetcher == null) return
        isAudioQuestion.value = false
        // S3: 每次识别捕获当前代次；回调时若代次已过期（期间用户发起新捕获）则丢弃旧结果
        val gen = nextGeneration()
        val displayGen = nextAnswerDisplayGeneration()
        lastRecognizedText = text
        lastVisionResult = visionResult
        answerFetcher.fetchAnswer(text, visionResult) { result ->
            if (!isCurrentGeneration(gen) || !isCurrentAnswerDisplayGeneration(displayGen)) {
                AppLog.d("VM", "drop stale answer result (capture=$gen/$captureGeneration display=$displayGen/$answerDisplayGeneration)")
                return@fetchAnswer
            }
            when (result) {
                is AnswerResult.Success -> vmScope.launch {
                    if (isCurrentAnswerDisplayGeneration(displayGen)) {
                        handleAnswerSuccess(result.answers, preserveRetryInput = true)
                    }
                }
                is AnswerResult.Error -> ctx?.showErrorToUser(result.message)
            }
        }
    }

    /** Keeps audio submission state separate from capture generations and the screen OCR input. */
    fun submitAudioQuestion(
        text: String,
        fetcher: AnswerFetcher?,
        onComplete: () -> Unit = {}
    ) {
        val trimmed = text.trim()
        if (trimmed.isEmpty() || fetcher == null) {
            onComplete()
            return
        }
        if (isRecording.value || isProcessingRecording.value) {
            ctx?.showToast(ctx?.getString(R.string.audio_recording_busy) ?: "当前正在录制题目，请完成后再通过语音提问")
            onComplete()
            return
        }
        val displayGen = nextAnswerDisplayGeneration()
        lastRecognizedText = trimmed
        lastVisionResult = null
        audioTranscriptEditor.value = trimmed
        isAudioQuestion.value = true
        isAudioSubmitting.value = true
        audioSubmitError.value = null
        isImageResultActive.value = false
        recordingAnswers.value = emptyList()
        recordingCopyTexts.value = emptyList()
        resetFollowUpState()
        floatingStatus.value = FloatingStatus.GettingAnswer
        statusMessage.value = ctx?.getString(R.string.audio_answering_status) ?: "正在根据语音内容作答"
        val prompt = Constants.buildAudioSystemPrompt(
            questionMode = AppConfig.isAudioQuestionModeEnabled(),
            questionTypes = AppConfig.getQuestionTypes()
        )
        fetcher.fetchAudioAnswer(trimmed, prompt) { result ->
            vmScope.launch {
                try {
                    if (!isCurrentAnswerDisplayGeneration(displayGen)) {
                        AppLog.d("VM", "drop stale audio answer result (display=$displayGen/$answerDisplayGeneration)")
                        return@launch
                    }
                    isAudioSubmitting.value = false
                    when (result) {
                        is AnswerResult.Success -> {
                            audioSubmitError.value = null
                            handleAnswerSuccess(result.answers, preserveRetryInput = true)
                        }
                        is AnswerResult.Error -> {
                            audioSubmitError.value = result.message
                            if (showAnswer.value) {
                                ctx?.showToast(result.message)
                            }
                            ctx?.showErrorToUser(result.message)
                        }
                    }
                } finally {
                    onComplete()
                }
            }
        }
    }

    fun updateAudioTranscript(text: String) {
        audioTranscript.value = text
        if (!showAnswer.value) audioTranscriptEditor.value = text
    }

    fun showAudioError(message: String) {
        if (showAnswer.value) {
            audioSubmitError.value = message
            ctx?.showToast(message)
        }
        ctx?.showErrorToUser(message)
    }

    fun submitEditedAudioTranscript(fetcher: AnswerFetcher?) {
        if (isAudioSubmitting.value) return
        submitAudioQuestion(audioTranscriptEditor.value, fetcher)
    }

    private fun extractSourceBadges(aiAnswers: List<AIAnswer>): Map<Int, String> {
        val map = LinkedHashMap<Int, String>()
        aiAnswers.forEachIndexed { idx, ans ->
            val label = AnswerSource.fromWireValue(ans.source).badgeLabel
            if (!label.isNullOrBlank()) {
                map[idx + 1] = label
            }
        }
        return map
    }

    private suspend fun handleAnswerSuccess(
        aiAnswers: List<AIAnswer>,
        preserveRetryInput: Boolean = false
    ) {
        val autoCopy = AppConfig.getAutoCopy()
        val showQuestion = AppConfig.getShowAnswerCardQuestion()
        val showOptions = AppConfig.getShowAnswerCardOptions()
        resetFollowUpState()
        followUpOriginalContext = buildFollowUpContextFromAnswers(aiAnswers)
        // P0-5: 普通答题开始展示 → 关闭多图结果窗口，旧多图结果到达时被 onResult 守卫丢弃
        isImageResultActive.value = false
        val badges = extractSourceBadges(aiAnswers)
        answerSourceBadges.value = badges
        savedBankQuestionNums.value = emptySet()
        savingSlots.clear()
        isRetryingWithMainModel.value = false
        retryError.value = null
        lastDisplayedAiAnswersBySlot = aiAnswers.mapIndexed { idx, a -> (idx + 1) to listOf(a) }.toMap()
        val anyFromBank = aiAnswers.any { AnswerSource.fromWireValue(it.source).isFromLocalBank }
        canRetryWithMainModel.value = preserveRetryInput &&
            anyFromBank &&
            !lastRecognizedText.isNullOrBlank() &&
            !BankConfig.isOfflineOnly() &&
            runCatching { AppConfig.isApiConfigValid() }.getOrDefault(false)
        paginatedAnswers.value = aiAnswers.mapIndexed { index, answer ->
            (index + 1) to answer.formatAnswerWithConfig(showQuestion, showOptions)
        }
        paginatedCopyTexts.value = aiAnswers.mapIndexed { index, ans ->
            (index + 1) to "第 ${index + 1} 题：${ans.answer}"
        }

        val formattedAnswer = if (aiAnswers.size == 1) {
            aiAnswers.first().formatAnswerWithConfig(showQuestion, showOptions)
        } else {
            aiAnswers.mapIndexed { index, answer ->
                val header = "━━━ 第 ${index + 1} 题 ━━━\n"
                header + answer.formatAnswerWithConfig(showQuestion, showOptions)
            }.joinToString("\n\n")
        }

        val copied = if (autoCopy) {
            val copyText = buildAutoCopyText(aiAnswers)
            copyText.isNotBlank() && ctx?.copyToClipboard(copyText) == true
        } else {
            false
        }
        if (autoCopy && !copied) AppLog.w("VM", "auto-copy failed or empty answer")
        answerText.value = formattedAnswer
        showAnswer.value = true
        floatingStatus.value = FloatingStatus.Success
        statusMessage.value = if (copied) "答案已复制" else "答案已生成"
        val msgAfterAnswer = statusMessage.value
        delay(2000)
        // 防呆：仅当消息未被后续流程覆盖时才清除，避免旧协程抹掉新状态
        if (statusMessage.value == msgAfterAnswer) statusMessage.value = null
    }

    fun startRecording(recorder: RecordingCoordinator) {
        invalidateCaptureSession()
        currentFetchJob?.cancel()
        currentFetchJob = null
        // M8: 录制开始 = 新代次，使此前的普通 fetch 结果失效；录制结果回调校验此代次
        recordingGeneration = nextGeneration()
        recordingDisplayGeneration = nextAnswerDisplayGeneration()
        resetFollowUpState()
        // P0-5: 录制开始 → 关闭多图结果窗口，旧多图结果到达时被 onResult 守卫丢弃
        isImageResultActive.value = false
        recorder.start()
        isRecording.value = true
        recordingCaptureCount.value = 0
        recordingSkippedCount.value = 0
        recordingFailedCount.value = 0
        recordingAnswers.value = emptyList()
        recordingCopyTexts.value = emptyList()
        paginatedAnswers.value = emptyList()
        paginatedCopyTexts.value = emptyList()
        clearAnswerSourceMetadata()
        showAnswer.value = false
        answerText.value = null
        floatingStatus.value = FloatingStatus.Idle
        statusMessage.value = ctx?.getString(R.string.recording_indicator, 0)
        ctx?.showToast(ctx?.getString(R.string.recording_start) ?: "")
    }

    fun stopRecording(recorder: RecordingCoordinator) {
        isRecording.value = false
        invalidateCaptureSession()
        when (val result = recorder.stop()) {
            is RecordingCoordinator.StopResult.NothingToShow -> {
                ctx?.showToast(ctx?.getString(R.string.recording_no_captures) ?: "")
                ctx?.onRecordingSessionIdle()
            }
            is RecordingCoordinator.StopResult.Completed -> {
                // P0-5: 结果由 coordinator 的异步 final 通知展示（stop() 内 ensureResultsNotified 已排队），
                //       此处若同步展示会读到尚未填充的 recordingAnswers，闪现"无有效答案"错误
                AppLog.d("VM", "stopRecording: completed, awaiting async final notification")
            }
            is RecordingCoordinator.StopResult.Processing -> {
                isProcessingRecording.value = true
                floatingStatus.value = FloatingStatus.GettingAnswer
                statusMessage.value = ctx?.getString(R.string.recording_processing, recordingProcessedCount.value, result.captureCount)
                ctx?.showToast(ctx?.getString(R.string.recording_stop, result.captureCount) ?: "")
            }
        }
    }

    private fun showRecordingResultsFromCoordinator(
        answers: List<Pair<Int, String>>,
        copyTexts: List<Pair<Int, String>>,
        total: Int, skipped: Int, failed: Int,
        isFinal: Boolean
    ) {
        if (!isCurrentAnswerDisplayGeneration(recordingDisplayGeneration)) {
            AppLog.d("VM", "drop stale recording display (display=$recordingDisplayGeneration/$answerDisplayGeneration)")
            return
        }
        // M8: 若期间用户已发起新捕获/新录制（代次已变），丢弃旧录制结果，避免后置弹出
        if (!isCurrentGeneration(recordingGeneration)) {
            AppLog.d("VM", "drop stale recording result (recGen=$recordingGeneration, current=$captureGeneration)")
            return
        }
        if (answers.isEmpty()) {
            ctx?.showErrorToUser(ctx?.getString(R.string.recording_no_valid_answers) ?: "")
            isProcessingRecording.value = false
            return
        }
        resetFollowUpState()
        recordingAnswers.value = answers
        // copyTexts 为 coordinator 生成的纯答案（无题号前缀），直接按题号排序后换行拼接
        recordingCopyTexts.value = copyTexts
        val orderedMeta = recordingCoordinator?.getOrderedAnswerMetadata().orEmpty()
        val slotBadges = LinkedHashMap<Int, String>()
        val slotAnswers = LinkedHashMap<Int, List<AIAnswer>>()
        orderedMeta.forEachIndexed { idx, meta ->
            val slot = idx + 1
            if (!meta.sourceBadge.isNullOrBlank()) slotBadges[slot] = meta.sourceBadge
            slotAnswers[slot] = meta.aiAnswers
        }
        answerSourceBadges.value = slotBadges
        savedBankQuestionNums.value = emptySet()
        savingSlots.clear()
        lastDisplayedAiAnswersBySlot = slotAnswers
        canRetryWithMainModel.value = false
        isRetryingWithMainModel.value = false
        retryError.value = null
        // P1-2b: 最终/partial 通知的 total 同样钳制卡片 header 分母
        recordingCaptureCount.value = maxOf(recordingCaptureCount.value, total)
        showAnswer.value = true
        // M11: partial 通知（stop 时已有部分答案）显示"处理中"，全部完成后才显示"全部完成"
        if (isFinal) {
            floatingStatus.value = FloatingStatus.Success
            val resultSummary = buildString {
                append(ctx?.getString(R.string.recording_all_done, total))
                if (skipped > 0) append("，去除重复 ${skipped} 题")
                if (failed > 0) append("，${failed} 题获取失败")
            }
            // 仅最终结果自动复制：partial 通知只展示，不覆盖剪贴板。
            // P2-14: failed>0 时成功列表缺少题号位置，继续复制会把后续答案前移；暂停并明确提示。
            // 复制失败时在完成摘要后追加“答案已生成”，不谎报“答案已复制”，同时保留完成统计。
            val autoCopy = AppConfig.getAutoCopy()
            val autoCopyPlan = if (autoCopy) {
                planRecordingAutoCopy(copyTexts, failed, skipped)
            } else {
                null
            }
            val copied = if (autoCopy) {
                if (autoCopyPlan?.paused == true) {
                    AppLog.w(
                        "VM",
                        "recording auto-copy paused: failed=$failed skipped=$skipped missing=${autoCopyPlan.missingQuestionNumbers}"
                    )
                    false
                } else {
                    val copyText = autoCopyPlan?.copyText.orEmpty()
                    val success = copyText.isNotBlank() && ctx?.copyToClipboard(copyText) == true
                    if (!success) AppLog.w("VM", "recording auto-copy failed or empty answer")
                    success
                }
            } else {
                true
            }
            statusMessage.value = when {
                autoCopy && autoCopyPlan?.paused == true -> {
                    val missing = autoCopyPlan?.missingQuestionNumbers.orEmpty()
                    val pauseNote = when {
                        missing.isNotEmpty() -> "已暂停自动复制（缺失第 ${missing.joinToString("、")} 题）"
                        resultSummary.isBlank() && failed > 0 -> "已暂停自动复制（${failed} 题获取失败）"
                        else -> "已暂停自动复制"
                    }
                    if (resultSummary.isBlank()) pauseNote else "$resultSummary，$pauseNote"
                }
                autoCopy && !copied -> {
                    if (resultSummary.isBlank()) "答案已生成" else "$resultSummary，答案已生成"
                }
                else -> resultSummary
            }
            isProcessingRecording.value = false
            ctx?.onRecordingSessionIdle()
        } else {
            floatingStatus.value = FloatingStatus.GettingAnswer
            statusMessage.value = ctx?.getString(R.string.recording_processing, answers.size, total)
        }
    }

    /** 作废尚未取帧、等待分发和裁剪中的请求，已交给录制器的识别任务由录制器管理。 */
    internal fun invalidateCaptureSession() {
        captureSessionId = UUID.randomUUID().toString()
        ctx?.onCaptureSessionChanged()
    }

    fun refreshSettingsFromApp() {
        val version = AppConfig.captureSettingsVersion
        val mode = try {
            AppConfig.getCropMode()
        } catch (_: IllegalStateException) {
            // 存储未就绪时保留现有范围，不能隐式回到全屏。
            return
        }
        if (mode == cropMode && captureSettingsVersion == version) return
        cropMode = mode
        captureSettingsVersion = version
        savedCropRect = null
        savedCropRectEach = null
        invalidateCaptureSession()
    }

    fun showErrorMessage(message: String) {
        floatingStatus.value = FloatingStatus.Error
        vmScope.launch {
            statusMessage.value = message
            delay(5000)
            if (statusMessage.value == message) {
                statusMessage.value = null
                if (floatingStatus.value == FloatingStatus.Error) {
                    floatingStatus.value = FloatingStatus.Idle
                }
            }
        }
        AppLog.e("FWS", message)
    }

    override fun onCleared() {
        super.onCleared()
        vmScope.cancel()
    }
}
