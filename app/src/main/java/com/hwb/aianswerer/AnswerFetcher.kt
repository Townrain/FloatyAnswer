package com.hwb.aianswerer

import com.hwb.aianswerer.api.OpenAIClient
import com.hwb.aianswerer.api.vision.SeparatedQuestion
import com.hwb.aianswerer.api.vision.VisionFilterResult
import com.hwb.aianswerer.bank.AnswerSource
import com.hwb.aianswerer.bank.DefaultLocalBankLookup
import com.hwb.aianswerer.bank.LocalBankLookup
import com.hwb.aianswerer.bank.LocalBankLookupResult
import com.hwb.aianswerer.config.AppConfig
import com.hwb.aianswerer.models.AIAnswer
import com.hwb.aianswerer.models.FollowUpTurn
import com.hwb.aianswerer.models.FloatingStatus
import com.hwb.aianswerer.utils.AppLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

// ── Result types ──────────────────────────────────────────────────────

/** Outcome of a single-question fetch. */
sealed class AnswerResult {
    data class Success(val answers: List<AIAnswer>) : AnswerResult()
    data class Error(val message: String) : AnswerResult()
}

/** Outcome of an in-overlay follow-up Q&A request. */
sealed class FollowUpResult {
    data class Success(val answer: String) : FollowUpResult()
    data class Error(val message: String) : FollowUpResult()
}

// ── UI callbacks (all run on Main) ─────────────────────────────────────

interface AnswerFetcherCallbacks {
    /** Update floating status + optional status message. */
    fun onStatus(status: FloatingStatus, message: String?)
    /** Show a temporary toast-sized message. */
    fun onToast(message: String)
    /** Show a dismissible error message. */
    fun onError(message: String)
}

// ── Fetcher ───────────────────────────────────────────────────────────

/**
 * Owns answer-fetching logic: single/multi-question, sequential/parallel,
 * search-context building, and the [fetchMutex] that serialises top-level
 * requests.
 */
