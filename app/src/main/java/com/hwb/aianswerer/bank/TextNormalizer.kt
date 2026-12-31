package com.hwb.aianswerer.bank

import java.security.MessageDigest
import java.text.Normalizer

/**
 * 屏幕 OCR / 读屏文本拆分结果：题干与解析出的选项列表。
 */
data class ScreenParsedInput(
    val stem: String,
    val options: List<BankOption>
)

/**
 * 题干归一化、CJK 2-gram 分词、选项提取、哈希计算与极性/数字守卫。
 *
 * 所有方法均为纯 Kotlin 实现，无 Android 框架依赖，可在 JVM 单元测试与真机环境一致运行。
 */
object TextNormalizer {

    /**
     * Private-use separators keep semantic operators and Unicode identifiers in normalized values used by hashes,
     * while remaining invisible to the CJK/Latin FTS tokenizer below.
     */
    private const val SYMBOL_SIGNATURE_SEPARATOR = '\uE000'
    private const val SYMBOL_TOKEN_SEPARATOR = '\uE001'

    /** Longest operators come first so e.g. `<=` is kept as one semantic token. */
    private val SEMANTIC_OPERATOR_REGEX = Regex(
        """<=>|<<=|>>=|//=|\*\*=|===|!==|!{2,}|!=|==|<=|>=|<>|<<|>>|//|\*\*|&&|\|\||->|=>|:=|\+\+|--|[<>=!+*/%&|^~×÷−±≤≥≠≡∧∨-]"""
    )

    // 开头题号：1. / 1、 / (1) / （1） / 第1题 / Q1:
    private val LEADING_NUMBER_REGEX = Regex(
        """^\s*(?:第\s*\d+\s*题\s*[:：.、)）]?|\d+\s*[.、)）:：．]|\(\s*\d+\s*\)\s*[.、:：]?|（\s*\d+\s*）\s*[.、:：]?|\[?\s*[Qq]\s*\d+\s*\]?\s*[:：.、]?)\s*"""
    )

    // 开头题型标签：(单选题) / 【判断】 / [多选]
    private val LEADING_TYPE_TAG_REGEX = Regex(
        """^\s*[\(（【\[]\s*(?:单项选择|多项选择|不定项选择|单选|多选|不定项|判断|填空|简答|问答|选择|是非)题?\s*[\)）】\]]\s*"""
    )

    // 全角中文填空括号占位符（在全角转半角前剥离，兼容句首与句中无空格的 （） / 【】）
    private val FULLWIDTH_BLANK_PLACEHOLDER_REGEX = Regex(
        """（\s*）|【\s*】"""
    )

    // 半角填空占位符：____ / 汉字后紧跟的 () / 带空格的 ( ) 与 [ ]（保留函数调用 foo()、Python 空元组 () 与空列表 []）
    private val BLANK_PLACEHOLDER_REGEX = Regex(
        """(?<![A-Za-z0-9])_{2,}(?![A-Za-z0-9])|(?<=[\u4E00-\u9FFF])\(\s*\)|\(\s+\)|\[\s+\]"""
    )

    // 选项前缀（用于选项正文归一化：要求显式括号或选项标点，避免误删 "C language" / "A binary tree" 首字母）
    private val OPTION_PREFIX_REGEX = Regex(
        """^\s*(?:[\(（]\s*[A-Ha-h]\s*[\)）]\s*|[A-Ha-h]\s*[.、:：．)）]\s*)"""
    )

    // 屏幕输入中的选项标记（行首出现的 A./A、/A)/（A） 等；无标点空格仅限大写 A-H 且排除赋值/运算符，避免误拆代码行 "a = 1"）
    private val LINE_OPTION_REGEX = Regex(
        """(?:^|[\n\r])\s*(?:[\(（]\s*([A-Ha-h])\s*[\)）]|([A-Ha-h])\s*[.、:：．)）]|([A-H])[ \t]+(?=\S)(?![=<>+\-*/(\[]))\s*"""
    )

