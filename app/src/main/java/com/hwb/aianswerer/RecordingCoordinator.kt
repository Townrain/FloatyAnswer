package com.hwb.aianswerer

import android.graphics.Bitmap
import com.hwb.aianswerer.api.OpenAIClient
import com.hwb.aianswerer.bank.AnswerSource
import com.hwb.aianswerer.bank.DefaultLocalBankLookup
import com.hwb.aianswerer.bank.LocalBankLookup
import com.hwb.aianswerer.bank.LocalBankLookupResult
import com.hwb.aianswerer.config.AppConfig
import com.hwb.aianswerer.config.BankConfig
import com.hwb.aianswerer.models.AIAnswer
import com.hwb.aianswerer.models.CropRect
import com.hwb.aianswerer.models.buildAutoCopyText
import com.hwb.aianswerer.models.formatAnswerWithConfig
import com.hwb.aianswerer.utils.AppLog
import com.hwb.aianswerer.utils.ImageCropUtil
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/**
 * 录题模式协调器 — 管理录题状态和流程编排。
 *
 * 将录题相关的 ~300 行逻辑和 14 个状态字段从 FloatingWindowService 提取出来。
 * 通过 [RecordingCoordinator.Callbacks] 与 Service 通信，不直接操作 Compose 状态。
 */
