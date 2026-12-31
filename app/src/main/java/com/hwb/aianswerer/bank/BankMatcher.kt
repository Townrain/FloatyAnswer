package com.hwb.aianswerer.bank

import com.hwb.aianswerer.config.BankConfig
import kotlin.math.max
import kotlin.math.min

/**
 * 本地题库两阶段检索 + 三级决策路由器。
 *
 * - Stage 0：按 `stem_hash` B-Tree 毫秒级精确查找（优先覆盖精确匹配与通用题干同题干多选项）
 * - Stage 1：FTS4 分层高召回检索（仅查询 `enabled = 1` 题库）
 * - Stage 2：内存重排（Dice 0.65 + Levenshtein 0.35 + 选项集合重叠度与顺序核对 + 极性/数字一致性守卫）
 */
class BankMatcher(
    private val repository: BankRepository
) {

    fun match(
        rawScreenText: String,
        exactThreshold: Double = BankConfig.getExactThreshold(),
        candidateThreshold: Double = BankConfig.getCandidateThreshold()
    ): BankMatchDecision {
        if (rawScreenText.isBlank()) return BankMatchDecision.Miss

        val enabledBankIds = repository.getEnabledBankIds()
        if (enabledBankIds.isEmpty()) return BankMatchDecision.Miss

        val parsed = TextNormalizer.splitScreenInput(rawScreenText)
        val normStem = TextNormalizer.normalizeStem(parsed.stem)
        if (TextNormalizer.normalizedTextLength(normStem) < MIN_NORMALIZED_STEM_LEN) return BankMatchDecision.Miss

        val candidateMap = LinkedHashMap<Long, BankQuestion>()

        // Stage 0: 精确哈希快路径（B-Tree 索引，1-3ms）
        val stemHash = TextNormalizer.computeStemHash(normStem)
        val stage0Hits = repository.findByStemHash(stemHash, enabledBankIds, limit = STAGE0_LIMIT)
        stage0Hits.forEach { q ->
            candidateMap.putIfAbsent(q.id, q)
        }

        // 若未精确命中、命中通用短题干，或同题干题目数触发 Stage 0 上限，继续 FTS4 模糊/选项联合召回
        val needFts = candidateMap.isEmpty() ||
            TextNormalizer.normalizedTextLength(normStem) <= GENERIC_SHORT_STEM_LEN ||
            stage0Hits.size >= STAGE0_LIMIT
        if (needFts) {
            val queryTokens = TextNormalizer.selectQueryTokens(normStem, maxTokens = MAX_QUERY_TOKENS)
            val optionTokens = if (parsed.options.size >= 2) {
                TextNormalizer.selectOptionQueryTokens(parsed.options, maxTokens = MAX_OPTION_QUERY_TOKENS)
            } else {
                emptyList()
            }
            if (queryTokens.isNotEmpty() || optionTokens.isNotEmpty()) {
                repository.recallCandidatesFts(
                    queryTokens = queryTokens,
                    enabledBankIds = enabledBankIds,
                    maxCandidates = 40,
                    optionTokens = optionTokens
                ).forEach { q ->
                    candidateMap.putIfAbsent(q.id, q)
                }
            }
        }

        if (candidateMap.isEmpty()) return BankMatchDecision.Miss

        return decideFromCandidates(
            screenParsed = parsed,
            candidates = candidateMap.values.toList(),
            exactThreshold = exactThreshold,
            candidateThreshold = candidateThreshold
        )
    }

    companion object {
        private const val MIN_NORMALIZED_STEM_LEN = 3
        private const val GENERIC_SHORT_STEM_LEN = 12
        private const val STAGE0_LIMIT = 50
        private const val MAX_QUERY_TOKENS = 12
        private const val MAX_OPTION_QUERY_TOKENS = 8
        private const val MAX_LEVENSHTEIN_LEN = 512
        private const val OPTION_EXACT_SIMILARITY = 0.85

        /**
         * 纯内存 Stage 2 重排与三级路由决策（独立为纯函数，便于 JVM 单测直接覆盖所有边界）。
         */
        fun decideFromCandidates(
            screenParsed: ScreenParsedInput,
            candidates: List<BankQuestion>,
            exactThreshold: Double = BankConfig.DEFAULT_EXACT_THRESHOLD,
            candidateThreshold: Double = BankConfig.DEFAULT_CANDIDATE_THRESHOLD
        ): BankMatchDecision {
            val normScreenStem = TextNormalizer.normalizeStem(screenParsed.stem)
            if (TextNormalizer.normalizedTextLength(normScreenStem) < MIN_NORMALIZED_STEM_LEN || candidates.isEmpty()) {
                return BankMatchDecision.Miss
            }

            val screenBigrams = TextNormalizer.extractBigramSet(normScreenStem)
            val normScreenOptions = screenParsed.options.map { opt ->
                opt.key.uppercase() to TextNormalizer.normalizeOptionText(opt.text)
            }.filter { it.second.isNotEmpty() }

            val scored = candidates.map { candidate ->
                scoreCandidate(
                    normScreenStem = normScreenStem,
                    screenBigrams = screenBigrams,
                    normScreenOptions = normScreenOptions,
                    candidate = candidate
                )
            }.sortedWith(
                compareByDescending<MatchCandidate> { it.combinedScore }
                    .thenByDescending { it.stemScore }
                    .thenByDescending { if (it.optionsOrderSame) 1 else 0 }
            )

            val best = scored.firstOrNull() ?: return BankMatchDecision.Miss
            val effectiveScore = max(best.stemScore, best.combinedScore)
            if (effectiveScore < candidateThreshold && best.stemScore < candidateThreshold) {
                return BankMatchDecision.Miss
            }

            // 通用短题干（如“下列说法正确的是”）若选项完全不重叠，不得误判命中
            if (TextNormalizer.normalizedTextLength(normScreenStem) <= GENERIC_SHORT_STEM_LEN &&
                best.question.questionType.isChoice &&
                normScreenOptions.size >= 2 &&
                best.question.options.size >= 2 &&
                best.optionOverlap < 0.40
            ) {
                return BankMatchDecision.Miss
            }

            val top3 = scored.filter {
                max(it.stemScore, it.combinedScore) >= candidateThreshold
            }.take(3)

            // 判定是否满足 Tier 1 精确短路条件
            val meetsStemThreshold = best.stemScore >= exactThreshold
            val polaritySafe = !best.hasPolarityOrNumberMismatch
            val optionsSafe = if (best.question.questionType.isChoice) {
                best.optionsOrderSame
            } else {
                true
            }
            // 多题库冲突守卫：若第二候选同样满足高分但答案不同，则降级 Tier 2 核对而非盲目短路
            val hasConflictingTie = scored.size >= 2 &&
                scored[1].stemScore >= exactThreshold &&
                !scored[1].hasPolarityOrNumberMismatch &&
                (!best.question.questionType.isChoice || scored[1].optionsOrderSame) &&
                scored[1].question.formatAnswerText() != best.question.formatAnswerText()

            if (meetsStemThreshold && polaritySafe && optionsSafe && !hasConflictingTie) {
                return BankMatchDecision.ExactHit(best)
            }

            val reason = when {
                best.hasPolarityOrNumberMismatch -> "题干存在否定词、数字或符号差异"
                best.question.questionType.isChoice && !best.optionsOrderSame -> "选择题选项顺序或内容存在差异"
                hasConflictingTie -> "存在多条同分候选答案"
                else -> "题干模糊匹配"
            }
            return BankMatchDecision.NeedsRag(
                candidates = top3.ifEmpty { listOf(best) },
                reason = reason
            )
        }

        private fun scoreCandidate(
            normScreenStem: String,
            screenBigrams: Set<String>,
            normScreenOptions: List<Pair<String, String>>,
            candidate: BankQuestion
        ): MatchCandidate {
            // Re-normalize the raw stem at comparison time so rows persisted before the
            // operator-signature suffix was introduced retain exact-match scoring.
            val candStem = TextNormalizer.normalizeStem(candidate.stem)
            val screenText = TextNormalizer.searchableText(normScreenStem)
            val candText = TextNormalizer.searchableText(candStem)
            val diceScore = if (screenText == candText) {
                1.0
            } else {
                diceSimilarity(screenBigrams, TextNormalizer.extractBigramSet(candStem))
            }
            val editScore = if (screenText == candText) {
                1.0
            } else if (screenText.length <= MAX_LEVENSHTEIN_LEN && candText.length <= MAX_LEVENSHTEIN_LEN) {
                levenshteinSimilarity(screenText, candText)
            } else {
                diceScore
            }
            val stemScore = 0.65 * diceScore + 0.35 * editScore
            // Similarity tokens omit operators, so keep an independent guard before Tier 1.
            val polarityMismatch = TextNormalizer.hasPolarityOrNumberDifference(normScreenStem, candStem) ||
                TextNormalizer.hasSemanticSymbolDifference(normScreenStem, candStem)

            var optionOverlap = 0.0
            var optionsOrderSame = false
            if (candidate.questionType.isChoice && candidate.options.size >= 2 && normScreenOptions.size >= 2) {
                val candOptions = candidate.options.map { opt ->
                    opt.key.uppercase() to TextNormalizer.normalizeOptionText(opt.text)
                }.filter { it.second.isNotEmpty() }

                if (candOptions.size >= 2) {
                    optionOverlap = computeOptionSetOverlap(normScreenOptions, candOptions)
                    optionsOrderSame = checkOptionsOrderSame(normScreenOptions, candOptions)
                }
            }

            val combinedScore = if (candidate.questionType.isChoice &&
                normScreenOptions.size >= 2 &&
                candidate.options.size >= 2
            ) {
                if (TextNormalizer.normalizedTextLength(normScreenStem) <= GENERIC_SHORT_STEM_LEN) {
                    0.40 * stemScore + 0.60 * optionOverlap
                } else {
                    0.75 * stemScore + 0.25 * optionOverlap
                }
            } else {
                stemScore
            }

            return MatchCandidate(
                question = candidate,
                stemScore = stemScore,
                diceScore = diceScore,
                editScore = editScore,
                optionOverlap = optionOverlap,
                optionsOrderSame = optionsOrderSame,
                hasPolarityOrNumberMismatch = polarityMismatch,
                combinedScore = combinedScore
            )
        }

        private fun computeOptionSetOverlap(
            screenOpts: List<Pair<String, String>>,
            candOpts: List<Pair<String, String>>
        ): Double {
            if (screenOpts.isEmpty() || candOpts.isEmpty()) return 0.0
            var total = 0.0
            for ((_, sText) in screenOpts) {
                var bestSim = 0.0
                for ((_, cText) in candOpts) {
                    val sim = textSimilarity(sText, cText)
                    if (sim > bestSim) bestSim = sim
                }
                total += bestSim
            }
            return total / max(screenOpts.size, candOpts.size)
        }

        private fun checkOptionsOrderSame(
            screenOpts: List<Pair<String, String>>,
            candOpts: List<Pair<String, String>>
        ): Boolean {
            if (screenOpts.size != candOpts.size) return false
            val candByKey = candOpts.associate { it.first to it.second }
            for ((key, sText) in screenOpts) {
                val cText = candByKey[key] ?: return false
                if (TextNormalizer.hasPolarityOrNumberDifference(sText, cText) ||
                    TextNormalizer.hasSemanticSymbolDifference(sText, cText)
                ) return false
                if (textSimilarity(sText, cText) < OPTION_EXACT_SIMILARITY) return false
            }
            return true
        }

        internal fun textSimilarity(a: String, b: String): Double {
            val cleanA = TextNormalizer.searchableText(a)
            val cleanB = TextNormalizer.searchableText(b)
            if (cleanA.isEmpty() && cleanB.isEmpty()) {
                return if (a == b) 1.0 else 0.0
            }
            if (cleanA == cleanB) return 1.0
            if (cleanA.isEmpty() || cleanB.isEmpty()) return 0.0
            val dice = diceSimilarity(TextNormalizer.extractBigramSet(cleanA), TextNormalizer.extractBigramSet(cleanB))
            val edit = if (cleanA.length <= MAX_LEVENSHTEIN_LEN && cleanB.length <= MAX_LEVENSHTEIN_LEN) {
                levenshteinSimilarity(cleanA, cleanB)
            } else {
                dice
            }
            return 0.65 * dice + 0.35 * edit
        }

        internal fun diceSimilarity(a: Set<String>, b: Set<String>): Double {
            if (a.isEmpty() && b.isEmpty()) return 1.0
            if (a.isEmpty() || b.isEmpty()) return 0.0
            val smaller = if (a.size <= b.size) a else b
            val larger = if (a.size <= b.size) b else a
            var intersection = 0
            for (item in smaller) {
                if (item in larger) intersection++
            }
            return (2.0 * intersection) / (a.size + b.size)
        }

        internal fun levenshteinSimilarity(a: String, b: String): Double {
            if (a == b) return 1.0
            val maxLen = max(a.length, b.length)
            if (maxLen == 0) return 1.0
            val dist = levenshteinDistance(a, b)
            return (1.0 - dist.toDouble() / maxLen).coerceIn(0.0, 1.0)
        }

        private fun levenshteinDistance(a: String, b: String): Int {
            val s = if (a.length <= b.length) a else b
            val t = if (a.length <= b.length) b else a
            val m = s.length
            val n = t.length
            var prev = IntArray(m + 1) { it }
            var curr = IntArray(m + 1)
            for (j in 1..n) {
                curr[0] = j
                val tj = t[j - 1]
                for (i in 1..m) {
                    val cost = if (s[i - 1] == tj) 0 else 1
                    curr[i] = min(
                        min(curr[i - 1] + 1, prev[i] + 1),
                        prev[i - 1] + cost
                    )
                }
                val tmp = prev
                prev = curr
                curr = tmp
            }
            return prev[m]
        }

        /**
         * 将 Top-3 候选题目格式化为参考上下文，注入主模型 `searchContext`（即使主模型不支持 Tools 也能工作）。
         * 显式输出选项字母 + 选项正文，辅助模型准确重映射乱序选项。
         */
        fun formatCandidatesAsSearchContext(
            candidates: List<MatchCandidate>,
            maxChars: Int = 1800
        ): String {
            if (candidates.isEmpty()) return ""
            val sb = StringBuilder()
            sb.appendLine("以下为本地题库检索到的高相似候选原题（若屏幕选项顺序被打乱，请依据原题正确答案的实际内容重新映射为屏幕当前选项字母；若明显与屏幕题目无关或题干否定词相反，请忽略并独立作答）：")
            val perItemBudget = ((maxChars - sb.length) / candidates.size.coerceAtLeast(1)).coerceAtLeast(180)
            candidates.forEachIndexed { idx, cand ->
                val q = cand.question
                val entry = buildString {
                    appendLine("[参考${idx + 1}] (相似度 ${"%.2f".format(cand.stemScore)})")
                    appendLine("题干: ${q.stem.take(260)}")
                    if (q.options.isNotEmpty()) {
                        val optsStr = q.options.joinToString(" | ") { "${it.key}. ${it.text}" }
                        appendLine("选项: ${optsStr.take(260)}")
                    }
                    appendLine("原题答案: ${q.formatReferenceAnswer().take(180)}")
                    if (q.analysis.isNotBlank()) {
                        appendLine("解析: ${q.analysis.take(180)}")
                    }
                }
                val clipped = if (entry.length > perItemBudget) entry.take(perItemBudget) + "…\n" else entry
                if (sb.length + clipped.length <= maxChars + 120) {
                    sb.append(clipped)
                }
            }
            return sb.toString().trim()
        }
    }
}
