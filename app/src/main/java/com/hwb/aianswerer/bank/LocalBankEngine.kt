package com.hwb.aianswerer.bank

import com.hwb.aianswerer.bank.rag.BankRagBackend
import com.hwb.aianswerer.bank.rag.BankRagOutcome
import com.hwb.aianswerer.bank.rag.LocalBankRagEngine
import com.hwb.aianswerer.config.AppConfig
import com.hwb.aianswerer.config.BankConfig
import com.hwb.aianswerer.config.BankMode
import com.hwb.aianswerer.models.AIAnswer
import com.hwb.aianswerer.utils.AppLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 本地题库离线就绪判定（与主模型配置协同，允许“仅本地离线”模式无需云端 API Key 即可启动悬浮窗）。
 */
object LocalBankReadiness {
    fun isOfflineReady(): Boolean =
        BankConfig.isOfflineOnly() && BankRepository.hasEnabledQuestionsSafe()

    fun canStartAnswerMode(): Boolean =
        AppConfig.isApiConfigValid() || isOfflineReady()
}

/**
 * 本地题库查询结果（供 AnswerFetcher / RecordingCoordinator / ImageCollector 统一消费）。
 */
sealed interface LocalBankLookupResult {
    /** 本地题库未开启或无启用题库，按既有云端流程继续。 */
    data object Bypassed : LocalBankLookupResult
    /** Tier 1 精确命中（或离线模式下可给出的高相似参考答案），可直接返回。 */
    data class DirectHit(val answers: List<AIAnswer>, val source: AnswerSource) : LocalBankLookupResult
    /** Tier 2 命中候选（混合优先模式），携带格式化候选上下文交给主模型核对。 */
    data class WithContext(val searchContext: String, val candidates: List<MatchCandidate>) : LocalBankLookupResult
    /** Tier 3 未命中（混合优先模式），继续走原有云端 LLM + 搜索 + MCP。 */
    data object Miss : LocalBankLookupResult
    /** Tier 3 未命中（仅本地离线模式），终止并不发起网络请求。 */
    data class OfflineMiss(val message: String) : LocalBankLookupResult
}

/**
 * 可注入的本地题库查询接口（便于单元测试使用 fake/mock 替换，隔离 SQLite 与 MMKV）。
 */
interface LocalBankLookup {
    fun getMode(): BankMode
    suspend fun resolve(text: String): LocalBankLookupResult
}

/**
 * 可测试的本地题库 3 级路由实现：
 * - Tier 1：精确命中直接短路
 * - Tier 2：若开启并配置了 SLM RAG 后端，调用 [LocalBankRagEngine] 闭卷核对（命中→[LocalBankLookupResult.DirectHit]，
 *   未命中→Tier 3 降级）；未开启 SLM RAG 时，`HYBRID` 注入 `searchContext` 给主模型，`OFFLINE_ONLY` 给出高相似参考或未命中
 * - Tier 3：`HYBRID` 回落现有云端链路，`OFFLINE_ONLY` 返回本地未命中错误
 */
