package com.hwb.aianswerer.bank

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.hwb.aianswerer.models.AIAnswer

/**
 * 题库题目类型（与 Shiroha JSON schema 兼容）。
 */
enum class QuestionType(val wireValue: String, val displayLabel: String) {
    SINGLE("SINGLE", "单选题"),
    MULTIPLE("MULTIPLE", "多选题"),
    JUDGE("JUDGE", "判断题"),
    BLANK("BLANK", "填空题"),
    SHORT("SHORT", "简答题");

    val isChoice: Boolean
        get() = this == SINGLE || this == MULTIPLE

    fun toAiQuestionType(): String = when (this) {
        SINGLE -> "单选题"
        MULTIPLE -> "多选题"
        JUDGE -> "判断题"
        BLANK -> "填空题"
        SHORT -> "问答题"
    }

    companion object {
        fun fromRaw(
            raw: String?,
            options: List<BankOption> = emptyList(),
            answers: List<String> = emptyList(),
            blankAnswers: List<List<String>> = emptyList()
        ): QuestionType {
            val norm = raw?.trim()?.lowercase().orEmpty()
            return when {
                norm in setOf("single", "single_choice", "singlechoice", "radio") ||
                    norm.contains("单选") -> SINGLE
                norm in setOf("multiple", "multi", "multiple_choice", "multiplechoice", "checkbox", "indefinite") ||
                    norm.contains("多选") || norm.contains("不定项") -> MULTIPLE
                norm in setOf("judge", "tf", "true_false", "truefalse", "boolean", "judgment") ||
                    norm.contains("判断") -> JUDGE
                norm in setOf("blank", "fill", "fill_blank", "fill_in_the_blank", "completion") ||
                    norm.contains("填空") -> BLANK
                norm in setOf("short", "essay", "qa", "subjective", "open", "brief") ||
                    norm.contains("简答") || norm.contains("问答") || norm.contains("论述") -> SHORT
                else -> inferType(options, answers, blankAnswers)
            }
        }

        private fun inferType(
            options: List<BankOption>,
            answers: List<String>,
            blankAnswers: List<List<String>>
        ): QuestionType {
            if (options.size >= 2) {
                val letterCount = answers.sumOf { ans ->
                    val compact = ans.trim().uppercase().replace(Regex("""[\s,，、;；/|&+]+"""), "")
                    if (compact.matches(Regex("[A-H]{1,8}"))) compact.length else 0
                }
                return if (letterCount > 1 || answers.size > 1) MULTIPLE else SINGLE
            }
            if (blankAnswers.any { group -> group.any(String::isNotBlank) }) return BLANK
            val single = answers.firstOrNull()?.trim()?.lowercase().orEmpty()
            if (single in setOf("对", "错", "正确", "错误", "是", "否", "true", "false", "t", "f", "√", "×", "✓", "✗")) {
                return JUDGE
            }
            return if (answers.size > 1) BLANK else SHORT
        }
    }
}

/**
 * 答案来源标记（用于悬浮窗徽标展示及“改用主模型重答”判定）。
 */
enum class AnswerSource(val wireValue: String, val badgeLabel: String?) {
    CLOUD("CLOUD", null),
    LOCAL_BANK_EXACT("LOCAL_BANK_EXACT", "题库精确"),
    LOCAL_BANK_RAG("LOCAL_BANK_RAG", "题库核对"),
    LOCAL_BANK_CONTEXT("LOCAL_BANK_CONTEXT", "题库辅助"),
    LOCAL_BANK_BEST_GUESS("LOCAL_BANK_BEST_GUESS", "题库参考");

    val isFromLocalBank: Boolean
        get() = this != CLOUD

    companion object {
        fun fromWireValue(raw: String?): AnswerSource =
            entries.firstOrNull { it.wireValue.equals(raw, ignoreCase = true) } ?: CLOUD
    }
}

/**
 * 题库元数据。
 */
data class BankMeta(
    val id: String,
    val name: String,
    val description: String = "",
    val enabled: Boolean = true,
    val questionCount: Int = 0,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L
)

/**
 * 选择题选项。
 */
data class BankOption(
    val key: String,
    val text: String
)

/**
 * 本地题库中的一道题目。
 */
