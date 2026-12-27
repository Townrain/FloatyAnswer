package com.hwb.aianswerer.models

/**
 * 自动复制用的纯答案提取。
 *
 * - 选择题：只保留选项字母（"B. 任天堂" → "B"，"A、C" → "AC"，"A 和 C" → "AC"）；
 *   支持常见答案前缀、大小写、多选分隔符以及 "A. 甲 C. 丙" 形式的选项列表；提取不到字母时原样返回。
 * - 填空题 / 问答题 / 题型未知：去掉首尾空白后原样返回。
 */
private val CHOICE_PREFIX = Regex(
    """^\s*(?:(?:(?:参考|标准|正确|最佳|最终|本题)?答案\s*(?:应该是|应该为|应当是|应当为|应为|应是|应该|应当|是|为|应)?\s*[：:]?\s*(?:选择题|选择|选项|选)?\s*[：:]?)|(?:(?:正确)?\s*(?:应该|应当|应|本题|故|所以|因此)?\s*(?:选择题|选择|选项|选)\s*(?:应该是|应该为|应当是|应当为|应为|应是|应该|应当|是|为|应)?\s*[：:]?))\s*"""
)
private val ENGLISH_AND = Regex("""\s+(?:and|AND)\s+""")
private val LOWERCASE_OPTION_MARKER = Regex("""(?<![A-Za-z])([a-z])(?=\s*[.．。\)）])""")
private val UPPERCASE_OPTION_LIST = Regex(
    """^([A-Z](?:\s*(?:[,，、/;；:：&+\-]|和|与|及|以及)?\s*[A-Z])*)(?![A-Za-z])"""
)
private val UPPERCASE_OPTION_LIST_WITH_TEXT = Regex(
    """^([A-Z])(?![A-Za-z])(?:\s*[.、．。:：)）]\s*[^A-Za-z]*?(?<![（(])([A-Z])(?![A-Za-z])(?!\s+[a-z]))+"""
)
private val LOWERCASE_OPTION_LIST = Regex(
    """[a-z](?:\s*(?:[,，、/;；:：&+\-]|和|与|及|以及|\s)\s*[A-Za-z])*(?:\s*(?:项|均正确|均对|两项|三项|四项|都正确))?\s*[。.!！]?"""
)
private val SHORT_LOWERCASE_OPTION_LIST = Regex("""[a-z]{1,4}""")
private val NON_LETTER = Regex("""[^A-Za-z]""")

fun AIAnswer.toPureCopyAnswer(): String {
    val raw = answer.orEmpty().trim()
    if (raw.isEmpty()) return raw
    if (!isChoiceQuestionType(questionType.orEmpty())) return raw
    return extractChoiceLetters(raw) ?: raw
}

/** 多题时每题纯答案一行（不带题号前缀），单题时即纯答案本身。 */
fun buildAutoCopyText(answers: List<AIAnswer>): String =
    answers.map { it.toPureCopyAnswer() }.filter { it.isNotBlank() }.joinToString("\n")

private fun extractChoiceLetters(text: String): String? {
    var candidate = stripChoicePrefix(text).ifEmpty { text }
    // 英文连接词不是选项字母：先归一为分隔符，避免 "A and C" 被当成 AANDC。
    candidate = ENGLISH_AND.replace(candidate, "、")
    // 小写选项标记（如 "b. 任天堂"、"a. 甲 c. 丙"）先提升为大写，再复用同一套解析。
    candidate = LOWERCASE_OPTION_MARKER.replace(candidate) { it.groupValues[1].uppercase() }

    val first = candidate.firstOrNull() ?: return null
    if (first in 'A'..'Z') {
        val compact = UPPERCASE_OPTION_LIST.find(candidate)?.groupValues?.get(1)
            ?.replace(NON_LETTER, "")
        val withText = UPPERCASE_OPTION_LIST_WITH_TEXT.find(candidate)?.value
            ?.replace(NON_LETTER, "")
        return listOfNotNull(compact, withText).maxByOrNull { it.length }?.uppercase()?.ifEmpty { null }
    }

    if (first in 'a'..'z') {
        val normalized = when {
            SHORT_LOWERCASE_OPTION_LIST.matches(candidate) -> candidate
            LOWERCASE_OPTION_LIST.matches(candidate) -> candidate
            else -> return null
        }.uppercase()
        return UPPERCASE_OPTION_LIST.find(normalized)?.groupValues?.get(1)
            ?.replace(NON_LETTER, "")
            ?.uppercase()
            ?.ifEmpty { null }
    }
    return null
}

/** 允许 "答案：" / "正确答案选" / "选择" / "故选：" 等前缀叠加（如 "答案：正确选项B"）。 */
private fun stripChoicePrefix(text: String): String {
    var current = text.trim()
    repeat(2) {
        val next = current.replaceFirst(CHOICE_PREFIX, "").trim()
        if (next.isEmpty() || next == current) return current
        current = next
    }
    return current
}

private fun isChoiceQuestionType(type: String): Boolean =
    type.contains("选择") || type.contains("单选") || type.contains("多选") ||
        type.contains("不定项") || type.contains("判断") || type.contains("choice", ignoreCase = true)