    // 同行内联选项标记（如 "A. 甲  B. 乙  C. 丙  D. 丁"）
    private val INLINE_OPTION_REGEX = Regex(
        """(?:^|\s)(?:[\(（]\s*([A-Ha-h])\s*[\)）]|([A-Ha-h])\s*[.、:：．)）])\s*"""
    )

    private val ASCII_DIGIT_RUN_REGEX = Regex("""[0-9]+""")

    // 高频中文考试停用二元组（FTS4 检索时降权过滤，避免命成千上万条泛化题干）
    private val CJK_STOP_BIGRAMS = setOf(
        "下列", "以下", "关于", "说法", "正确", "错误", "的是", "属于", "不属", "不是",
        "哪项", "哪个", "哪些", "哪一", "一项", "选项", "表述", "叙述", "描述", "判断",
        "选择", "题目", "问题", "答案", "其中", "包括", "不包", "有关", "理解", "下列"
    )

    // 否定/极性敏感汉字（出现差异时禁止 Tier 1 精确短路）
    private val POLARITY_CJK_CHARS = setOf(
        '不', '非', '无', '未', '错', '误', '否', '没', '反',
        '仅', '只', '最', '增', '减', '升', '降', '对', '正', '假', '真'
    )

    // 中文数字敏感字（如“三次握手”vs“四次挥手”）
    private val CJK_NUMBER_CHARS = setOf(
        '零', '一', '二', '两', '三', '四', '五', '六', '七', '八', '九', '十', '百', '千', '万'
    )

    // 英文否定/极性敏感词
    private val POLARITY_EN_WORDS = setOf(
        "not", "no", "non", "never", "false", "true", "incorrect", "correct",
        "wrong", "right", "except", "least", "most", "only", "without", "increase", "decrease"
    )