class LocalBankLookupEngine(
    private val modeProvider: () -> BankMode = { BankConfig.getMode() },
    private val matchProvider: (String) -> BankMatchDecision = { text ->
        BankMatcher(BankRepository.getInstance()).match(text)
    },
    private val ragBackendProvider: () -> BankRagBackend? = { LocalBankRagEngine.resolveConfiguredBackend() },
    private val ragEngine: LocalBankRagEngine = LocalBankRagEngine.defaultInstance
) : LocalBankLookup {

    override fun getMode(): BankMode = modeProvider()

    override suspend fun resolve(text: String): LocalBankLookupResult {
        val mode = getMode()
        if (mode == BankMode.DISABLED) return LocalBankLookupResult.Bypassed

        return withContext(Dispatchers.IO) {
            val start = System.currentTimeMillis()
            val decision = runCatching { matchProvider(text) }
                .onFailure { e -> AppLog.e("LocalBank", "match failed: ${e.message}", e) }
                .getOrDefault(BankMatchDecision.Miss)

            val elapsed = System.currentTimeMillis() - start
            when (decision) {
                is BankMatchDecision.ExactHit -> {
                    AppLog.i("LocalBank", "Tier 1 exact hit in ${elapsed}ms (score=${"%.3f".format(decision.candidate.stemScore)})")
                    val answer = decision.candidate.question.toAiAnswer(AnswerSource.LOCAL_BANK_EXACT)
                    LocalBankLookupResult.DirectHit(listOf(answer), AnswerSource.LOCAL_BANK_EXACT)
                }
                is BankMatchDecision.NeedsRag -> {
                    AppLog.i("LocalBank", "Tier 2 candidates=${decision.candidates.size} (${decision.reason}) in ${elapsed}ms")
                    val ragBackend = runCatching { ragBackendProvider() }.getOrNull()
                    if (ragBackend != null) {
                        when (val ragOutcome = ragEngine.verify(text, decision.candidates, ragBackend)) {
                            is BankRagOutcome.Found -> {
                                return@withContext LocalBankLookupResult.DirectHit(
                                    answers = listOf(ragOutcome.answer),
                                    source = AnswerSource.LOCAL_BANK_RAG
                                )
                            }
                            is BankRagOutcome.NotFound -> {
                                if (!ragOutcome.isTransientFailure) {
                                    // Tier 3: SLM RAG 明确判定未命中 → 安全回退
                                    return@withContext if (mode == BankMode.OFFLINE_ONLY) {
                                        LocalBankLookupResult.OfflineMiss("本地题库核对未命中")
                                    } else {
                                        LocalBankLookupResult.Miss
                                    }
                                }
                                // SLM RAG 超时/连接失败/响应格式损坏 → 降级至无 RAG 的 Tier 2 回退路径，避免丢弃已召回高相似候选
                                AppLog.w(
                                    "LocalBank",
                                    "Tier 2 RAG transient failure (${ragOutcome.reason}), degrading to Tier 2 fallback"
                                )
                            }
                        }
                    }

                    // 未启用 SLM RAG 时的回退分支
                    if (mode == BankMode.OFFLINE_ONLY) {
                        val best = decision.candidates.firstOrNull()
                        if (best != null && best.stemScore >= OFFLINE_BEST_GUESS_THRESHOLD && !best.hasPolarityOrNumberMismatch) {
                            val hintAnalysis = buildString {
                                append("离线模糊参考（相似度 ${"%.0f".format(best.stemScore * 100)}%，${decision.reason}，请人工核对选项）")
                                if (best.question.analysis.isNotBlank()) {
                                    append("\n")
                                    append(best.question.analysis)
                                }
                            }
                            val answer = best.question.toAiAnswer(AnswerSource.LOCAL_BANK_BEST_GUESS)
                                .copy(analysis = hintAnalysis)
                            LocalBankLookupResult.DirectHit(listOf(answer), AnswerSource.LOCAL_BANK_BEST_GUESS)
                        } else {
                            LocalBankLookupResult.OfflineMiss("本地题库未命中高置信度原题")
                        }
                    } else {
                        val ctx = BankMatcher.formatCandidatesAsSearchContext(decision.candidates)
                        LocalBankLookupResult.WithContext(ctx, decision.candidates)
                    }
                }
                BankMatchDecision.Miss -> {
                    AppLog.d("LocalBank", "Tier 3 miss in ${elapsed}ms")
                    if (mode == BankMode.OFFLINE_ONLY) {
                        LocalBankLookupResult.OfflineMiss("本地题库未命中")
                    } else {
                        LocalBankLookupResult.Miss
                    }
                }
            }
        }
    }

    companion object {
        private const val OFFLINE_BEST_GUESS_THRESHOLD = 0.65
    }
}

/**
 * 默认本地题库查询门面（M1 Tier 1 短路 + M2 Tier 2 本地 SLM RAG / 主模型 searchContext 注入）。
 */
object DefaultLocalBankLookup : LocalBankLookup {
    private val engine = LocalBankLookupEngine()

    override fun getMode(): BankMode = engine.getMode()
    override suspend fun resolve(text: String): LocalBankLookupResult = engine.resolve(text)
}
