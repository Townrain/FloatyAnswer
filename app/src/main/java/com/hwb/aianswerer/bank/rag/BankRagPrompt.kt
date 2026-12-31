package com.hwb.aianswerer.bank.rag

import com.hwb.aianswerer.bank.MatchCandidate

/**
 * 闭卷 4 行键值响应解析结果。
 */
sealed interface RagParseResult {
    data class Found(
        val matchIndex: Int, // 1-based index into candidates (1..3)
        val answer: String,
        val brief: String
    ) : RagParseResult

    data class NotFound(
        val reason: String,
        val isExplicitNotFound: Boolean = false
    ) : RagParseResult
}

/**
 * 本地 SLM RAG 专用闭卷提示词构造器与严格 4 行键值响应解析器。
 *
 * 硬约束：
 * - 不复用 `Constants.buildSystemPrompt(...)`，不挂载任何 web_search / MCP 工具；
 * - 最多 3 条候选，总输入控制在 <= 1,800 字符（约 1,200 tokens）内；
 * - 任何格式损坏、缺失必填字段、越界 MATCH 或非 FOUND 状态一律安全返回 [RagParseResult.NotFound]。
 */
object BankRagPrompt {

    const val MAX_CANDIDATES = 3
    const val DEFAULT_MAX_USER_CHARS = 1800
    private const val MAX_SCREEN_CHARS = 560
    private const val MAX_BRIEF_CHARS = 60

    val SYSTEM_PROMPT: String = """
你是本地题库核对助手。你只能严格依据下方【参考题库】回答【屏幕题目】，禁止使用外部知识猜测或编造。
规则：
1. 判断参考题库中是否存在与屏幕题目实质相同的原题或微调题。
2. 若屏幕选项顺序被打乱，必须依据原题“正确答案的实际内容”重新映射出屏幕当前对应的选项字母。
3. 若屏幕题干存在否定词翻转（如“正确”变“不正确”、“属于”变“不属于”）或关键数字/条件变化导致原题答案不再适用，或参考题库中没有匹配题目，STATUS 必须输出 NOT_FOUND。

严格按以下 4 行纯文本格式输出，禁止输出 Markdown、代码块或多余解释：
STATUS: FOUND 或 NOT_FOUND
MATCH: 命中的参考编号（1、2 或 3；未命中写 0）
ANSWER: 屏幕题目对应的最终答案（未命中留空）
BRIEF: 一句话说明匹配依据或选项映射（不超过 40 字）
    """.trimIndent()

    private val THINK_BLOCK_REGEX = Regex("""<think>[\s\S]*?</think>""", RegexOption.IGNORE_CASE)
    private val CODE_FENCE_REGEX = Regex("""^```[a-zA-Z0-9_-]*\s*$""")
    private val KEY_VALUE_REGEX = Regex("""^\s*(?:[-*•]\s*)?(?:\*\*)?(STATUS|MATCH|ANSWER|BRIEF)(?:\*\*)?\s*[:：]\s*(.*)$""", RegexOption.IGNORE_CASE)
    private val FIRST_INT_REGEX = Regex("""\d+""")
    private val NOT_FOUND_ANSWER_SENTINELS = setOf(
        "not_found", "not found", "none", "null", "n/a", "无", "空", "未命中", "无匹配", "无法确定"
    )

    /**
     * 构建严格受预算约束的闭卷用户消息，包含【屏幕题目】与 Top-3【参考题库】（显式附带选项字母与正文）。
     */
    fun buildUserPrompt(
        screenText: String,
        candidates: List<MatchCandidate>,
        maxChars: Int = DEFAULT_MAX_USER_CHARS
    ): String {
        val clippedScreen = screenText.trim().let {
            if (it.length > MAX_SCREEN_CHARS) it.take(MAX_SCREEN_CHARS) + "…" else it
        }
        val topCandidates = candidates.take(MAX_CANDIDATES)
        val header = "【屏幕题目】\n$clippedScreen\n\n【参考题库】\n"
        if (topCandidates.isEmpty()) return header.trim()

        val remainingBudget = (maxChars - header.length).coerceAtLeast(240)
        val perCandidateBudget = (remainingBudget / topCandidates.size).coerceAtLeast(120)

        val sb = StringBuilder(minOf(maxChars + 64, header.length + remainingBudget + 64))
        sb.append(header)
        topCandidates.forEachIndexed { idx, cand ->
            val block = formatSingleCandidate(idx + 1, cand, perCandidateBudget)
            if (sb.length + block.length <= maxChars) {
                sb.append(block)
            } else {
                val room = maxChars - sb.length
                if (room > 40) {
                    sb.append(block.take(room - 1)).append('…')
                }
            }
        }
        return sb.toString().trim()
    }

