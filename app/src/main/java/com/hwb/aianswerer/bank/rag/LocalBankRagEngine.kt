package com.hwb.aianswerer.bank.rag

import com.hwb.aianswerer.bank.AnswerSource
import com.hwb.aianswerer.bank.MatchCandidate
import com.hwb.aianswerer.bank.TextNormalizer
import com.hwb.aianswerer.config.BankConfig
import com.hwb.aianswerer.models.AIAnswer
import com.hwb.aianswerer.providers.ProviderConfigResolver
import com.hwb.aianswerer.providers.ProviderStorage
import com.hwb.aianswerer.providers.ResolvedModelRoute
import com.hwb.aianswerer.utils.AppLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/**
 * 本地题库 Tier 2 SLM RAG 核对结果。
 */
sealed interface BankRagOutcome {
    data class Found(
        val matchedCandidate: MatchCandidate,
        val answer: AIAnswer,
        val brief: String
    ) : BankRagOutcome

    data class NotFound(
        val reason: String,
        val isTransientFailure: Boolean = false
    ) : BankRagOutcome
}

/**
 * 本地 SLM RAG 引擎门面：
 * - 负责输入预算构造、闭卷 4 行响应解析与失败降级（永不抛业务异常，统一安全降级为 [BankRagOutcome.NotFound]）
 * - 拥有独立 [localSerialSemaphore]（`Semaphore(1)`）：当目标为本机/回环 SLM 时强制串行，
 *   确保录题模式 1–50 并发不会压垮设备 CPU/内存；云端 Flash 后端则不受本地串行锁阻塞。
 */
class LocalBankRagEngine(
    private val localSerialSemaphore: Semaphore = sharedLocalSemaphore
) {

    suspend fun verify(
        screenText: String,
        candidates: List<MatchCandidate>,
        backend: BankRagBackend
    ): BankRagOutcome {
        val topCandidates = candidates.take(BankRagPrompt.MAX_CANDIDATES)
        if (screenText.isBlank() || topCandidates.isEmpty()) {
            return BankRagOutcome.NotFound("缺少屏幕题目或参考候选")
        }

        val userPrompt = BankRagPrompt.buildUserPrompt(screenText, topCandidates)
        val start = System.currentTimeMillis()
        val rawResult = try {
            if (backend.isLocalExecution) {
                localSerialSemaphore.withPermit {
                    backend.complete(BankRagPrompt.SYSTEM_PROMPT, userPrompt)
                }
            } else {
                backend.complete(BankRagPrompt.SYSTEM_PROMPT, userPrompt)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.w("LocalBankRag", "backend threw unexpectedly: ${e.message}")
            return BankRagOutcome.NotFound("RAG 后端异常: ${e.message ?: "unknown"}", isTransientFailure = true)
        }

        val elapsed = System.currentTimeMillis() - start
        val rawText = rawResult.getOrElse { err ->
            AppLog.w("LocalBankRag", "RAG request failed in ${elapsed}ms: ${err.message}")
            return BankRagOutcome.NotFound(err.message ?: "RAG 请求失败", isTransientFailure = true)
        }

        return when (val parsed = BankRagPrompt.parseResponse(rawText, topCandidates.size)) {
            is RagParseResult.Found -> {
                val matched = topCandidates[parsed.matchIndex - 1]
                val screenParsed = TextNormalizer.splitScreenInput(screenText)
                val displayOptions = screenParsed.options.takeIf { it.isNotEmpty() }
                    ?.map { "${it.key}. ${it.text}" }
                    ?: matched.question.options.takeIf { it.isNotEmpty() }
                        ?.map { "${it.key}. ${it.text}" }
                val combinedAnalysis = buildString {
                    if (parsed.brief.isNotBlank()) append(parsed.brief)
                    if (matched.question.analysis.isNotBlank()) {
                        if (isNotEmpty()) append("\n")
                        append(matched.question.analysis)
                    }
                }.ifBlank { null }

                val aiAnswer = AIAnswer(
                    question = screenParsed.stem.ifBlank { matched.question.stem },
                    questionType = matched.question.questionType.toAiQuestionType(),
                    answer = parsed.answer,
                    options = displayOptions,
                    analysis = combinedAnalysis,
                    source = AnswerSource.LOCAL_BANK_RAG.wireValue
                )
                AppLog.i(
                    "LocalBankRag",
                    "Tier 2 RAG FOUND match=${parsed.matchIndex} in ${elapsed}ms (local=${backend.isLocalExecution})"
                )
                BankRagOutcome.Found(
                    matchedCandidate = matched,
                    answer = aiAnswer,
                    brief = parsed.brief
                )
            }
            is RagParseResult.NotFound -> {
                AppLog.i(
                    "LocalBankRag",
                    "Tier 2 RAG NOT_FOUND in ${elapsed}ms (explicit=${parsed.isExplicitNotFound}): ${parsed.reason}"
                )
                BankRagOutcome.NotFound(
                    reason = parsed.reason,
                    isTransientFailure = !parsed.isExplicitNotFound
                )
            }
        }
    }

    companion object {
        private val sharedLocalSemaphore = Semaphore(1)

        val defaultInstance: LocalBankRagEngine = LocalBankRagEngine(sharedLocalSemaphore)

        /** 解析当前 MMKV 配置的本地 SLM RAG 模型路由；未开启或未配置有效模型时返回 null。 */
        internal fun resolveConfiguredRoute(): ResolvedModelRoute? {
            if (!BankConfig.isRagEnabled()) return null
            val providerId = BankConfig.getRagProviderId()
            val modelId = BankConfig.getRagModelId()
            if (providerId.isBlank() || modelId.isBlank()) return null
            val providers = runCatching { ProviderStorage.getEnabledProvidersFromUserConfigs() }
                .getOrDefault(emptyList())
            return ProviderConfigResolver.resolveRagRoute(providers, providerId, modelId)
        }

        /** 根据当前配置构造默认 HTTP SLM 后端；未启用或无有效路由时返回 null。 */
        fun resolveConfiguredBackend(): BankRagBackend? {
            val route = resolveConfiguredRoute() ?: return null
            return HttpSlmRagBackend(route)
        }
    }
}