class RecordingCoordinator(
    private val pipeline: CapturePipeline,
    private val scope: CoroutineScope,
    private val callbacks: Callbacks,
    private val localBankLookup: LocalBankLookup = DefaultLocalBankLookup
) {
    /** 回调接口 — 所有 UI/Toast/结果展示通过此接口通知 Service */
    interface Callbacks {
        fun onError(message: String)
        fun onToast(message: String)
        /**
         * @param answers 展示文本（含题号/题目/答案），按题号排序
         * @param copyTexts 与题号对齐的纯答案文本（已去题号、选择题只留选项字母；一图多题时项内以换行分隔），
         *        供自动复制与收起摘要使用；自动复制只在 isFinal=true 时执行
         */
        fun onResultsAvailable(
            answers: List<Pair<Int, String>>,
            copyTexts: List<Pair<Int, String>>,
            total: Int, skipped: Int, failed: Int,
            isFinal: Boolean
        )
        fun onProgressUpdate(processed: Int, total: Int)
        fun getString(resId: Int, vararg args: Any?): String
    }

    // ── 录题状态 ──
    @Volatile var isActive = false
        private set
    @Volatile var isProcessing = false
        private set
    private val _captureCount = AtomicInteger(0)
    val captureCount: Int get() = _captureCount.get()
    private val _processedCount = AtomicInteger(0)
    val processedCount: Int get() = _processedCount.get()
    private val _skippedCount = AtomicInteger(0)
    val skippedCount: Int get() = _skippedCount.get()
    private val _failedCount = AtomicInteger(0)
    val failedCount: Int get() = _failedCount.get()
    private val _totalQuestions = AtomicInteger(0)
    val totalQuestions: Int get() = _totalQuestions.get()

    /** 录题单条已存储记录的元数据快照（与排序后的 answers 一一对应，彻底避免一图多题共用 captureIndex 时互相覆盖）。 */
    data class StoredAnswerMetadata(
        val captureIndex: Int,
        val sourceBadge: String?,
        val aiAnswers: List<AIAnswer>
    )

    private val answers = CopyOnWriteArrayList<Pair<Int, String>>()
    private val copyTexts = CopyOnWriteArrayList<Pair<Int, String>>()
    private val storedRecords = CopyOnWriteArrayList<StoredAnswerMetadata>()
    @Volatile
    private var lastNotifiedMetadata: List<StoredAnswerMetadata> = emptyList()
    private val textHashes = mutableSetOf<String>()

    /** 获取当前录题会话各题号对应的本地题库来源徽标快照（不破坏既有 Callbacks 签名）。 */
    fun getAnswerSourceBadges(): Map<Int, String> {
        val map = LinkedHashMap<Int, String>()
        for (rec in storedRecords) {
            val badge = rec.sourceBadge
            if (!badge.isNullOrBlank()) {
                map[rec.captureIndex] = badge
            }
        }
        return map
    }

    /** 按与最近一次 `notifyResults` 原子快照完全一致的排序返回逐条元数据（避免部分通知期间并发错位）。 */
    fun getOrderedAnswerMetadata(): List<StoredAnswerMetadata> =
        lastNotifiedMetadata.ifEmpty { synchronized(stateLock) { storedRecords.sortedBy { it.captureIndex } } }

    /** 获取指定录题题号累积的全部结构化原始 [AIAnswer] 列表，供「存入本地题库」回写使用。 */
    fun getStoredAiAnswers(captureIndex: Int): List<AIAnswer> =
        storedRecords.filter { it.captureIndex == captureIndex }.flatMap { it.aiAnswers }
    private val stateLock = Any()  // guards textHashes writes
    private val jobs = CopyOnWriteArrayList<Job>()
    private val activeJobCount = AtomicInteger(0)
    // M9: 结果通知幂等标志（防兜底协程与正常路径重复 notifyResults）
    private val resultsNotified = java.util.concurrent.atomic.AtomicBoolean(false)
    // P0-2: 保存 stop 兜底通知协程引用，start()/cancel() 时取消，防止快速重启时旧协程吞掉新会话通知
    @Volatile private var notifyJob: Job? = null
    // P0-3: 会话代次 — start()/cancel() 递增；旧会话任务完成回调校验代次后丢弃结果，
    //       防止快速重启时旧任务（最长 240s）把答案/计数写入新会话
    private val sessionGeneration = AtomicInteger(0)
    fun getActiveJobCount(): Int = activeJobCount.get()
    private var llmSemaphore: Semaphore? = null
    private var vlmSemaphore: Semaphore? = null
    /** 开始录题 */
    fun start() {
        // P0-3: 新会话代次 — 使上一会话遗留任务完成回调全部失效
        sessionGeneration.incrementAndGet()
        isActive = true
        _captureCount.set(0)
        _processedCount.set(0)
        _skippedCount.set(0)
        _failedCount.set(0)
        _totalQuestions.set(0)
        synchronized(stateLock) {
            answers.clear()
            copyTexts.clear()
            storedRecords.clear()
            lastNotifiedMetadata = emptyList()
            textHashes.clear()
        }
        // P0-3: 取消上一会话遗留任务（对齐 cancel() 的 jobs.forEach{cancel}），
        //       防止旧 OCR/VLM/LLM job 完成后写入新会话 answers 与计数
        jobs.forEach { it.cancel() }
        jobs.clear()
        activeJobCount.set(0)
        resultsNotified.set(false) // M9: 复位幂等标志，避免连续两次录制时第二次不通知
        notifyJob?.cancel() // P0-2: 取消上一会话遗留的兜底通知协程，防止其 CAS 抢占新会话通知
        notifyJob = null
        isProcessing = false // P0-2: 复位处理中标志，避免快速重启时沿用旧会话的 isProcessing
        val maxConcurrency = AppConfig.getMaxConcurrency()
        llmSemaphore = Semaphore(maxConcurrency)
        // VLM 与 LLM 共用用户配置的并发数；若服务商并发能力不足，
        //     应由设置页「并发测试」提前暴露限流，而非在录制时硬编码限制
        vlmSemaphore = Semaphore(maxConcurrency)
        AppLog.i("REC", "startRecording maxConcurrency=$maxConcurrency")
    }

    /** 停止录题 — 返回是否需要等待处理完成的标志 */
    fun stop(): StopResult {
        // P0-4: 二次 stop 幂等 — 已在处理中时忽略，避免重复 partial 通知与重复兜底协程
        if (isProcessing) {
            AppLog.d("REC", "stop ignored: already processing"); return StopResult.Processing(captureCount, processedCount)
        }
        isActive = false
        AppLog.i("REC", "stopRecording captured=$captureCount processed=$processedCount answers=${answers.size}")
        if (captureCount == 0) return StopResult.NothingToShow
        if (jobs.isEmpty()) {
            ensureResultsNotified()
            return StopResult.Completed
        }
        isProcessing = true
        // 防呆：立即先展示已收集到的部分答案，避免等待全部在途 job 期间误触导致答案丢失；
        // 全部完成后 ensureResultsNotified 会再补一次最终通知（幂等，不重复）
        if (answers.isNotEmpty()) {
            scope.launch(Dispatchers.Main) {
                // M11: partial 通知 — 先同步进度计数（状态消息/卡片 header 显示 x/N），再展示答案卡
                // B3: 分母与完成路径一致（maxOf），避免一图多题时 answers.size > captureCount 出现 "2/1"
                callbacks.onProgressUpdate(answers.size, maxOf(captureCount, totalQuestions))
                AppLog.d("REC", "stop: partial results (${answers.size}) shown immediately"); notifyResults(isFinal = false)
            }
        }
        // M9: 兜底——所有 job 去重/失败时 notifyResults 可能永不触发（isProcessing && jobs.isEmpty() 条件不满足），
        //     启动兜底协程：jobs 清空后强制 notifyResults（幂等，防止与正常路径重复触发）
        // P0-4: 替换前先取消旧兜底协程，避免悬挂协程重复通知
        notifyJob?.cancel()
        notifyJob = scope.launch {
            // M10: 动态 join — stop 后 VLM/OCR job 完成时仍会通过 fetchAnswer 创建新的答案 job，
            //     必须等待全部 job（含后加入的答案 job）完成后才通知，避免"全部完成"提前弹出、
            //     结果卡停留在部分答案
            while (jobs.isNotEmpty()) {
                jobs.toList().forEach { it.join() }
            }
            ensureResultsNotified()
        }
        return StopResult.Processing(captureCount, processedCount)
    }

    /** M9: 幂等通知——防止正常路径与兜底路径重复调用 notifyResults */
    private fun ensureResultsNotified() {
        if (resultsNotified.compareAndSet(false, true)) {
            scope.launch(Dispatchers.Main) { notifyResults() }
        }
    }

    sealed class StopResult {
        data object NothingToShow : StopResult()
        data object Completed : StopResult()
        data class Processing(val captureCount: Int, val processedCount: Int) : StopResult()
    }

    /** 处理裁剪后的录题截图 */
    fun handleCroppedImage(imagePath: String, cropRect: CropRect) {
        val session = sessionGeneration.get()
        val version = AppConfig.captureSettingsVersion
        val job = scope.launch {
            try {
                if (!isActive || session != sessionGeneration.get() || version != AppConfig.captureSettingsVersion) return@launch
                val cropped = ImageCropUtil.loadCroppedBitmap(imagePath, cropRect)
                if (!isActive || session != sessionGeneration.get() || version != AppConfig.captureSettingsVersion) {
                    cropped.recycle()
                    return@launch
                }
                processBitmap(cropped)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                callbacks.onError(callbacks.getString(R.string.status_crop_failed, e.message ?: ""))
            }
        }
        job.invokeOnCompletion { ImageCropUtil.deleteTempFile(imagePath) }
    }

    /** 处理录题截图 — 入口 */
    fun processBitmap(bitmap: Bitmap) {
        // B7: stop 后丢弃迟到截图，避免答案静默丢失与计数虚增
        if (!isActive) {
            AppLog.d("REC", "drop late capture (recording already stopped)")
            if (!bitmap.isRecycled) bitmap.recycle()
            return
        }
        val captureIndex = _captureCount.incrementAndGet()
        val gen = sessionGeneration.get() // P0-3: 捕获启动代次，识别完成回调据此丢弃旧会话结果
        AppLog.enter("REC", "recordingProcessBitmap Q$captureIndex")
        val job = scope.launch(Dispatchers.IO) {
            try {
                // 仅本地离线模式下跳过云端 VLM，强制走本地 OCR 以便查询本地题库
                if (AppConfig.isVisionEnabled() && !BankConfig.isOfflineOnly()) {
                    processWithVlm(bitmap, captureIndex, gen)
                } else {
                    processWithOcr(bitmap, captureIndex, gen)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.e("REC", "process failed for Q$captureIndex", e)
            } finally {
                if (!bitmap.isRecycled) bitmap.recycle()
            }
        }
        jobs.add(job)
        job.invokeOnCompletion { cause ->
            jobs.remove(job)
            if (cause != null && cause is CancellationException) return@invokeOnCompletion
            // P0-3: 仅当前会话的任务完成才更新进度（旧会话任务完成时新会话可能已 stop）
            if (isProcessing && gen == sessionGeneration.get()) {
                scope.launch(Dispatchers.Main) {
                    _processedCount.incrementAndGet()
                    checkAndNotifyProgress()
                }
            }
        }
    }

    /** 处理录题文本输入（屏幕读取模式 — 与 OCR 同级，文本已就绪） */
    fun processText(text: String) {
        // B7: stop 后丢弃迟到文本，避免计数虚增
        if (!isActive) {
            AppLog.d("REC", "drop late text (recording already stopped)")
            return
        }
        val captureIndex = _captureCount.incrementAndGet()
        val gen = sessionGeneration.get() // P0-3: 捕获启动代次，处理回调据此丢弃旧会话文本
        AppLog.enter("REC", "recordingProcessText Q$captureIndex")
        val wasValid = java.util.concurrent.atomic.AtomicBoolean(false)
        val job = scope.launch(Dispatchers.IO) {
            try {
                if (gen != sessionGeneration.get()) {
                    AppLog.d("REC", "drop stale text Q$captureIndex"); return@launch
                }
                if (!dedupeAndTrack(text, captureIndex)) {
                    return@launch
                }
                wasValid.set(true)
                fetchAnswer(text, captureIndex)
                _totalQuestions.incrementAndGet()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.e("REC", "process failed for Q$captureIndex", e)
            }
        }
        jobs.add(job)
        job.invokeOnCompletion { cause ->
            jobs.remove(job)
            if (cause != null && cause is CancellationException) return@invokeOnCompletion
            // P0-3: 仅当前会话任务完成才更新进度
            if (isProcessing && wasValid.get() && gen == sessionGeneration.get()) {
                scope.launch(Dispatchers.Main) {
                    _processedCount.incrementAndGet()
                    checkAndNotifyProgress()
                }
            }
        }
    }

    private suspend fun processWithOcr(bitmap: Bitmap, captureIndex: Int, gen: Int) {
        pipeline.recognizeOcr(bitmap)
            .onSuccess { recognizedText ->
                bitmap.recycle()
                // P0-3: 识别完成时代次已变（新会话已启动）→ 丢弃，避免污染新会话去重表与计数
                if (gen != sessionGeneration.get()) {
                    AppLog.d("REC", "drop stale OCR result Q$captureIndex"); return@onSuccess
                }
                if (!dedupeAndTrack(recognizedText, captureIndex)) return
                fetchAnswer(recognizedText, captureIndex)
                _totalQuestions.incrementAndGet()
            }
            .onFailure {
                bitmap.recycle()
                AppLog.e("REC", "OCR failed for Q$captureIndex", it)
            }
    }

    private suspend fun processWithVlm(bitmap: Bitmap, captureIndex: Int, gen: Int) {
        // 当视觉模型与语言模型为同一模型时，单次多模态直答，跳过第二次 LLM 转发
        if (AppConfig.isVlmSameAsLlm()) {
            AppLog.enter("REC", "recordingProcessWithVlmDirect Q$captureIndex")
            activeJobCount.incrementAndGet()
            var offlineFailed = false
            val directResult = try {
                vlmSemaphore?.withPermit {
                    if (gen != sessionGeneration.get()) return@withPermit null
                    if (!OpenAIClient.isNetworkAvailable()) {
                        offlineFailed = true
                        return@withPermit Result.failure<List<AIAnswer>>(Exception("网络不可用"))
                    }
                    val questionTypes = AppConfig.getQuestionTypes()
                    withTimeoutOrNull(recordingAnswerTimeoutMs) {
                        pipeline.askVlmDirect(
                            bitmap = bitmap,
                            questionTypes = questionTypes,
                            systemPrompt = Constants.buildRecordingSystemPrompt(
                                captureIndex, captureCount, questionTypes, ""
                            )
                        )
                    } ?: Result.failure(Exception("VLM直答超时"))
                }
            } finally {
                activeJobCount.getAndUpdate { if (it > 0) it - 1 else 0 }
            }
            if (directResult == null) {
                bitmap.recycle()
                return
            }
            directResult
                .onSuccess { aiAnswers ->
                    bitmap.recycle()
                    if (gen != sessionGeneration.get()) {
                        AppLog.d("REC", "drop stale direct VLM answer Q$captureIndex"); return@onSuccess
                    }
                    if (aiAnswers.isEmpty()) return
                    val unique = mutableListOf<AIAnswer>()
                    var skipped = 0
                    for (ans in aiAnswers) {
                        if (gen != sessionGeneration.get()) return
                        val dedupeKey = ans.question.ifBlank { ans.answer }
                        if (!dedupeAndTrack(dedupeKey, captureIndex)) {
                            skipped++
                        } else {
                            unique.add(ans)
                        }
                    }
                    if (skipped > 0) _skippedCount.addAndGet(skipped)
                    if (unique.isNotEmpty()) {
                        storeAnswer(unique, captureIndex)
                        _totalQuestions.addAndGet(unique.size)
                    }
                }
                .onFailure {
                    if (offlineFailed) {
                        bitmap.recycle()
                        AppLog.w("REC", "VLM直答失败（网络不可用），跳过无意义的 OCR 降级")
                        _failedCount.incrementAndGet()
                        withContext(Dispatchers.Main) {
                            callbacks.onError(callbacks.getString(R.string.error_network_unavailable))
                        }
                        return@onFailure
                    }
                    AppLog.w("REC", "VLM直答失败，降级为OCR: ${it.message}")
                    withContext(Dispatchers.Main) {
                        callbacks.onError(callbacks.getString(R.string.status_vision_fallback))
                    }
                    processWithOcr(bitmap, captureIndex, gen)
                }
            return
        }

        AppLog.enter("REC", "recordingProcessWithVlm Q$captureIndex")
        val vlmResult = vlmSemaphore?.withPermit { pipeline.recognizeVlm(bitmap) }
        if (vlmResult == null) return
        vlmResult
            .onSuccess { filter ->
                bitmap.recycle()
                // P0-3: 识别完成时代次已变（新会话已启动）→ 丢弃，避免旧题进入新会话
                if (gen != sessionGeneration.get()) {
                    AppLog.d("REC", "drop stale VLM result Q$captureIndex"); return@onSuccess
                }
                if (!filter.hasQuestions) return
                if (filter.questions.size > 1) {
                    AppLog.i("REC", "VLM found ${filter.questions.size} questions")
                    var skipped = 0
                    filter.questions.forEach { separatedQuestion ->
                        // P0-3: 循环内补校验 — 外层 gen 检查通过后若会话重启，
                        //       dedupeAndTrack 会把旧题写入新去重表，fetchAnswer 捕获新代次接受旧答案
                        if (gen != sessionGeneration.get()) return@forEach
                        if (!dedupeAndTrack(separatedQuestion.text, captureIndex)) { skipped++; return@forEach }
                        fetchAnswer(separatedQuestion.text, captureIndex)
                        _totalQuestions.incrementAndGet()
                    }
                    if (skipped > 0) _skippedCount.addAndGet(skipped)
                } else {
                    val text = filter.extractedText
                    if (text.isBlank()) return
                    if (!dedupeAndTrack(text, captureIndex)) { _skippedCount.incrementAndGet(); return }
                    fetchAnswer(text, captureIndex)
                _totalQuestions.incrementAndGet()
                }
            }
            .onFailure {
                AppLog.w("REC", "VLM分析失败，降级为OCR")
                withContext(Dispatchers.Main) {
                    callbacks.onError(callbacks.getString(R.string.status_vision_fallback))
                }
                processWithOcr(bitmap, captureIndex, gen)
            }
    }

    /** 去重检查。返回 true 表示新题，false 表示重复 */
    private fun dedupeAndTrack(text: String, captureIndex: Int): Boolean {
        val normalized = normalizeForDedupe(text)
        synchronized(stateLock) {
            val alreadyExists = textHashes.contains(normalized)
            if (!alreadyExists) textHashes.add(normalized)
            else AppLog.d("REC", "去重: 第$captureIndex 题与之前重复，跳过")
            return !alreadyExists
        }
    }

    private fun fetchAnswer(text: String, captureIndex: Int) {
        activeJobCount.incrementAndGet()
        val gen = sessionGeneration.get() // P0-3: 捕获发起代次，完成回调据此丢弃旧会话结果
        AppLog.enter("REC", "recordingFetchAnswer Q$captureIndex")
        val job = scope.launch(Dispatchers.IO) {
            try {
                // 本地题库匹配在 llmSemaphore 之外执行：Tier 1 精确命中不消耗云端并发额度、无需网络
                var searchContext = ""
                var usedBankContext = false
                if (gen != sessionGeneration.get()) {
                    AppLog.d("REC", "drop stale fetch Q$captureIndex"); return@launch
                }
                when (val bankOutcome = localBankLookup.resolve(text)) {
                    is LocalBankLookupResult.DirectHit -> {
                        if (gen != sessionGeneration.get()) {
                            AppLog.d("REC", "drop stale local bank answer Q$captureIndex"); return@launch
                        }
                        storeAnswer(bankOutcome.answers, captureIndex, sourceBadge = bankOutcome.source.badgeLabel)
                        return@launch
                    }
                    is LocalBankLookupResult.OfflineMiss -> {
                        _failedCount.incrementAndGet()
                        AppLog.w("REC", "local bank offline miss for Q$captureIndex: ${bankOutcome.message}")
                        return@launch
                    }
                    is LocalBankLookupResult.WithContext -> {
                        searchContext = bankOutcome.searchContext
                        usedBankContext = true
                    }
                    LocalBankLookupResult.Bypassed,
                    LocalBankLookupResult.Miss -> Unit
                }

                llmSemaphore?.withPermit {
                    // P0-3: 发起前代次已变（新会话已启动）→ 不再请求，避免旧请求回填新会话
                    if (gen != sessionGeneration.get()) {
                        AppLog.d("REC", "drop stale fetch Q$captureIndex"); return@withPermit
                    }
                    if (!OpenAIClient.isNetworkAvailable()) {
                        _failedCount.incrementAndGet()
                        return@withPermit
                    }
                    val questionTypes = AppConfig.getQuestionTypes()
                    // 仅工具模式：联网搜索由 LLM 自主调用工具完成；Tier 2 候选上下文通过 searchContext 传入
                    // P1-1: 录制路径外层超时兜底（放宽至工具循环上限 ~240s，不掐断合法多轮搜索），超时计失败
                    val result = withTimeoutOrNull(recordingAnswerTimeoutMs) {
                        pipeline.askLlm(
                            text, questionTypes, searchContext,
                            systemPrompt = Constants.buildRecordingSystemPrompt(
                                captureIndex, captureCount, questionTypes, searchContext
                            )
                        )
                    }
                    if (result == null) {
                        _failedCount.incrementAndGet()
                        AppLog.e("REC", "recording answer timed out after ${recordingAnswerTimeoutMs}ms for Q$captureIndex")
                        return@withPermit
                    }
                    result.onSuccess { aiAnswers ->
                        // P0-3: 结果返回时代次已变 → 丢弃，绝不写入新会话 answers
                        if (gen != sessionGeneration.get()) {
                            AppLog.d("REC", "drop stale answer Q$captureIndex"); return@onSuccess
                        }
                        if (aiAnswers.isEmpty()) {
                            // 空答案（如工具伪文本解析失败）计入失败，避免静默丢失
                            _failedCount.incrementAndGet()
                            AppLog.w("REC", "empty answers for Q$captureIndex, counted as failed")
                        } else {
                            val badge = if (usedBankContext) AnswerSource.LOCAL_BANK_CONTEXT.badgeLabel else null
                            storeAnswer(aiAnswers, captureIndex, sourceBadge = badge)
                        }
                    }
                    .onFailure { error ->
                        _failedCount.incrementAndGet()
                        AppLog.e("REC", "answer failed for Q$captureIndex", error)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _failedCount.incrementAndGet()
                AppLog.e("REC", "fetch failed", e)
            }
        }
        jobs.add(job)
        job.invokeOnCompletion { cause ->
            jobs.remove(job)
            // P0-3: 钳制防负值 — 旧任务被取消/完成时仍会执行本回调，可能把新会话计数拉负
            activeJobCount.getAndUpdate { if (it > 0) it - 1 else 0 }
            AppLog.d("REC", "计数器-1(API完成): activeJobs=${activeJobCount.get()}")
            if (cause is CancellationException) return@invokeOnCompletion
            // P0-3: 仅当前会话任务完成才更新进度
            if (isProcessing && gen == sessionGeneration.get()) {
                // M12: 每个答案完成也走进度检查，保证 (x/N) 进度随答案增长更新，
                //     而不是从 partial 直接跳到"全部完成"
                scope.launch(Dispatchers.Main) { checkAndNotifyProgress() }
            }
        }
    }

    private fun storeAnswer(
        aiAnswers: List<AIAnswer>?,
        captureIndex: Int,
        sourceBadge: String? = null
    ) {
        if (aiAnswers == null || aiAnswers.isEmpty()) return
        val displayEntry = buildString {
            append("━━━ 第 $captureIndex 题 ━━━\n")
            if (aiAnswers.size == 1) {
                append(aiAnswers.first().formatAnswerWithConfig(showQuestion = true, showOptions = true))
            } else {
                aiAnswers.forEachIndexed { i, a ->
                    if (i > 0) append("\n\n")
                    append("━━━ 第 ${captureIndex}-${i + 1} 题 ━━━\n")
                    append(a.formatAnswerWithConfig(showQuestion = true, showOptions = true))
                }
            }
        }
        val copyEntry = buildAutoCopyText(aiAnswers)
        synchronized(stateLock) {
            answers.add(captureIndex to displayEntry)
            copyTexts.add(captureIndex to copyEntry)
            storedRecords.add(
                StoredAnswerMetadata(
                    captureIndex = captureIndex,
                    sourceBadge = sourceBadge,
                    aiAnswers = aiAnswers.toList()
                )
            )
        }
    }

    private fun notifyResults(isFinal: Boolean = true) {
        val (sortedAnswers, sortedCopyTexts, sortedMeta) = synchronized(stateLock) {
            Triple(
                answers.sortedBy { it.first },
                copyTexts.sortedBy { it.first },
                storedRecords.sortedBy { it.captureIndex }
            )
        }
        lastNotifiedMetadata = sortedMeta
        callbacks.onResultsAvailable(
            answers = sortedAnswers,
            copyTexts = sortedCopyTexts,
            total = maxOf(captureCount, totalQuestions), // P1-2a: 与进度分母一致，一图多题时 total 用已识别题数
            skipped = skippedCount,
            failed = failedCount,
            isFinal = isFinal
        )
    }

    private fun checkAndNotifyProgress() {
        val done = processedCount
        val total = captureCount
        val answersSoFar = answers.size
        if (done >= total && jobs.isEmpty()) {
            ensureResultsNotified()
        } else {
            // 进度分母 = max(截图数, 已识别题数)，恒定不变（避免分母随识别结果动态增长造成"识别不全"错觉），
            //     且一图多题场景不会出现已完成数超过分母的荒谬显示
            callbacks.onProgressUpdate(answersSoFar, maxOf(captureCount, totalQuestions))
        }
    }

    fun cancel() {
        sessionGeneration.incrementAndGet() // P0-3: 使所有在途任务完成回调失效
        notifyJob?.cancel() // P0-2: 取消兜底通知协程
        notifyJob = null
        jobs.forEach { it.cancel() }
        jobs.clear()
        activeJobCount.set(0) // P0-3: 复位后旧任务完成回调的钳制 decrement 不会拉负新会话计数
        isActive = false
        isProcessing = false
        // Clean up state to prevent stale data on next start
        synchronized(stateLock) {
            textHashes.clear()
            answers.clear()
            copyTexts.clear()
            storedRecords.clear()
            lastNotifiedMetadata = emptyList()
        }
        _captureCount.set(0)
        _processedCount.set(0)
        _skippedCount.set(0)
        _failedCount.set(0)
        _totalQuestions.set(0)
        resultsNotified.set(false) // M9: 复位幂等标志，避免下次录制不通知
    }

    companion object {
        fun normalizeForDedupe(text: String): String = DedupNormalizer.normalize(text)
        // P1-1: 录制路径答题外层超时（放宽至工具循环上限，默认 (MAX_TOOL_ROUNDS+2) × 60s ≈ 240s）
        @Volatile internal var recordingAnswerTimeoutMs: Long =
            (OpenAIClient.MAX_TOOL_ROUNDS + 2) * OpenAIClient.WITH_TIMEOUT_MS
    }
}