    private fun formatSingleCandidate(index: Int, cand: MatchCandidate, charBudget: Int): String {
        val q = cand.question
        val stemCap = (charBudget * 0.38).toInt().coerceIn(60, 240)
        val optsCap = (charBudget * 0.32).toInt().coerceIn(60, 220)
        val ansCap = (charBudget * 0.20).toInt().coerceIn(40, 140)
        val analysisCap = (charBudget * 0.20).toInt().coerceIn(0, 120)

        val raw = buildString {
            appendLine("[参考$index] (相似度 ${"%.2f".format(cand.stemScore)})")
            appendLine("题干: ${clip(q.stem, stemCap)}")
            if (q.options.isNotEmpty()) {
                val opts = q.options.joinToString(" | ") { "${it.key}. ${it.text}" }
                appendLine("选项: ${clip(opts, optsCap)}")
            }
            appendLine("原题答案: ${clip(q.formatReferenceAnswer(), ansCap)}")
            if (q.analysis.isNotBlank() && analysisCap >= 24) {
                appendLine("解析: ${clip(q.analysis, analysisCap)}")
            }
        }
        return if (raw.length <= charBudget) raw else raw.take((charBudget - 2).coerceAtLeast(1)) + "…\n"
    }

    private fun clip(text: String, maxLen: Int): String {
        val singleLine = text.trim().replace(Regex("""\s+"""), " ")
        return if (singleLine.length <= maxLen) singleLine else singleLine.take((maxLen - 1).coerceAtLeast(1)) + "…"
    }

    /**
     * 逐行解析 4 行键值输出；任何缺失、越界或非法状态均返回 [RagParseResult.NotFound]。
     */
    fun parseResponse(raw: String?, candidateCount: Int): RagParseResult {
        if (raw.isNullOrBlank()) return RagParseResult.NotFound("模型返回空响应")
        if (candidateCount <= 0) return RagParseResult.NotFound("无可用参考候选")

        // 剥离推理模型可能附带的 <think>...</think> 块，并忽略 Markdown 代码围栏行
        val cleaned = THINK_BLOCK_REGEX.replace(raw, "").trim()
        if (cleaned.isEmpty()) return RagParseResult.NotFound("剥离思考标签后响应为空")

        var status: String? = null
        var matchRaw: String? = null
        var answer: String? = null
        var brief = ""

        for (line in cleaned.lineSequence()) {
            val trimmed = line.trim()
            if (trimmed.isEmpty() || CODE_FENCE_REGEX.matches(trimmed)) continue
            val m = KEY_VALUE_REGEX.matchEntire(trimmed) ?: continue
            val key = m.groupValues[1].uppercase()
            val value = m.groupValues[2].trim().trim('`', '"', '\'')
            when (key) {
                "STATUS" -> if (status == null) status = value
                "MATCH" -> if (matchRaw == null) matchRaw = value
                "ANSWER" -> if (answer == null) answer = value
                "BRIEF" -> if (brief.isEmpty()) brief = value
            }
        }

        val normalizedStatus = status?.uppercase()?.replace(Regex("""[\s\-]+"""), "_")
        if (normalizedStatus == "NOT_FOUND") {
            return RagParseResult.NotFound("STATUS=NOT_FOUND", isExplicitNotFound = true)
        }
        if (normalizedStatus != "FOUND") {
            return RagParseResult.NotFound("STATUS=${status ?: "MISSING"}", isExplicitNotFound = false)
        }

        val matchIndex = matchRaw?.let { FIRST_INT_REGEX.find(it)?.value?.toIntOrNull() } ?: 0
        if (matchIndex !in 1..minOf(candidateCount, MAX_CANDIDATES)) {
            return RagParseResult.NotFound("MATCH 越界: ${matchRaw ?: "MISSING"}")
        }

        val cleanedAnswer = answer?.trim().orEmpty()
        if (cleanedAnswer.isEmpty() || cleanedAnswer.lowercase() in NOT_FOUND_ANSWER_SENTINELS) {
            return RagParseResult.NotFound("ANSWER 为空或为未命中占位符")
        }

        val cleanedBrief = brief.trim().take(MAX_BRIEF_CHARS)
        return RagParseResult.Found(
            matchIndex = matchIndex,
            answer = cleanedAnswer,
            brief = cleanedBrief
        )
    }
}