data class BankQuestion(
    val id: Long = 0L,
    val bankId: String,
    val questionType: QuestionType,
    val stem: String,
    val normalizedStem: String,
    val stemHash: String,
    val contentHash: String,
    val options: List<BankOption> = emptyList(),
    val answer: List<String> = emptyList(),
    val blankAnswers: List<List<String>> = emptyList(),
    val analysis: String = "",
    val category: String = ""
) {
    /**
     * 构造可供悬浮窗展示与自动复制的答案文本（不包含解析，解析由 [AIAnswer.analysis] 独立携带）。
     */
    fun formatAnswerText(): String {
        if (questionType.isChoice) {
            val normalizedLetters = answer
                .flatMap { token ->
                    val trimmed = token.trim()
                    if (trimmed.matches(Regex("[A-Ha-h]{1,8}"))) {
                        trimmed.uppercase().map { it.toString() }
                    } else {
                        listOf(trimmed)
                    }
                }
                .filter { it.isNotBlank() }
                .distinct()
            if (normalizedLetters.size == 1) {
                val key = normalizedLetters.first()
                val optText = options.firstOrNull { it.key.equals(key, ignoreCase = true) }?.text
                return if (!optText.isNullOrBlank()) "$key. $optText" else key
            }
            if (normalizedLetters.isNotEmpty()) {
                return normalizedLetters.joinToString("")
            }
        }
        if (questionType == QuestionType.BLANK) {
            val blanks = if (answer.isNotEmpty()) {
                answer
            } else {
                blankAnswers.mapNotNull { alts -> alts.firstOrNull { it.isNotBlank() } }
            }
            if (blanks.isNotEmpty()) return blanks.joinToString("；")
        }
        return answer.filter { it.isNotBlank() }.joinToString("；")
    }

    /**
     * 格式化原题答案（同时附带选项字母与选项正文，供 RAG / 主模型参考重映射乱序选项）。
     */
    fun formatReferenceAnswer(): String {
        if (questionType.isChoice && options.isNotEmpty()) {
            val letters = answer.flatMap { token ->
                val trimmed = token.trim()
                if (trimmed.matches(Regex("[A-Ha-h]{1,8}"))) {
                    trimmed.uppercase().map { it.toString() }
                } else {
                    listOf(trimmed)
                }
            }.distinct()
            if (letters.isNotEmpty()) {
                return letters.joinToString("、") { key ->
                    val optText = options.firstOrNull { it.key.equals(key, ignoreCase = true) }?.text
                    if (!optText.isNullOrBlank()) "$key（$optText）" else key
                }
            }
        }
        return formatAnswerText()
    }

    fun toAiAnswer(source: AnswerSource): AIAnswer = AIAnswer(
        question = stem,
        questionType = questionType.toAiQuestionType(),
        answer = formatAnswerText().ifBlank { "未提供答案" },
        options = options.takeIf { it.isNotEmpty() }?.map { "${it.key}. ${it.text}" },
        analysis = analysis.trim().ifBlank { null },
        source = source.wireValue
    )
}

/**
 * 候选匹配结果。
 */
data class MatchCandidate(
    val question: BankQuestion,
    val stemScore: Double,
    val diceScore: Double,
    val editScore: Double,
    val optionOverlap: Double,
    val optionsOrderSame: Boolean,
    val hasPolarityOrNumberMismatch: Boolean,
    val combinedScore: Double
)

/**
 * 三级匹配路由决策结果。
 */
sealed interface BankMatchDecision {
    /** Tier 1: 高置信精确命中，可跳过云端模型直接返回。 */
    data class ExactHit(val candidate: MatchCandidate) : BankMatchDecision
    /** Tier 2: 候选模糊命中或选项乱序，需要 SLM RAG 或主模型参考核对。 */
    data class NeedsRag(val candidates: List<MatchCandidate>, val reason: String) : BankMatchDecision
    /** Tier 3: 未命中本地题库。 */
    data object Miss : BankMatchDecision
}

/**
 * R8 Full Mode 安全的手动 JSON 序列化/反序列化工具（零匿名 TypeToken）。
 */
internal object BankJsonCodec {

    fun serializeOptions(options: List<BankOption>): String {
        val arr = JsonArray()
        options.forEach { opt ->
            val obj = JsonObject()
            obj.addProperty("key", opt.key)
            obj.addProperty("text", opt.text)
            arr.add(obj)
        }
        return arr.toString()
    }

    fun deserializeOptions(json: String?): List<BankOption> {
        if (json.isNullOrBlank()) return emptyList()
        return runCatching {
            val elem = JsonParser.parseString(json)
            if (!elem.isJsonArray) return emptyList()
            elem.asJsonArray.mapNotNull { item ->
                if (!item.isJsonObject) return@mapNotNull null
                val obj = item.asJsonObject
                val key = obj.get("key")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
                val text = obj.get("text")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
                if (key.isEmpty() && text.isEmpty()) null else BankOption(key, text)
            }
        }.getOrDefault(emptyList())
    }

    fun serializeStringList(items: List<String>): String {
        val arr = JsonArray()
        items.forEach { arr.add(it) }
        return arr.toString()
    }

    fun deserializeStringList(json: String?): List<String> {
        if (json.isNullOrBlank()) return emptyList()
        return runCatching {
            val elem = JsonParser.parseString(json)
            if (!elem.isJsonArray) return emptyList()
            elem.asJsonArray.mapNotNull { item ->
                if (item.isJsonNull) null else item.asString
            }
        }.getOrDefault(emptyList())
    }

    fun serializeBlankAnswers(blanks: List<List<String>>): String {
        val outer = JsonArray()
        blanks.forEach { group ->
            val inner = JsonArray()
            group.forEach { inner.add(it) }
            outer.add(inner)
        }
        return outer.toString()
    }

    fun deserializeBlankAnswers(json: String?): List<List<String>> {
        if (json.isNullOrBlank()) return emptyList()
        return runCatching {
            val elem = JsonParser.parseString(json)
            if (!elem.isJsonArray) return emptyList()
            elem.asJsonArray.mapNotNull { item ->
                if (!item.isJsonArray) return@mapNotNull null
                item.asJsonArray.mapNotNull { sub ->
                    if (sub.isJsonNull) null else sub.asString
                }
            }
        }.getOrDefault(emptyList())
    }
}