    /**
     * 全角转半角（ASCII 可见字符与全角空格）。
     */
    fun toHalfWidth(input: String): String {
        if (input.isEmpty()) return input
        val sb = StringBuilder(input.length)
        for (ch in input) {
            when {
                ch == '\u3000' -> sb.append(' ')
                ch in '\uFF01'..'\uFF5E' -> sb.append((ch.code - 0xFEE0).toChar())
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    /**
     * 题干归一化：全角转半角、转小写、去开头题号/题型标签、去填空占位符、去标点与空白。
     */
    fun normalizeStem(raw: String): String {
        if (raw.isBlank()) return ""
        var text = FULLWIDTH_BLANK_PLACEHOLDER_REGEX.replace(raw.trim(), "")
        text = toHalfWidth(text).trim()
        // 最多剥离两层前导标记（兼容 "1. (单选题) ..." 或 "(单选题) 1. ..."）
        repeat(2) {
            val next = text
                .replaceFirst(LEADING_NUMBER_REGEX, "")
                .replaceFirst(LEADING_TYPE_TAG_REGEX, "")
                .trim()
            if (next == text) return@repeat
            text = next
        }
        text = BLANK_PLACEHOLDER_REGEX.replace(text, "")
        val sb = StringBuilder(text.length)
        for (ch in text) {
            val lower = ch.lowercaseChar()
            if (isCjk(lower) || lower in 'a'..'z' || lower in '0'..'9') {
                sb.append(lower)
            }
        }
        // Sign the cleaned text so stripped question numbers/type labels and punctuation do not
        // become part of semantic identity. Operator and Unicode identifier symbols remain.
        return appendSemanticSymbolSignature(sb.toString(), text)
    }

    /**
     * 选项正文归一化：去除 A./B、 等标签后保留有效正文字符。
     */
    fun normalizeOptionText(raw: String): String {
        if (raw.isBlank()) return ""
        val stripped = toHalfWidth(raw).trim().replaceFirst(OPTION_PREFIX_REGEX, "")
        val sb = StringBuilder(stripped.length)
        for (ch in stripped) {
            val lower = ch.lowercaseChar()
            if (isCjk(lower) || lower in 'a'..'z' || lower in '0'..'9') {
                sb.append(lower)
            }
        }
        return appendSemanticSymbolSignature(sb.toString(), stripped)
    }

    /**
     * 将归一化文本切分为空格分隔的 FTS 索引词：
     * - 连续 ASCII 字母/数字保留为完整词；
     * - 连续 CJK 汉字生成 2-gram 滑动窗口（单字保留自身）；
     * - 相邻重复词去重。
     */
    fun toSearchTokens(normalized: String): String {
        val tokens = tokenizeToList(normalized)
        if (tokens.isEmpty()) return ""
        val sb = StringBuilder(tokens.size * 3)
        var prev: String? = null
        for (tok in tokens) {
            if (tok == prev) continue
            if (sb.isNotEmpty()) sb.append(' ')
            sb.append(tok)
            prev = tok
        }
        return sb.toString()
    }

    /**
     * 从归一化文本中提取词集合（供 Dice 相似度计算）。
     */
    fun extractBigramSet(normalized: String): Set<String> = tokenizeToList(normalized).toSet()

    /**
     * 从归一化题干中挑选最具区分度的检索词（最多 [maxTokens] 个），
     * 自动过滤泛化高频题干停用词，供 FTS4 分层检索使用。
     */
    fun selectQueryTokens(normalized: String, maxTokens: Int = 12): List<String> {
        val distinct = tokenizeToList(normalized).distinct()
        if (distinct.isEmpty()) return emptyList()
        val informative = distinct.filterNot { it in CJK_STOP_BIGRAMS }
        val pool = if (informative.isNotEmpty()) informative else distinct
        if (pool.size <= maxTokens) return pool

        // 优先保留较长的 ASCII 词与均匀采样覆盖整条题干的 CJK bigram
        val asciiWords = pool.filter { it.first() in 'a'..'z' || it.first() in '0'..'9' }
            .sortedByDescending { it.length }
        val cjkBigrams = pool.filter { isCjk(it.first()) }

        val picked = LinkedHashSet<String>(maxTokens)
        for (word in asciiWords) {
            if (picked.size >= maxTokens / 2 && cjkBigrams.isNotEmpty()) break
            picked.add(word)
            if (picked.size >= maxTokens) return picked.toList()
        }
        val remaining = maxTokens - picked.size
        if (remaining > 0 && cjkBigrams.isNotEmpty()) {
            if (cjkBigrams.size <= remaining) {
                picked.addAll(cjkBigrams)
            } else {
                // 等步长采样，确保局部 OCR 噪声不会毁掉全部查询词
                val step = cjkBigrams.size.toDouble() / remaining
                for (i in 0 until remaining) {
                    val idx = (i * step).toInt().coerceIn(0, cjkBigrams.lastIndex)
                    picked.add(cjkBigrams[idx])
                }
            }
        }
        if (picked.size < maxTokens) {
            for (tok in pool) {
                picked.add(tok)
                if (picked.size >= maxTokens) break
            }
        }
        return picked.toList()
    }

    /**
     * 从屏幕选项列表中提取最具区分度的检索词（供通用题干结合 `options_tokens` FTS4 召回）。
     */
    fun selectOptionQueryTokens(options: List<BankOption>, maxTokens: Int = 8): List<String> {
        if (options.isEmpty() || maxTokens <= 0) return emptyList()
        val combinedNorm = options.mapNotNull { opt ->
            normalizeOptionText(opt.text).takeIf { it.isNotEmpty() }
        }
        if (combinedNorm.isEmpty()) return emptyList()
        val perOptionCap = (maxTokens / combinedNorm.size.coerceAtLeast(1)).coerceAtLeast(2)
        val picked = LinkedHashSet<String>(maxTokens)
        for (norm in combinedNorm) {
            val toks = selectQueryTokens(norm, maxTokens = perOptionCap)
            for (tok in toks) {
                picked.add(tok)
                if (picked.size >= maxTokens) return picked.toList()
            }
        }
        return picked.toList()
    }

    /**
     * 合并选项的 FTS 索引文本。
     */
    fun optionsToSearchTokens(options: List<BankOption>): String {
        if (options.isEmpty()) return ""
        return options.mapNotNull { opt ->
            val norm = normalizeOptionText(opt.text)
            toSearchTokens(norm).ifBlank { null }
        }.joinToString(" ")
    }

    /**
     * 计算 SHA-256 前 16 字节（32 位小写十六进制）。
     */
    fun sha256Prefix16(text: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        val sb = StringBuilder(32)
        for (i in 0 until 16) {
            val v = digest[i].toInt() and 0xFF
            sb.append(HEX_CHARS[v ushr 4])
            sb.append(HEX_CHARS[v and 0x0F])
        }
        return sb.toString()
    }

    /** Returns the searchable text prefix without any private-use semantic signature suffix. */
    fun searchableText(normalized: String): String =
        normalized.substringBefore(SYMBOL_SIGNATURE_SEPARATOR)

    /**
     * 题干哈希（非唯一索引，用于 Stage 0 毫秒级精确查找）。
     */
    fun computeStemHash(normalizedStem: String): String = sha256Prefix16(
        searchableText(normalizedStem)
    )

    /** Number of searchable stem characters, excluding the appended semantic-signature payload. */
    fun normalizedTextLength(normalizedStem: String): Int =
        searchableText(normalizedStem).length

    /**
     * 题目内容唯一去重哈希（包含归一化题干、选项、答案，以及按空分组的全部填空同义答案）：
     * - 选择题将答案字母解析为对应的归一化选项正文集合后再排序哈希，保证：
     *   1) 选项乱序且答案同步重映射的同一题算出相同哈希（正确去重）；
     *   2) 选项互换但答案字母不变（指向不同选项内容）的两题算出不同哈希（不误删）。
     * - 防止“下列说法正确的是”等高频通用题干被误判重复而静默丢弃。
     */
    fun computeContentHash(
        normalizedStem: String,
        options: List<BankOption>,
        answer: List<String>,
        blankAnswers: List<List<String>> = emptyList()
    ): String {
        val optionByKey = options.associate { opt ->
            opt.key.trim().uppercase() to normalizeOptionText(opt.text)
        }
        val sortedOpts = options
            .map { normalizeOptionText(it.text) }
            .filter { it.isNotEmpty() }
            .sorted()
            .joinToString("\u0001")
        val normAns = answer
            .flatMap { raw ->
                val trimmed = toHalfWidth(raw).trim()
                val upper = trimmed.uppercase()
                if (optionByKey.isNotEmpty() && upper.matches(Regex("^[A-H]{1,8}$"))) {
                    upper.map { ch ->
                        val key = ch.toString()
                        optionByKey[key]?.takeIf { it.isNotEmpty() } ?: key.lowercase()
                    }
                } else {
                    listOf(normalizeOptionText(trimmed).ifEmpty { trimmed.lowercase() })
                }
            }
            .filter { it.isNotEmpty() }
            .sorted()
            .joinToString("\u0001")
        val normBlankAnswers = blankAnswers.joinToString("\u0003") { group ->
            group.asSequence()
                .map { raw ->
                    val trimmed = toHalfWidth(raw).trim()
                    normalizeOptionText(trimmed).ifEmpty { trimmed.lowercase() }
                }
                .filter(String::isNotEmpty)
                .distinct()
                .sorted()
                .joinToString("\u0002")
        }
        // For blank questions the grouped accepted-answer set is authoritative. The legacy
        // `answer` field often mirrors only each group's first synonym, so including it would
        // make an otherwise identical question hash differently when synonym order changes.
        val identityAnswer = if (blankAnswers.isEmpty()) normAns else ""
        val basePayload = "$normalizedStem\u0000$sortedOpts\u0000$identityAnswer"
        val payload = if (blankAnswers.isEmpty()) basePayload else "$basePayload\u0000$normBlankAnswers"
        return sha256Prefix16(payload)
    }

    /**
     * Conservatively checks whether two raw or already-normalized strings contain different
     * mathematical/programming operators. Normalized values carry a private-use suffix so old
     * stored normalized text can still be checked from its original stem by callers.
     */
    fun hasSemanticSymbolDifference(a: String, b: String): Boolean =
        semanticSymbolSignature(a) != semanticSymbolSignature(b)

    private fun appendSemanticSymbolSignature(normalized: String, raw: String): String {
        val signature = semanticSymbolSignature(raw)
        if (signature.isEmpty()) return normalized
        return buildString(normalized.length + signature.sumOf { it.length + 1 } + 1) {
            append(normalized)
            append(SYMBOL_SIGNATURE_SEPARATOR)
            append(signature.joinToString(SYMBOL_TOKEN_SEPARATOR.toString()))
        }
    }

    private fun semanticSymbolSignature(rawOrNormalized: String): List<String> {
        val separatorIndex = rawOrNormalized.indexOf(SYMBOL_SIGNATURE_SEPARATOR)
        if (separatorIndex >= 0) {
            val encoded = rawOrNormalized.substring(separatorIndex + 1)
            if (encoded.isEmpty()) return emptyList()
            return encoded.split(SYMBOL_TOKEN_SEPARATOR).filter { it.isNotEmpty() }
        }

        val normalized = normalizeTypographicQuotes(
            Normalizer.normalize(toHalfWidth(rawOrNormalized), Normalizer.Form.NFC)
        )
        val signature = mutableListOf<String>()
        var index = 0
        while (index < normalized.length) {
            val operator = SEMANTIC_OPERATOR_REGEX.matchAt(normalized, index)
            if (operator != null) {
                val token = when (operator.value) {
                    "≤" -> "<="
                    "≥" -> ">="
                    "≠" -> "!="
                    "×" -> "*"
                    "÷" -> "/"
                    "−" -> "-"
                    "!" -> if (isSemanticBang(normalized, index, operator.range.last + 1)) "!" else null
                    else -> operator.value
                }
                token?.let(signature::add)
                index = operator.range.last + 1
                continue
            }

            val codePoint = normalized.codePointAt(index)
            if (isSemanticStructuralPunctuation(normalized, index, codePoint)) {
                signature.add("SYNTAX:${codePoint.toString(16).uppercase()}")
            } else if (isNumericSeparator(normalized, index, codePoint)) {
                signature.add("NUMERIC_SEPARATOR:$codePoint")
            } else if (isSemanticResidualCodePoint(codePoint)) {
                signature.add("U+${codePoint.toString(16).uppercase()}")
            }
            index += Character.charCount(codePoint)
        }
        return signature
    }

    /** Unify typographic curly quotes with ASCII quotes so prose quotes match OCR straight quotes while preserving code quote distinctions. */
    private fun normalizeTypographicQuotes(text: String): String {
        if (text.none { it == '\u2018' || it == '\u2019' || it == '\u201C' || it == '\u201D' }) return text
        val sb = StringBuilder(text.length)
        for (ch in text) {
            when (ch) {
                '\u2018', '\u2019' -> sb.append('\'')
                '\u201C', '\u201D' -> sb.append('"')
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    /** Preserve ASCII delimiters and punctuation that can change expression structure. */
    private fun isSemanticStructuralPunctuation(text: String, index: Int, codePoint: Int): Boolean {
        when (codePoint) {
            '('.code, ')'.code, '['.code, ']'.code, '{'.code, '}'.code,
            '\\'.code, '\''.code, '"'.code, '`'.code, '_'.code, '$'.code, '@'.code, '#'.code -> return true
            ','.code, '.'.code, ':'.code, ';'.code, '?'.code -> Unit
            else -> return false
        }
        var before = index
        while (before > 0) {
            val previous = text.codePointBefore(before)
            if (!Character.isWhitespace(previous)) break
            before -= Character.charCount(previous)
        }
        if (before == 0) return false
        val previousCodePoint = text.codePointBefore(before)
        if (!isSyntaxIdentifierNeighbor(previousCodePoint)) return false

        var after = index + Character.charCount(codePoint)
        while (after < text.length) {
            val next = text.codePointAt(after)
            if (!Character.isWhitespace(next)) return isSyntaxIdentifierNeighbor(next)
            after += Character.charCount(next)
        }
        if (codePoint == '?'.code && !text.substring(0, index).any(Char::isWhitespace)) {
            return isSyntaxIdentifierNeighbor(previousCodePoint)
        }
        return false
    }

    private fun isSyntaxIdentifierNeighbor(codePoint: Int): Boolean {
        if (codePoint in 0x4E00..0x9FFF) return false
        return Character.isLetterOrDigit(codePoint) || codePoint == '_'.code ||
            when (codePoint) {
                ')'.code, ']'.code, '}'.code, '('.code, '['.code, '{'.code -> true
                else -> false
            }
    }

    /** Exclamation marks can be punctuation or a unary/postfix operator. Preserve code-like uses. */
    private fun isSemanticBang(text: String, start: Int, end: Int): Boolean {
        val previous = if (start > 0) text.codePointBefore(start) else null
        val next = if (end < text.length) text.codePointAt(end) else null
        if (previous == null || next == null) {
            if (previous == null) return next != null && text.substring(end).any { !it.isWhitespace() }
            if (Character.isDigit(previous)) return true
            if (previous in 0x0041..0x005A || previous in 0x0061..0x007A) {
                val prefix = text.substring(0, start)
                val hasMathContext = SEMANTIC_OPERATOR_REGEX.findAll(prefix).any { it.value != "!" }
                val hasCodeDelimiter = prefix.any {
                    it in setOf('(', ')', '[', ']', '{', '}', '\\', '\'', '"', '`', '_')
                }
                return !prefix.any(Char::isWhitespace) || hasMathContext || hasCodeDelimiter
            }
            return false
        }
        if (Character.isWhitespace(previous)) {
            if (!Character.isWhitespace(next)) return true
            val previousNonWhitespace = text.substring(0, start).trimEnd().lastOrNull()
            val beginsUnaryExpression = previousNonWhitespace == null ||
                previousNonWhitespace in "([{,:=+-*/&|^~"
            return beginsUnaryExpression && text.substring(end).any { !it.isWhitespace() }
        }
        if (previous in setOf('('.code, '['.code, '{'.code, ','.code, ':'.code, '='.code, '+'.code, '-'.code, '*'.code, '/'.code, '&'.code, '|'.code, '^'.code, '~'.code)) {
            return true
        }
        if (Character.isDigit(previous)) return true
        if (Character.isWhitespace(next)) return false
        return previous in 0x0041..0x005A || previous in 0x0061..0x007A
    }

    /** Preserve semantic Unicode categories that the ASCII/CJK FTS text normalizer drops. */
    private fun isSemanticResidualCodePoint(codePoint: Int): Boolean {
        // ASCII letters/digits are already represented in the base normalized text. Their
        // repetition here would make harmless formatting prefixes look like semantic changes.
        if (codePoint <= 0x7F) return false
        val type = Character.getType(codePoint)
        return when (type) {
            Character.UPPERCASE_LETTER.toInt(),
            Character.LOWERCASE_LETTER.toInt(),
            Character.TITLECASE_LETTER.toInt(),
            Character.MODIFIER_LETTER.toInt(),
            Character.OTHER_LETTER.toInt() -> codePoint > 0x7F && !isCjk(codePoint.toChar())
            Character.DECIMAL_DIGIT_NUMBER.toInt(),
            Character.LETTER_NUMBER.toInt(),
            Character.OTHER_NUMBER.toInt(),
            Character.NON_SPACING_MARK.toInt(),
            Character.COMBINING_SPACING_MARK.toInt(),
            Character.ENCLOSING_MARK.toInt(),
            Character.MATH_SYMBOL.toInt(),
            Character.CURRENCY_SYMBOL.toInt(),
            Character.MODIFIER_SYMBOL.toInt(),
            Character.OTHER_SYMBOL.toInt() -> true
            else -> false
        }
    }

    /** Decimal and ratio punctuation is semantic when it separates two digits. */
    private fun isNumericSeparator(text: String, index: Int, codePoint: Int): Boolean {
        if (codePoint != '.'.code && codePoint != ','.code && codePoint != ':'.code) return false
        val nextIndex = index + Character.charCount(codePoint)
        if (nextIndex >= text.length || !Character.isDigit(text.codePointAt(nextIndex))) return false
        if (index > 0 && Character.isDigit(text.codePointBefore(index))) return true
        if (codePoint != '.'.code) return false
        if (index == 0 || Character.isWhitespace(text.codePointBefore(index))) return true
        val previousNonWhitespace = text.substring(0, index).trimEnd().lastOrNull()
        return previousNonWhitespace == null || previousNonWhitespace in "=+-*/(^"
    }

    /**
     * 从 OCR / 读屏文本中拆分题干与选项（存在 A、B 及以上有序选项前缀时拆分，否则整体作为题干）。
     */
    fun splitScreenInput(raw: String): ScreenParsedInput {
        val normalized = toHalfWidth(raw).replace("\r\n", "\n").replace('\r', '\n').trim()
        if (normalized.isEmpty()) return ScreenParsedInput("", emptyList())

        val lineMatches = LINE_OPTION_REGEX.findAll(normalized).toList()
        extractOrderedOptions(normalized, lineMatches)?.let { return it }

        val inlineMatches = INLINE_OPTION_REGEX.findAll(normalized).toList()
        extractOrderedOptions(normalized, inlineMatches)?.let { return it }

        return ScreenParsedInput(normalized, emptyList())
    }

    private fun extractOrderedOptions(text: String, matches: List<MatchResult>): ScreenParsedInput? {
        if (matches.size < 2) return null
        // 找到第一个 'A' 选项开始的最长连续选项序列（A -> B -> C...）
        val startIdx = matches.indexOfFirst { matchOptionLetter(it) == 'A' }
        if (startIdx < 0) return null

        val chain = mutableListOf<Pair<Char, MatchResult>>()
        var expected = 'A'
        for (i in startIdx until matches.size) {
            val m = matches[i]
            val letter = matchOptionLetter(m)
            if (letter == expected && expected <= 'H') {
                chain.add(letter to m)
                expected = (expected.code + 1).toChar()
            } else if (chain.size >= 2 && letter > expected && letter <= 'H') {
                // 允许 OCR 偶发漏掉中间某个字母，但必须严格递增
                chain.add(letter to m)
                expected = (letter.code + 1).toChar()
            }
        }
        if (chain.size < 2) return null

        val stemEnd = chain.first().second.range.first
        val stem = text.substring(0, stemEnd).trim()
        if (stem.isEmpty()) return null

        val options = chain.mapIndexed { idx, (letter, match) ->
            val contentStart = match.range.last + 1
            val contentEnd = if (idx + 1 < chain.size) chain[idx + 1].second.range.first else text.length
            val body = text.substring(contentStart, contentEnd).trim()
            BankOption(key = letter.toString(), text = body)
        }.filter { it.text.isNotEmpty() }

        if (options.size < 2) return null
        return ScreenParsedInput(stem = stem, options = options)
    }

    private fun matchOptionLetter(match: MatchResult): Char {
        val raw = match.groupValues.drop(1).firstOrNull { it.isNotEmpty() } ?: return ' '
        return raw[0].uppercaseChar()
    }

    /**
     * 极性与数字一致性守卫：
     * 检测两段已归一化文本是否在否定/极性敏感词、中文数字或阿拉伯数字上存在差异。
     * 用于拦截“正确的是”与“不正确的是”、“三次握手”与“四次挥手”等高相似但语义相反的 Tier 1 误短路。
     */
    fun hasPolarityOrNumberDifference(normA: String, normB: String): Boolean {
        val cleanA = searchableText(normA)
        val cleanB = searchableText(normB)
        if (cleanA == cleanB) return false

        // 1. 阿拉伯数字序列必须完全一致
        val digitsA = ASCII_DIGIT_RUN_REGEX.findAll(cleanA).map { it.value }.toList().sorted()
        val digitsB = ASCII_DIGIT_RUN_REGEX.findAll(cleanB).map { it.value }.toList().sorted()
        if (digitsA != digitsB) return true

        // 2. 中文数字字符频次必须一致
        if (charCounts(cleanA, CJK_NUMBER_CHARS) != charCounts(cleanB, CJK_NUMBER_CHARS)) return true

        // 3. 否定/极性敏感汉字频次必须一致
        if (charCounts(cleanA, POLARITY_CJK_CHARS) != charCounts(cleanB, POLARITY_CJK_CHARS)) return true

        // 4. 英文极性敏感词频次必须一致
        val enWordsA = extractAsciiWords(cleanA).filter { it in POLARITY_EN_WORDS }.groupingBy { it }.eachCount()
        val enWordsB = extractAsciiWords(cleanB).filter { it in POLARITY_EN_WORDS }.groupingBy { it }.eachCount()
        if (enWordsA != enWordsB) return true

        return false
    }

    private fun charCounts(text: String, targetSet: Set<Char>): Map<Char, Int> {
        var map: MutableMap<Char, Int>? = null
        for (ch in text) {
            if (ch in targetSet) {
                if (map == null) map = HashMap()
                map[ch] = (map[ch] ?: 0) + 1
            }
        }
        return map ?: emptyMap()
    }

    private fun extractAsciiWords(normalized: String): List<String> {
        val result = mutableListOf<String>()
        var i = 0
        while (i < normalized.length) {
            if (normalized[i] in 'a'..'z') {
                val start = i
                while (i < normalized.length && normalized[i] in 'a'..'z') i++
                result.add(normalized.substring(start, i))
            } else {
                i++
            }
        }
        return result
    }

    private fun tokenizeToList(normalized: String): List<String> {
        // Semantic signatures are used for exact identity and safety checks. Keep them out of
        // FTS and fuzzy similarity tokens so operator/Unicode metadata cannot skew retrieval.
        val searchable = normalized.substringBefore(SYMBOL_SIGNATURE_SEPARATOR)
        if (searchable.isEmpty()) return emptyList()
        val tokens = ArrayList<String>(searchable.length)
        var i = 0
        val n = searchable.length
        while (i < n) {
            val ch = searchable[i]
            when {
                ch in 'a'..'z' || ch in '0'..'9' -> {
                    val start = i
                    while (i < n && (searchable[i] in 'a'..'z' || searchable[i] in '0'..'9')) {
                        i++
                    }
                    tokens.add(searchable.substring(start, i))
                }
                isCjk(ch) -> {
                    val start = i
                    while (i < n && isCjk(searchable[i])) {
                        i++
                    }
                    val runLen = i - start
                    if (runLen == 1) {
                        tokens.add(searchable.substring(start, start + 1))
                    } else {
                        for (pos in start until i - 1) {
                            tokens.add(searchable.substring(pos, pos + 2))
                        }
                    }
                }
                else -> i++
            }
        }
        return tokens
    }

    internal fun isCjk(ch: Char): Boolean = ch in '\u4E00'..'\u9FFF'

    private val HEX_CHARS = "0123456789abcdef".toCharArray()
}