class AnswerFetcher(
    private val pipeline: CapturePipeline,
    private val scope: CoroutineScope,
    private val callbacks: AnswerFetcherCallbacks,
    private val localBankLookup: LocalBankLookup = DefaultLocalBankLookup
) {
    private val fetchMutex = Mutex()

    val isBusy: Boolean get() = fetchMutex.isLocked

    // ── Public API ─────────────────────────────────────────────────────

    /** Cancellable. Reports result through [callback]. */
    fun fetchAnswer(
        text: String,
        visionResult: VisionFilterResult? = null,
        callback: (AnswerResult) -> Unit
    ) {
        fetchAnswerInternal(text, visionResult, bypassLocalBank = false, systemPrompt = null, callback = callback)
    }

    /**
     * Cancellable. Supports [bypassLocalBank] = true to force answering via the main cloud LLM
     * (used by "改用主模型重答" on a local-bank answer card).
     */
    fun fetchAnswer(
        text: String,
        visionResult: VisionFilterResult? = null,
        bypassLocalBank: Boolean,
        callback: (AnswerResult) -> Unit
    ) {
        fetchAnswerInternal(text, visionResult, bypassLocalBank = bypassLocalBank, systemPrompt = null, callback = callback)
    }

    /** Submits a speech transcript with a domain-specific prompt through the existing serialized answer path. */
    fun fetchAudioAnswer(
        text: String,
        systemPrompt: String,
        bypassLocalBank: Boolean = false,
        callback: (AnswerResult) -> Unit
    ) {
        fetchAnswerInternal(text, visionResult = null, bypassLocalBank = bypassLocalBank, systemPrompt = systemPrompt, callback = callback)
    }

    private fun fetchAnswerInternal(
        text: String,
        visionResult: VisionFilterResult?,
        bypassLocalBank: Boolean,
        systemPrompt: String?,
        callback: (AnswerResult) -> Unit
    ) {
        scope.launch {
            fetchMutex.withLock {
                try {
                    val questionTypes = AppConfig.getQuestionTypes()

                    // Multi-question VLM path (per-question local bank check happens inside before network/LLM)
                    if (visionResult != null && visionResult.questions.size > 1) {
                        val result = fetchMultiQuestion(visionResult, questionTypes, bypassLocalBank)
                        callback(result)
                        return@withLock
                    }

                    // Single-question local bank lookup BEFORE any network check
                    var searchContext = ""
                    var usedBankContext = false
                    if (!bypassLocalBank) {
                        when (val bankOutcome = localBankLookup.resolve(text)) {
                            is LocalBankLookupResult.DirectHit -> {
                                callback(AnswerResult.Success(bankOutcome.answers))
                                return@withLock
                            }
                            is LocalBankLookupResult.OfflineMiss -> {
                                callback(AnswerResult.Error(bankOutcome.message))
                                return@withLock
                            }
                            is LocalBankLookupResult.WithContext -> {
                                searchContext = bankOutcome.searchContext
                                usedBankContext = true
                            }
                            LocalBankLookupResult.Bypassed,
                            LocalBankLookupResult.Miss -> Unit
                        }
                    }

                    if (!OpenAIClient.isNetworkAvailable()) {
                        callback(AnswerResult.Error("网络不可用"))
                        return@withLock
                    }

                    // 联网搜索由 LLM 自主调用工具完成（预搜索注入已移除）；Tier 2 候选上下文通过 searchContext 传入
                    callbacks.onStatus(FloatingStatus.GettingAnswer, "获取答案中…")

                    val result = withTimeoutOrNull(ANSWER_TIMEOUT_MS) {
                        pipeline.askLlm(text, questionTypes, searchContext, systemPrompt = systemPrompt)
                    }
                    if (result == null) {
                        AppLog.e("AnswerFetcher", "fetchAnswer timed out after ${ANSWER_TIMEOUT_MS}ms")
                        callback(AnswerResult.Error("获取答案超时，请重试"))
                        return@withLock
                    }

                    result
                        .onSuccess { answers ->
                            if (answers.isEmpty()) {
                                AppLog.w("AnswerFetcher", "empty answers from single-question path")
                                callback(AnswerResult.Error("未获取到答案"))
                            } else {
                                val tagged = if (usedBankContext) {
                                    answers.map { it.copy(source = AnswerSource.LOCAL_BANK_CONTEXT.wireValue) }
                                } else {
                                    answers
                                }
                                callback(AnswerResult.Success(tagged))
                            }
                        }
                        .onFailure { error ->
                            AppLog.e("AnswerFetcher", "LLM request failed: ${error.message}", error)
                            callback(AnswerResult.Error(
                                "AI分析失败: ${error.message ?: ""}"
                            ))
                        }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    AppLog.e("AnswerFetcher", "fetchAnswer unexpected: ${e.message}", e)
                    callback(AnswerResult.Error("获取答案失败: ${e.message ?: ""}"))
                }
            }
        }
    }

    /** Cancellable follow-up Q&A request. Reports result through [callback]. */
    fun fetchFollowUp(
        originalContext: String,
        history: List<FollowUpTurn>,
        followUpQuestion: String,
        callback: (FollowUpResult) -> Unit
    ) {
        scope.launch {
            try {
                if (!OpenAIClient.isNetworkAvailable()) {
                    callback(FollowUpResult.Error("网络不可用"))
                    return@launch
                }

                val result = withTimeoutOrNull(ANSWER_TIMEOUT_MS) {
                    pipeline.askFollowUp(originalContext, history, followUpQuestion)
                }
                if (result == null) {
                    AppLog.e("AnswerFetcher", "fetchFollowUp timed out after ${ANSWER_TIMEOUT_MS}ms")
                    callback(FollowUpResult.Error("追问超时，请重试"))
                    return@launch
                }

                result
                    .onSuccess { answer ->
                        if (answer.isBlank()) {
                            AppLog.w("AnswerFetcher", "empty answer from follow-up path")
                            callback(FollowUpResult.Error("未获取到回复"))
                        } else {
                            callback(FollowUpResult.Success(answer))
                        }
                    }
                    .onFailure { error ->
                        AppLog.e("AnswerFetcher", "follow-up request failed: ${error.message}", error)
                        callback(FollowUpResult.Error("追问失败: ${error.message ?: ""}"))
                    }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.e("AnswerFetcher", "fetchFollowUp unexpected: ${e.message}", e)
                callback(FollowUpResult.Error("追问失败: ${e.message ?: ""}"))
            }
        }
    }

    // ── Multi-question dispatch ────────────────────────────────────────

    private suspend fun fetchMultiQuestion(
        visionResult: VisionFilterResult,
        questionTypes: Set<String>,
        bypassLocalBank: Boolean
    ): AnswerResult {
        val questions = visionResult.questions.filter { it.text.isNotBlank() }
        val totalQuestions = questions.size

        return if (AppConfig.isParallelModeEnabled()) {
            fetchParallel(questions, questionTypes, totalQuestions, bypassLocalBank)
        } else {
            fetchSequential(questions, questionTypes, totalQuestions, bypassLocalBank)
        }
    }

    private suspend fun fetchSequential(
        questions: List<SeparatedQuestion>,
        questionTypes: Set<String>,
        totalQuestions: Int,
        bypassLocalBank: Boolean
    ): AnswerResult {
        val allAnswers = mutableListOf<AIAnswer>()
        var successfulQuestionCount = 0
        var offlineBlockedCount = 0
        var offlineMissCount = 0
        val offlineMissReasons = linkedSetOf<String>()
        var llmFailureCount = 0
        var emptyAnswerCount = 0

        for ((idx, question) in questions.withIndex()) {
            var searchContext = ""
            var usedBankContext = false
            if (!bypassLocalBank) {
                when (val bankOutcome = localBankLookup.resolve(question.text)) {
                    is LocalBankLookupResult.DirectHit -> {
                        allAnswers.addAll(bankOutcome.answers)
                        if (bankOutcome.answers.isNotEmpty()) successfulQuestionCount++
                        continue
                    }
                    is LocalBankLookupResult.OfflineMiss -> {
                        offlineMissCount++
                        offlineMissReasons += bankOutcome.message
                        continue
                    }
                    is LocalBankLookupResult.WithContext -> {
                        searchContext = bankOutcome.searchContext
                        usedBankContext = true
                    }
                    LocalBankLookupResult.Bypassed,
                    LocalBankLookupResult.Miss -> Unit
                }
            }

            if (!OpenAIClient.isNetworkAvailable()) {
                offlineBlockedCount++
                continue
            }

            callbacks.onStatus(FloatingStatus.GettingAnswer,
                "获取答案中 (${idx + 1}/$totalQuestions)")
            val result = pipeline.askLlm(question.text, questionTypes, searchContext)

            result.onSuccess { answers ->
                val tagged = if (usedBankContext) {
                    answers.map { it.copy(source = AnswerSource.LOCAL_BANK_CONTEXT.wireValue) }
                } else {
                    answers
                }
                if (tagged.isEmpty()) emptyAnswerCount++
                else successfulQuestionCount++
                allAnswers.addAll(tagged)
            }.onFailure { error ->
                llmFailureCount++
                AppLog.e("AnswerFetcher", "题目${idx + 1}答题失败: ${error.message}")
            }
        }

        if (allAnswers.isNotEmpty()) {
            if (offlineMissCount > 0) {
                callbacks.onToast(
                    formatMultiQuestionSummary(
                        successfulQuestionCount = successfulQuestionCount,
                        offlineMissCount = offlineMissCount,
                        offlineMissReason = summarizeOfflineMissReasons(offlineMissReasons),
                        offlineBlockedCount = offlineBlockedCount,
                        llmFailureCount = llmFailureCount,
                        emptyAnswerCount = emptyAnswerCount,
                        totalQuestions = totalQuestions
                    )
                )
            } else if (offlineBlockedCount > 0 || llmFailureCount > 0 || emptyAnswerCount > 0) {
                callbacks.onToast("部分题目获取失败")
            }
            return AnswerResult.Success(allAnswers)
        }
        if (offlineMissCount == totalQuestions && totalQuestions > 0) {
            return AnswerResult.Error(formatOfflineMissMessage(summarizeOfflineMissReasons(offlineMissReasons), offlineMissCount, totalQuestions))
        }
        if (offlineBlockedCount > 0 && offlineBlockedCount == questions.size) {
            return AnswerResult.Error("网络不可用")
        }
        if (offlineMissCount > 0) {
            return AnswerResult.Error(
                formatMultiQuestionFailure(
                    offlineMissCount = offlineMissCount,
                    offlineMissReason = summarizeOfflineMissReasons(offlineMissReasons),
                    offlineBlockedCount = offlineBlockedCount,
                    llmFailureCount = llmFailureCount,
                    emptyAnswerCount = emptyAnswerCount,
                    totalQuestions = totalQuestions
                )
            )
        }
        return AnswerResult.Error("所有题目答题失败")
    }

    private suspend fun fetchParallel(
        questions: List<SeparatedQuestion>,
        questionTypes: Set<String>,
        totalQuestions: Int,
        bypassLocalBank: Boolean
    ): AnswerResult {
        val maxConcurrency = AppConfig.getMaxConcurrency()
        val completedCount = AtomicInteger(0)
        val failedCount = AtomicInteger(0)
        val successfulQuestionCount = AtomicInteger(0)
        val offlineBlockedCount = AtomicInteger(0)
        val offlineMissCount = AtomicInteger(0)
        val llmFailureCount = AtomicInteger(0)
        val emptyAnswerCount = AtomicInteger(0)
        val processingFailureCount = AtomicInteger(0)
        val offlineMissReasons = ConcurrentHashMap.newKeySet<String>()
        val allAnswers = arrayOfNulls<List<AIAnswer>>(questions.size)
        val semaphore = Semaphore(maxConcurrency)

        kotlinx.coroutines.coroutineScope {
            val jobs = questions.mapIndexed { idx, question ->
                async(Dispatchers.IO) {
                    try {
                        var searchContext = ""
                        var usedBankContext = false
                        if (!bypassLocalBank) {
                            when (val bankOutcome = localBankLookup.resolve(question.text)) {
                                is LocalBankLookupResult.DirectHit -> {
                                    allAnswers[idx] = bankOutcome.answers
                                    if (bankOutcome.answers.isNotEmpty()) successfulQuestionCount.incrementAndGet()
                                    val completed = completedCount.incrementAndGet()
                                    withContext(Dispatchers.Main) {
                                        callbacks.onStatus(
                                            FloatingStatus.GettingAnswer,
                                            "答题中 ($completed/$totalQuestions)"
                                        )
                                    }
                                    return@async
                                }
                                is LocalBankLookupResult.OfflineMiss -> {
                                    offlineMissCount.incrementAndGet()
                                    offlineMissReasons.add(bankOutcome.message)
                                    failedCount.incrementAndGet()
                                    completedCount.incrementAndGet()
                                    return@async
                                }
                                is LocalBankLookupResult.WithContext -> {
                                    searchContext = bankOutcome.searchContext
                                    usedBankContext = true
                                }
                                LocalBankLookupResult.Bypassed,
                                LocalBankLookupResult.Miss -> Unit
                            }
                        }

                        semaphore.withPermit {
                            if (!OpenAIClient.isNetworkAvailable()) {
                                offlineBlockedCount.incrementAndGet()
                                failedCount.incrementAndGet()
                                return@withPermit
                            }
                            val result = pipeline.askLlm(question.text, questionTypes, searchContext)
                            result.onSuccess { answers ->
                                val tagged = if (usedBankContext) {
                                    answers.map { it.copy(source = AnswerSource.LOCAL_BANK_CONTEXT.wireValue) }
                                } else {
                                    answers
                                }
                                if (tagged.isEmpty()) emptyAnswerCount.incrementAndGet()
                                else successfulQuestionCount.incrementAndGet()
                                allAnswers[idx] = tagged
                                if (tagged.isEmpty()) failedCount.incrementAndGet()
                            }.onFailure { error ->
                                AppLog.e("AnswerFetcher", "题目${idx + 1}答题失败: ${error.message}")
                                llmFailureCount.incrementAndGet()
                                failedCount.incrementAndGet()
                            }
                            val completed = completedCount.incrementAndGet()
                            withContext(Dispatchers.Main) {
                                callbacks.onStatus(FloatingStatus.GettingAnswer,
                                    "答题中 ($completed/$totalQuestions)")
                            }
                        }
                    } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
                        // M12: 超时也计入失败，否则部分超时时不提示"部分题目获取失败"
                        llmFailureCount.incrementAndGet()
                        failedCount.incrementAndGet()
                        withContext(Dispatchers.Main) {
                            callbacks.onError("超时")
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        AppLog.e("AnswerFetcher", "题目${idx + 1}处理异常: ${e.message}")
                        processingFailureCount.incrementAndGet()
                        failedCount.incrementAndGet()
                    }
                }
            }
            jobs.forEach { job -> job.join() }
        }

        val ordered = allAnswers.filterNotNull().flatten()
        if (ordered.isNotEmpty()) {
            if (offlineMissCount.get() > 0) {
                callbacks.onToast(
                    formatMultiQuestionSummary(
                        successfulQuestionCount = successfulQuestionCount.get(),
                        offlineMissCount = offlineMissCount.get(),
                        offlineMissReason = summarizeOfflineMissReasons(offlineMissReasons),
                        offlineBlockedCount = offlineBlockedCount.get(),
                        llmFailureCount = llmFailureCount.get(),
                        emptyAnswerCount = emptyAnswerCount.get(),
                        totalQuestions = totalQuestions,
                        processingFailureCount = processingFailureCount.get()
                    )
                )
            } else if (failedCount.get() > 0 || processingFailureCount.get() > 0) {
                callbacks.onToast("部分题目获取失败")
            }
            return AnswerResult.Success(ordered)
        }
        if (offlineMissCount.get() == totalQuestions && totalQuestions > 0) {
            return AnswerResult.Error(
                formatOfflineMissMessage(summarizeOfflineMissReasons(offlineMissReasons), offlineMissCount.get(), totalQuestions)
            )
        }
        if (offlineBlockedCount.get() > 0 && offlineBlockedCount.get() == questions.size) {
            return AnswerResult.Error("网络不可用")
        }
        if (offlineMissCount.get() > 0) {
            return AnswerResult.Error(
                formatMultiQuestionFailure(
                    offlineMissCount = offlineMissCount.get(),
                    offlineMissReason = summarizeOfflineMissReasons(offlineMissReasons),
                    offlineBlockedCount = offlineBlockedCount.get(),
                    llmFailureCount = llmFailureCount.get(),
                    emptyAnswerCount = emptyAnswerCount.get(),
                    processingFailureCount = processingFailureCount.get(),
                    totalQuestions = totalQuestions
                )
            )
        }
        return AnswerResult.Error("所有题目答题失败")
    }

    private fun formatOfflineMissMessage(reason: String?, missCount: Int, totalQuestions: Int): String {
        val base = if (missCount == totalQuestions) {
            "本地题库未命中"
        } else {
            "本地题库未命中 $missCount/$totalQuestions 题"
        }
        val detail = reason
            ?.trim()
            ?.removePrefix("本地题库未命中")
            ?.removePrefix("本地题库核对未命中")
            ?.trimStart('：', ':', ' ', '，', ',')
            ?.takeIf { it.isNotBlank() }
            ?.let { "（$it）" }
            .orEmpty()
        return base + detail
    }

    private fun summarizeOfflineMissReasons(reasons: Iterable<String>): String? {
        val details = reasons.asSequence()
            .map { reason ->
                reason.trim()
                    .removePrefix("本地题库未命中")
                    .removePrefix("本地题库核对未命中")
                    .trimStart('：', ':', ' ', '，', ',')
            }
            .filter(String::isNotBlank)
            .distinct()
            .take(3)
            .toList()
        return details.joinToString("；").ifBlank { null }
    }

    private fun formatMultiQuestionFailure(
        offlineMissCount: Int,
        offlineMissReason: String?,
        offlineBlockedCount: Int,
        llmFailureCount: Int,
        emptyAnswerCount: Int,
        totalQuestions: Int,
        processingFailureCount: Int = 0
    ): String {
        val parts = mutableListOf<String>()
        if (offlineMissCount > 0) {
            parts += formatOfflineMissMessage(offlineMissReason, offlineMissCount, totalQuestions)
        }
        if (offlineBlockedCount > 0) parts += "网络不可用 $offlineBlockedCount 题"
        if (llmFailureCount > 0) parts += "模型答题失败 $llmFailureCount 题"
        if (emptyAnswerCount > 0) parts += "模型未返回答案 $emptyAnswerCount 题"
        if (processingFailureCount > 0) parts += "题目处理失败 $processingFailureCount 题"
        return parts.joinToString("；").ifBlank { "所有题目答题失败" }
    }

    private fun formatMultiQuestionSummary(
        successfulQuestionCount: Int,
        offlineMissCount: Int,
        offlineMissReason: String?,
        offlineBlockedCount: Int,
        llmFailureCount: Int,
        emptyAnswerCount: Int,
        totalQuestions: Int,
        processingFailureCount: Int = 0
    ): String {
        val failures = formatMultiQuestionFailure(
            offlineMissCount = offlineMissCount,
            offlineMissReason = offlineMissReason,
            offlineBlockedCount = offlineBlockedCount,
            llmFailureCount = llmFailureCount,
            emptyAnswerCount = emptyAnswerCount,
            totalQuestions = totalQuestions,
            processingFailureCount = processingFailureCount
        )
        return "已返回答案 $successfulQuestionCount/$totalQuestions 题；$failures"
    }

    companion object {
        /**
         * 单题答题总超时。注意：withTimeoutOrNull 超时时会整体取消内部 askLlm（含其多轮工具循环），
         * 超时后返回 null 并回调错误。60s 上限可能掐断合法的多轮工具搜索——
         * 录制路径使用更宽松的 RecordingCoordinator.recordingAnswerTimeoutMs（工具循环上限）。
         */
        const val ANSWER_TIMEOUT_MS = 60_000L
    }
}
