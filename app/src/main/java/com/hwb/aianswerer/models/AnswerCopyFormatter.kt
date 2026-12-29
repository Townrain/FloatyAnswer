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
private val ENGLISH_AND = Regex("""(?:[,，、]\s*|\s+)and\s+""", RegexOption.IGNORE_CASE)

/**
 * 选项字母只认 A-H：可避免把 DNA 里的 N 等无关字母算进来。
 * 如果题库以后支持更多选项，只需调整这里的分支范围。
 */
private const val OPTION_LETTERS = "A-Ha-h"
private val LETTER_IN_LIST = Regex("""[A-Ha-h]""")

/** 纯选项列表："AC" / "A、C" / "A, C" / "A C" / "A和C" */
private val PURE_COMPACT_OPTION_LIST = Regex("""^[$OPTION_LETTERS]{1,8}\s*[。.!！]*$""")
private val PURE_SEPARATED_OPTION_LIST = Regex(
    """^[$OPTION_LETTERS](?:\s*(?:以及|[,，、/;；:：&+\-|]|和|与|及)\s*[$OPTION_LETTERS]|\s+[$OPTION_LETTERS])+\s*[。.!！]*$"""
)

/** 带括号的选项标记："(A) Apple (C) Cherry" / "（A）甲 （C）丙" */
private val PARENTHESIZED_OPTION_MARKER = Regex(
    """[(（]\s*([$OPTION_LETTERS])\s*[)）]"""
)

/**
 * 带正文的选项标记：只接受「边界（行首或分隔符后）+ 单个选项字母 + 选项标点」。
 * 例如 "B. 维生素C" 里的 C 前面是汉字，"B. A型血" 里的 A 后面是汉字，
 * "B、DNA" 里的 D 后面不是选项标点，因此都不会被误认。
 * 负向前瞻排除 A.M. / U.S.A. 这类缩写中间的单字母加点。
 */
private val OPTION_MARKER = Regex(
    """(?:^|[\s;；,，、|/\n])([$OPTION_LETTERS])(?=(?:[.．](?![A-Za-z]\.))|[、)）:：。])"""
)

/** 无标点但开头明确是选项字母，例如 "B 维生素C" / "B（A选项错误）"。 */
private val LEADING_OPTION = Regex("""^([$OPTION_LETTERS])(?![A-Za-z])""")

/** 选项列表后的正确性说明，"A、C均正确" / "A and C are correct" 不应丢掉后续字母。 */
private val ANSWER_QUALIFIER_SUFFIX = Regex(
    """(?:[，,；;]?\s*(?:\s*(?:are|is)\s+(?:both\s+|all\s+)?(?:the\s+)?(?:correct|right)(?:\s+(?:answers?|choices?))?|(?:两项|三项|四项|两个|三个|四个|项)?(?:均|都|全部)?(?:正确选项|正确|选对|对)|两项|三项|四项|两个|三个|四个|项|[（(]\s*(?:均|都|全部)?(?:正确选项|正确|选对|对)\s*[）)]))[。.!！]*\s*$""",
    RegexOption.IGNORE_CASE
)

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
    // 一并归一英文连接词前的可选逗号，避免 "A, C, and E" 产生两个相邻分隔符。
    candidate = ENGLISH_AND.replace(candidate, "、")
    candidate = stripTrailingQualifier(candidate)

    // 1. 纯选项列表：如 "AC"、"A、C"、"A, C"、"A C"。
    //    分隔符之间必须是单个字母，所以 "B、DNA"、"B、BAD" 不会进入这里。
    if (PURE_COMPACT_OPTION_LIST.matches(candidate)) {
        return uniqueOptionLetters(candidate.uppercase())
    }
    if (PURE_SEPARATED_OPTION_LIST.matches(candidate)) {
        return uniqueOptionLetters(candidate)
    }

    // 2. 带正文或带括号的选项标记：优先按结构提取，而不是扫描整串大写字母。
    extractOptionMarkers(candidate)?.let { return it }

    // 3. 兜底："B 维生素C"、"B（A选项错误）" 这类开头明确是选项字母的答案。
    return LEADING_OPTION.find(candidate)?.groupValues?.get(1)?.uppercase()
}

private fun stripTrailingQualifier(text: String): String {
    val stripped = ANSWER_QUALIFIER_SUFFIX.replace(text, "").trim()
    return stripped.ifEmpty { text }
}

private fun uniqueOptionLetters(text: String): String =
    LETTER_IN_LIST.findAll(text)
        .map { it.value.uppercase() }
        .distinct()
        .joinToString("")

private fun extractOptionMarkers(text: String): String? {
    val markers = mutableListOf<Pair<Int, String>>()
    val parenthesized = PARENTHESIZED_OPTION_MARKER.findAll(text).toList()
    val parenthesizedStartsList = parenthesized.firstOrNull()?.range?.first == 0
    parenthesized.forEach { match ->
        val start = match.range.first
        val precededByBoundary = start == 0 || text.getOrNull(start - 1)?.let { it in " \t\n;；,，、|/" } == true
        if (parenthesizedStartsList || precededByBoundary) {
            markers += start to match.groupValues[1].uppercase()
        }
    }
    OPTION_MARKER.findAll(text).forEach { match ->
        markers += match.range.first to match.groupValues[1].uppercase()
    }
    if (markers.isEmpty()) return null
    return markers.sortedBy { it.first }
        .map { it.second }
        .distinct()
        .joinToString("")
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
