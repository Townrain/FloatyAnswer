package com.hwb.aianswerer.bank.importer

import com.hwb.aianswerer.bank.BankOption
import com.hwb.aianswerer.bank.BankQuestion
import com.hwb.aianswerer.bank.QuestionType
import com.hwb.aianswerer.bank.TextNormalizer
import java.io.InputStream

/**
 * 纯文本题库多模式解析器（Clean-Room 实现）：
 *
 * 支持 4 类常见形态：
 * 1. 标准题库文本：编号/无编号题干 + 多行/同行选项 + `答案：...` + 可选多行/带编号 `解析：...`
 * 2. 紧凑括号嵌答：题干括号中直接嵌入答案，如 `1. ...（B）` / `1. ...（√）` / `1. ...（对）`
 * 3. 尾部集中答案区：题目列表后附 `参考答案` / `答案解析` 区段，按题号自动回填答案与解析
 * 4. 双文件合并（[parseDualFiles]）：独立题目文件 + 独立答案文件按题号精确合并
 *
 * 内置防误拆守卫：
 * - 解析段内出现 `1. ... 2. ...` 编号要点时不会误拆成新题目；
 * - 代码片段（含大括号/分号/缩进/关键字及 `a.length` 等成员访问）不会误拆成题干或选项。
 */
object PlainTextQuizImporter : BankImportStrategy {

    override val id: String = "plain_text_quiz"
    override val name: String = "纯文本题库 (.txt)"

    // 章节/题型标题行（用于传播默认题型上下文）
    private val SECTION_HEADER_REGEX = Regex(
        """^\s*(?:[一二三四五六七八九十百]+[、.．\s]|第[一二三四五六七八九十\d]+[部分章节篇]\s*|[（(][一二三四五六七八九十\d]+[)）]\s*|#+\s*)?(?:单项选择|多项选择|不定项选择|单选|多选|不定项|判断|是非|填空|简答|问答|论述|名词解释)题?.*$"""
    )

    // 尾部答案区总标题（支持 "参考答案" / "答案与解析" / "=== 答案 ===" / "## 答案" 等装饰标题）
    private val TRAILING_ANSWER_SECTION_REGEX = Regex(
        """^\s*(?:(?:[=\-*#【\[]+\s*答案\s*[=\-*#】\]：:]*)|(?:[=\-*#【\[]*\s*)?(?:参考答案|标准答案|答案与解析|答案及解析|答案解析|试题答案|答案部分|答案汇总|答案区|Answers?)(?:\s*[=\-*#】\]：:]*)?)\s*$""",
        RegexOption.IGNORE_CASE
    )

    // 题目起始编号：1. / 1、 / (1) / （1） / 第1题 / Q1:
    private val QUESTION_START_REGEX = Regex(
        """^\s*(?:第\s*(\d{1,4})\s*题\s*[:：.、)）]?|(\d{1,4})\s*[.、．)）:：]|\(\s*(\d{1,4})\s*\)\s*[.、:：]?|（\s*(\d{1,4})\s*）\s*[.、:：]?|[Qq]\s*(\d{1,4})\s*[:：.、])\s*(.*)$"""
    )

    // 独立答案行：答案：B / 【答案】AC / 正确答案: 正确 / Answer: B
    private val ANSWER_LINE_REGEX = Regex(
        """^\s*(?:【\s*(?:参考|标准|正确)?答案\s*】|\[(?:参考|标准|正确)?答案\]|(?:参考|标准|正确)?答案|Answers?)\s*[:：]?\s*(.*)$""",
        RegexOption.IGNORE_CASE
    )

    // 独立解析行：解析：... / 【解析】... / Explanation: ...
    private val ANALYSIS_LINE_REGEX = Regex(
        """^\s*(?:【\s*(?:答案)?(?:解析|详解|分析|说明)\s*】|\[(?:答案)?(?:解析|详解|分析)\]|(?:答案)?(?:解析|详解|分析|Explanation|Rationale))\s*[:：]?\s*(.*)$""",
        RegexOption.IGNORE_CASE
    )

    // 选项行：A. xxx / A、xxx / (A) xxx / （A）xxx / A) xxx
    private val OPTION_LINE_REGEX = Regex(
        """^\s*(?:[\(（]\s*([A-Ha-h])\s*[\)）]|([A-Ha-h])\s*[.、．)）:：])\s*(.+)$"""
    )

    // 同行多选项：A. 甲  B. 乙  C. 丙  D. 丁
    private val INLINE_MULTI_OPTIONS_REGEX = Regex(
        """(?:^|\s)(?:[\(（]\s*([A-Ha-h])\s*[\)）]|([A-Ha-h])\s*[.、．)）:：])\s*"""
    )

    // 括号内嵌选择题或判断题答案：（B） / (AC) / （√） / （×） / （对） / （错）
    private val INLINE_PAREN_ANSWER_REGEX = Regex(
        """[\(（]\s*([A-Ha-h]{1,6}|[A-Ha-h](?:[,，、\s]+[A-Ha-h]){1,5}|对|错|正确|错误|√|×|✓|✗|T|F|true|false)\s*[\)）]""",
        RegexOption.IGNORE_CASE
    )

    // 尾部答案区的单条编号答案：1. B / 1、AC / (1) 正确 解析：xxx
    private val TRAILING_SINGLE_ANSWER_REGEX = Regex(
        """^\s*(?:第\s*(\d{1,4})\s*题\s*[:：.、]?|(\d{1,4})\s*[.、．)）:：]|\(\s*(\d{1,4})\s*\)\s*[:：.]?|（\s*(\d{1,4})\s*）\s*[:：.]?)\s*(.+)$"""
    )

    // 尾部答案区紧凑区间格式：1-5: ABCDA / 1-5 ABCDB / 1~5：ABCCD
    private val TRAILING_RANGE_ANSWER_REGEX = Regex(
        """^\s*(\d{1,4})\s*[-~—至到]\s*(\d{1,4})\s*[:：.\s]\s*([A-Ha-h对错√×✓✗TF\s,，、]+)$""",
        RegexOption.IGNORE_CASE
    )

    // 同行多个编号答案：1.A 2.B 3.CD 4.对
    private val TRAILING_INLINE_PAIRS_REGEX = Regex(
        """(\d{1,4})\s*[.、．)）:：]\s*([A-Ha-h]{1,6}|正确|错误|对|错|√|×|✓|✗|true|false)""",
        RegexOption.IGNORE_CASE
    )

    // 代码行特征守卫（防止代码块里的缩进、方法调用、控制流语句被误拆）
    private val CODE_LINE_PATTERNS = listOf(
        Regex("""^\s*(?:public|private|protected|static|class|interface|fun|def|import|package|return|const|let|var|struct|typedef|#include)\b"""),
        Regex("""^\s*(?:if|for|while|switch|catch|else)\s*\(.*\)\s*\{?\s*$"""),
        Regex("""^\s*[{}];?\s*$"""),
        Regex("""^\s*//|^\s*/\*|^\s*\*/"""),
        Regex("""^\s*[a-zA-Z_]\w*\.[a-zA-Z_]\w*\s*\(""") // 如 a.length() / b.toString()，避免把 a. 当成选项 A
    )

    private val TYPE_TAG_IN_STEM_REGEX = Regex(
        """[\(（【\[]\s*(单项选择|多项选择|不定项选择|单选|多选|不定项|判断|是非|填空|简答|问答)题?\s*[\)）】\]]"""
    )

    override fun score(fileName: String, sampleText: String): Int {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        val trimmed = sampleText.trimStart()
        if (trimmed.isEmpty()) return 0
        if (trimmed.startsWith("{") || trimmed.startsWith("[")) return 0
        if (ext in setOf("json", "jsonl", "ndjson", "csv", "tsv")) return 0

        val hasNumberedQ = QUESTION_START_REGEX.containsMatchIn(sampleText)
        val hasOptions = OPTION_LINE_REGEX.containsMatchIn(sampleText) ||
            INLINE_MULTI_OPTIONS_REGEX.findAll(sampleText).count() >= 2
        val hasAnswer = ANSWER_LINE_REGEX.containsMatchIn(sampleText) ||
            TRAILING_ANSWER_SECTION_REGEX.containsMatchIn(sampleText) ||
            INLINE_PAREN_ANSWER_REGEX.containsMatchIn(sampleText)

        return when {
            ext in setOf("txt", "md", "text") && (hasNumberedQ || hasOptions || hasAnswer) -> 90
            ext in setOf("txt", "md", "text") -> 70
            hasNumberedQ && (hasOptions || hasAnswer) -> 65
            else -> 0
        }
    }

    override fun preview(
        fileName: String,
        openStream: () -> InputStream,
        mappingOverride: FieldMapping?
    ): ImportPreview {
        val parsed = parseAll("preview", fileName, openStream, mappingOverride)
        val warnings = parsed.warnings.toMutableList()
        if (parsed.questions.isEmpty()) {
            warnings.add("规则解析未识别到完整题目，可尝试附加独立答案文件或使用「AI 辅助清洗」")
        }
        return ImportPreview(
            strategyId = id,
            strategyName = name,
            suggestedBankName = parsed.bankName,
            detectedFields = emptyList(),
            autoMapping = FieldMapping(stemField = "stem", answerField = "answer"),
            needsManualMapping = false,
            sampleQuestions = parsed.questions.take(5),
            totalEstimatedRows = parsed.questions.size,
            warnings = warnings
        )
    }

    override fun parseAll(
        bankId: String,
        fileName: String,
        openStream: () -> InputStream,
        mappingOverride: FieldMapping?
    ): ImportParseResult {
        val (rawText, charset) = openStream().use { BankImportRouter.decodeStreamWithCharset(it) }
        val bankName = BankImportRouter.stripExtension(fileName).ifBlank { "纯文本题库" }
        val result = parseText(bankId = bankId, bankName = bankName, rawText = rawText)
        return if (charset != Charsets.UTF_8) {
            result.copy(warnings = result.warnings + "已自动按 ${charset.name()} 编码解析")
        } else {
            result
        }
    }

    /**
     * 双文件合并解析：从独立题目文本与独立答案文本按题号（或顺序）合并构建题库。
     */
    fun parseDualFiles(
        bankId: String,
        bankName: String,
        questionsStream: () -> InputStream,
        answersStream: () -> InputStream
    ): ImportParseResult {
        val (qText, _) = questionsStream().use { BankImportRouter.decodeStreamWithCharset(it) }
        val (aText, _) = answersStream().use { BankImportRouter.decodeStreamWithCharset(it) }
        return parseDualText(bankId, bankName, qText, aText)
    }

    fun parseDualText(
        bankId: String,
        bankName: String,
        questionsText: String,
        answersText: String
    ): ImportParseResult {
        val drafts = parseQuestionBlocks(questionsText)
        val answerMap = parseAnswerSection(answersText)
        return finalizeDrafts(bankId, bankName, drafts, answerMap)
    }

    fun parseText(
        bankId: String,
        bankName: String,
        rawText: String
    ): ImportParseResult {
        val normalizedText = rawText.replace("\r\n", "\n").replace('\r', '\n')
        val lines = normalizedText.split('\n')

        // 检测是否存在尾部集中答案区（避免把位于文件开头 20% 内的标题误判为尾部答案区）
        val trailingIdx = findTrailingAnswerSectionIndex(lines)
        val (questionPart, trailingAnswerPart) = if (trailingIdx >= 0) {
            lines.subList(0, trailingIdx).joinToString("\n") to
                lines.subList(trailingIdx + 1, lines.size).joinToString("\n")
        } else {
            normalizedText to ""
        }

        val drafts = parseQuestionBlocks(questionPart)
        val trailingAnswers = if (trailingAnswerPart.isNotBlank()) {
            parseAnswerSection(trailingAnswerPart)
        } else {
            ParsedAnswerSection.EMPTY
        }
        return finalizeDrafts(bankId, bankName, drafts, trailingAnswers)
    }

    private data class QuestionDraft(
        val number: Int?,
        val sectionIndex: Int = 0,
        val sectionTypeHint: String?,
        val stemLines: MutableList<String> = mutableListOf(),
        val options: MutableList<BankOption> = mutableListOf(),
        var answer: String = "",
        val analysisLines: MutableList<String> = mutableListOf(),
        var inAnalysis: Boolean = false
    )

    private data class ExternalAnswerEntry(
        val answer: String,
        val analysis: String = ""
    )

    private data class ParsedAnswerSection(
        val bySectionAndNumber: Map<Pair<Int, Int>, ExternalAnswerEntry>,
        val byNumberFallback: Map<Int, ExternalAnswerEntry>
    ) {
        private val hasMultipleSections: Boolean = bySectionAndNumber.keys.any { it.first > 0 }

        fun isEmpty(): Boolean = bySectionAndNumber.isEmpty() && byNumberFallback.isEmpty()

        fun lookup(
            sectionIndex: Int,
            number: Int,
            allowCrossSectionFallback: Boolean = true
        ): ExternalAnswerEntry? {
            bySectionAndNumber[sectionIndex to number]?.let { return it }
            if (hasMultipleSections || !allowCrossSectionFallback) return null
            return byNumberFallback[number]
        }

        companion object {
            val EMPTY = ParsedAnswerSection(emptyMap(), emptyMap())
        }
    }

    private enum class ParsePhase { STEM, OPTIONS, ANSWER, ANALYSIS }

    /**
     * 查找真正的「尾部集中答案区」起始行：
     * - 从后向前定位候选标题行，确保后续区段不含选择题选项行、不含重复的独立「参考答案/答案：」题内标记，
     *   不含未在解析内的问号题干，且确实能解析出至少一条编号/区间答案；
     * - 防止选择题或无选项判断/填空题内单独起行写「参考答案」「答案解析」时误判为尾部答案区而截断全文。
     */
    private fun findTrailingAnswerSectionIndex(lines: List<String>): Int {
        val nonEmptyIndices = lines.indices.filter { lines[it].isNotBlank() }
        if (nonEmptyIndices.size < 4) return -1
        for (i in lines.lastIndex downTo 0) {
            val line = lines[i].trim()
            if (line.isEmpty() || !TRAILING_ANSWER_SECTION_REGEX.matches(line)) continue
            val nonEmptyBefore = nonEmptyIndices.count { it < i }
            if (nonEmptyBefore < 2) continue

            val tailLines = lines.subList(i + 1, lines.size)
            val tailNonEmpty = tailLines.map { it.trim() }.filter { it.isNotEmpty() }
            if (tailNonEmpty.isEmpty()) continue

            // 若后文包含选择题选项行、重复的独立答案标题/题内答案行，说明后面仍有独立题目（如无选项判断题库）
            val hasLaterQuestionMarkers = tailNonEmpty.any { tl ->
                OPTION_LINE_REGEX.matches(tl) ||
                    extractInlineOptionsFromLine(tl).size >= 2 ||
                    TRAILING_ANSWER_SECTION_REGEX.matches(tl) ||
                    (!ANALYSIS_LINE_REGEX.matches(tl) && ANSWER_LINE_REGEX.matches(tl))
            }
            if (hasLaterQuestionMarkers) continue

            val parsedTail = parseAnswerSection(tailLines.joinToString("\n"))
            if (!parsedTail.isEmpty()) {
                return i
            }
        }
        return -1
    }

    private fun parseQuestionBlocks(text: String): List<QuestionDraft> {
        val lines = text.replace("\r\n", "\n").replace('\r', '\n').split('\n')
        val drafts = mutableListOf<QuestionDraft>()
        var current: QuestionDraft? = null
        var phase = ParsePhase.STEM
        var sectionTypeHint: String? = null
        var sectionIndex = 0
        var hasDraftInSection = false
        var inCodeFence = false
        var lastQuestionNumber = 0
        var sawBlankLineInAnalysis = false

        fun flushCurrent() {
            val d = current ?: return
            if (d.stemLines.any { it.isNotBlank() }) {
                drafts.add(d)
                hasDraftInSection = true
            }
            current = null
            phase = ParsePhase.STEM
            sawBlankLineInAnalysis = false
        }

        for (rawLine in lines) {
            val trimmed = rawLine.trim()

            // Markdown 代码围栏守卫：围栏内部绝不拆题干/选项
            if (trimmed.startsWith("```")) {
                inCodeFence = !inCodeFence
                current?.let { d ->
                    if (phase == ParsePhase.ANALYSIS) d.analysisLines.add(rawLine)
                    else d.stemLines.add(rawLine)
                }
                continue
            }
            if (inCodeFence) {
                current?.let { d ->
                    if (phase == ParsePhase.ANALYSIS) d.analysisLines.add(rawLine)
                    else d.stemLines.add(rawLine)
                }
                continue
            }

            // 空行处理：在解析块中遇到空行，标志后续新编号更有可能是下一道新题
            if (trimmed.isEmpty()) {
                if (phase == ParsePhase.ANALYSIS) {
                    sawBlankLineInAnalysis = true
                } else if (current != null && (phase == ParsePhase.ANSWER || (phase == ParsePhase.OPTIONS && current!!.answer.isNotBlank()))) {
                    // 无编号题块以空行分界（仅当当前题已完整收集答案时）
                    if (current!!.number == null) {
                        flushCurrent()
                    }
                }
                continue
            }

            // 代码特征行守卫：在题目内部直接并入当前题干或解析
            if (current != null && isCodeLikeLine(rawLine)) {
                if (phase == ParsePhase.ANALYSIS) {
                    current!!.analysisLines.add(rawLine)
                } else {
                    current!!.stemLines.add(rawLine)
                }
                continue
            }

            // 章节/题型大标题行（如 "一、单选题"）
            if (isSectionHeader(trimmed)) {
                flushCurrent()
                if (hasDraftInSection) {
                    sectionIndex++
                    hasDraftInSection = false
                }
                sectionTypeHint = extractTypeHintFromText(trimmed)
                lastQuestionNumber = 0
                continue
            }

            // 解析行优先于答案行匹配（防止“答案解析”/“答案详解”被无冒号 ANSWER_LINE_REGEX 误吃为“答案”+“解析”）
            val anaMatch = ANALYSIS_LINE_REGEX.matchEntire(trimmed)
            if (anaMatch != null && current != null) {
                val body = anaMatch.groupValues[1].trim()
                if (body.isNotEmpty()) current!!.analysisLines.add(body)
                current!!.inAnalysis = true
                phase = ParsePhase.ANALYSIS
                sawBlankLineInAnalysis = false
                continue
            }

            // 答案行
            val ansMatch = ANSWER_LINE_REGEX.matchEntire(trimmed)
            if (ansMatch != null && current != null) {
                val (ansPart, inlineAnalysis) = splitInlineAnalysis(ansMatch.groupValues[1].trim())
                if (ansPart.isNotEmpty()) {
                    current!!.answer = ansPart
                }
                if (inlineAnalysis.isNotEmpty()) {
                    current!!.analysisLines.add(inlineAnalysis)
                    current!!.inAnalysis = true
                    phase = ParsePhase.ANALYSIS
                    sawBlankLineInAnalysis = false
                } else {
                    phase = ParsePhase.ANSWER
                }
                continue
            }

            // 编号题干起始行（带“编号解析守卫”！）
            val qMatch = QUESTION_START_REGEX.matchEntire(trimmed)
            if (qMatch != null) {
                val num = qMatch.groupValues.drop(1).take(5).firstOrNull { it.isNotEmpty() }?.toIntOrNull()
                val rest = qMatch.groupValues[6].trim()
                val shouldTreatAsAnalysisStep = current != null &&
                    phase == ParsePhase.ANALYSIS &&
                    num != null &&
                    isLikelyNumberedAnalysisStep(
                        candidateNum = num,
                        currentQuestionNumber = current!!.number ?: lastQuestionNumber,
                        sawBlankLine = sawBlankLineInAnalysis,
                        restText = rest,
                        existingAnalysisLines = current!!.analysisLines
                    )

                if (shouldTreatAsAnalysisStep) {
                    current!!.analysisLines.add(trimmed)
                    continue
                }

                flushCurrent()
                if (num != null) {
                    if (hasDraftInSection && lastQuestionNumber > 0 && num == 1 && lastQuestionNumber >= 1) {
                        sectionIndex++
                        hasDraftInSection = false
                    }
                    lastQuestionNumber = num
                }
                val draft = QuestionDraft(
                    number = num,
                    sectionIndex = sectionIndex,
                    sectionTypeHint = sectionTypeHint
                )
                appendStemOrInlineOptions(draft, rest)
                current = draft
                phase = if (draft.options.isNotEmpty()) ParsePhase.OPTIONS else ParsePhase.STEM
                continue
            }

            // 选项行（仅在非解析阶段，且排除代码行后）
            if (current != null && phase != ParsePhase.ANALYSIS) {
                val inlineOpts = extractInlineOptionsFromLine(trimmed)
                if (inlineOpts.size >= 2) {
                    current!!.options.addAll(inlineOpts)
                    phase = ParsePhase.OPTIONS
                    continue
                }
                val optMatch = OPTION_LINE_REGEX.matchEntire(trimmed)
                if (optMatch != null && !isCodeMemberAccess(trimmed)) {
                    val letter = (optMatch.groupValues[1].ifEmpty { optMatch.groupValues[2] }).uppercase()
                    val body = optMatch.groupValues[3].trim()
                    // 校验选项字母顺序合理性（首选项一般为 A，或顺延已有选项）
                    val expectedNext = if (current!!.options.isEmpty()) 'A' else {
                        (current!!.options.last().key.firstOrNull()?.code?.plus(1)?.toChar() ?: 'A')
                    }
                    if (letter[0] == 'A' || letter[0] >= expectedNext) {
                        current!!.options.add(BankOption(letter, body))
                        phase = ParsePhase.OPTIONS
                        continue
                    }
                }
            }

            // 普通正文行：如果尚无当前题，且不像代码行，则开启无编号新题
            if (current == null) {
                if (isCodeLikeLine(rawLine)) continue
                val draft = QuestionDraft(number = null, sectionIndex = sectionIndex, sectionTypeHint = sectionTypeHint)
                appendStemOrInlineOptions(draft, trimmed)
                current = draft
                phase = if (draft.options.isNotEmpty()) ParsePhase.OPTIONS else ParsePhase.STEM
            } else {
                when (phase) {
                    ParsePhase.ANALYSIS -> {
                        // 若解析后空行且出现明显的新题干（含问号或内嵌括号答案），切新题
                        if (sawBlankLineInAnalysis && looksLikeStandaloneNewQuestion(trimmed)) {
                            flushCurrent()
                            val draft = QuestionDraft(number = null, sectionIndex = sectionIndex, sectionTypeHint = sectionTypeHint)
                            appendStemOrInlineOptions(draft, trimmed)
                            current = draft
                            phase = if (draft.options.isNotEmpty()) ParsePhase.OPTIONS else ParsePhase.STEM
                        } else {
                            current!!.analysisLines.add(trimmed)
                        }
                    }
                    ParsePhase.ANSWER -> {
                        // 答案行之后的续行：若是新题则切题，否则可能是紧跟的多行简答答案
                        if (looksLikeStandaloneNewQuestion(trimmed)) {
                            flushCurrent()
                            val draft = QuestionDraft(number = null, sectionIndex = sectionIndex, sectionTypeHint = sectionTypeHint)
                            appendStemOrInlineOptions(draft, trimmed)
                            current = draft
                            phase = if (draft.options.isNotEmpty()) ParsePhase.OPTIONS else ParsePhase.STEM
                        } else {
                            current!!.answer = if (current!!.answer.isBlank()) trimmed else "${current!!.answer}\n$trimmed"
                        }
                    }
                    ParsePhase.OPTIONS -> {
                        // 多行选项续行，拼接到最后一个选项
                        val lastIdx = current!!.options.lastIndex
                        if (lastIdx >= 0) {
                            val prev = current!!.options[lastIdx]
                            current!!.options[lastIdx] = prev.copy(text = "${prev.text} $trimmed")
                        }
                    }
                    ParsePhase.STEM -> {
                        appendStemOrInlineOptions(current!!, trimmed)
                        if (current!!.options.isNotEmpty()) phase = ParsePhase.OPTIONS
                    }
                }
            }
        }

        flushCurrent()
        return drafts
    }

    /**
     * 编号解析守卫：判断 `解析：` 块内出现的 `1. xxx` / `2. xxx` 是解析子要点，还是下一道真正的新题目。
     * 仅在未空行且解析段内确实已经开始 `1.` 编号序列（按顺序递增 `lastStep + 1`）时，才把 `2.`/`3.` 留在解析内，
     * 避免无空行紧排题库中第 2 题陈述句/判断题被误吞入第 1 题解析。
     */
    private fun isLikelyNumberedAnalysisStep(
        candidateNum: Int,
        currentQuestionNumber: Int,
        sawBlankLine: Boolean,
        restText: String,
        existingAnalysisLines: List<String>
    ): Boolean {
        if (sawBlankLine) return false
        if (TYPE_TAG_IN_STEM_REGEX.containsMatchIn(restText)) return false
        if (INLINE_PAREN_ANSWER_REGEX.containsMatchIn(restText)) return false

        val lastAnalysisStepNum = existingAnalysisLines.asReversed().firstNotNullOfOrNull { line ->
            val m = QUESTION_START_REGEX.matchEntire(line.trim()) ?: return@firstNotNullOfOrNull null
            m.groupValues.drop(1).take(5).firstOrNull { it.isNotEmpty() }?.toIntOrNull()
        }

        // 解析段内首个编号点 `1.`（当前题号 >= 1）：属于解析子要点
        if (candidateNum == 1 && currentQuestionNumber >= 1 && lastAnalysisStepNum == null) {
            return true
        }

        // 已有解析子编号序列且连续递增（如 1. -> 2. -> 3.）
        if (lastAnalysisStepNum != null && candidateNum == lastAnalysisStepNum + 1) {
            // 若碰巧与下一题号相等（例如第 1 题解析里的 1. -> 2.），仅当文本不像新题干时保留在解析内
            if (currentQuestionNumber > 0 && candidateNum == currentQuestionNumber + 1) {
                val looksQuestionLike = restText.contains('？') || restText.contains('?') ||
                    restText.contains("（）") || restText.contains("()") || restText.contains("____")
                return !looksQuestionLike
            }
            return true
        }

        return false
    }

    private fun parseAnswerSection(text: String): ParsedAnswerSection {
        val bySection = linkedMapOf<Pair<Int, Int>, ExternalAnswerEntry>()
        val byNumber = linkedMapOf<Int, ExternalAnswerEntry>()
        val lines = text.replace("\r\n", "\n").replace('\r', '\n').split('\n')
        var sectionIndex = 0
        var hasEntryInSection = false
        var lastNumber: Int? = null

        fun recordEntry(num: Int, entry: ExternalAnswerEntry) {
            if (hasEntryInSection && lastNumber != null && num == 1 && lastNumber!! >= 1) {
                sectionIndex++
                hasEntryInSection = false
            }
            bySection[sectionIndex to num] = entry
            byNumber.putIfAbsent(num, entry)
            hasEntryInSection = true
            lastNumber = num
        }

        for (rawLine in lines) {
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty()) continue
            if (TRAILING_ANSWER_SECTION_REGEX.matches(trimmed)) continue
            if (isSectionHeader(trimmed)) {
                if (hasEntryInSection) {
                    sectionIndex++
                    hasEntryInSection = false
                    lastNumber = null
                }
                continue
            }

            // 1. 紧凑区间格式：1-5: ABCDA
            val rangeMatch = TRAILING_RANGE_ANSWER_REGEX.matchEntire(trimmed)
            if (rangeMatch != null) {
                val start = rangeMatch.groupValues[1].toIntOrNull()
                val end = rangeMatch.groupValues[2].toIntOrNull()
                val payload = rangeMatch.groupValues[3]
                if (start != null && end != null && end >= start) {
                    val tokens = expandRangeAnswers(payload, expectedCount = end - start + 1)
                    tokens.forEachIndexed { idx, ans ->
                        recordEntry(start + idx, ExternalAnswerEntry(answer = ans))
                    }
                    continue
                }
            }

            // 2. 同行多题答案：1.A 2.B 3.CD 4.对
            val inlinePairs = TRAILING_INLINE_PAIRS_REGEX.findAll(trimmed).toList()
            if (inlinePairs.size >= 2) {
                for (m in inlinePairs) {
                    val num = m.groupValues[1].toIntOrNull() ?: continue
                    val ans = m.groupValues[2].trim()
                    if (ans.isNotEmpty()) {
                        recordEntry(num, ExternalAnswerEntry(answer = ans))
                    }
                }
                continue
            }

            // 3. 单行编号答案：1. B  解析：...
            val singleMatch = TRAILING_SINGLE_ANSWER_REGEX.matchEntire(trimmed)
            if (singleMatch != null) {
                val num = singleMatch.groupValues.drop(1).take(4).firstOrNull { it.isNotEmpty() }?.toIntOrNull()
                val rest = singleMatch.groupValues[5].trim()
                if (num != null && rest.isNotEmpty()) {
                    val (ansPart, anaPart) = splitInlineAnalysis(rest)
                    val cleanAns = ANSWER_LINE_REGEX.matchEntire(ansPart)?.groupValues?.get(1)?.trim() ?: ansPart
                    recordEntry(num, ExternalAnswerEntry(answer = cleanAns, analysis = anaPart))
                    continue
                }
            }

            // 4. 紧跟上一条答案的独立解析行
            val prevNum = lastNumber
            if (prevNum != null) {
                val anaMatch = ANALYSIS_LINE_REGEX.matchEntire(trimmed)
                val existing = bySection[sectionIndex to prevNum]
                if (anaMatch != null && existing != null) {
                    val body = anaMatch.groupValues[1].trim()
                    val mergedAna = if (existing.analysis.isBlank()) body else "${existing.analysis}\n$body"
                    val updated = existing.copy(analysis = mergedAna)
                    bySection[sectionIndex to prevNum] = updated
                    if (byNumber[prevNum] === existing) byNumber[prevNum] = updated
                }
            }
        }
        return ParsedAnswerSection(bySection, byNumber)
    }

    private fun expandRangeAnswers(payload: String, expectedCount: Int): List<String> {
        val separated = payload.trim().split(Regex("""[\s,，、]+""")).filter { it.isNotEmpty() }
        if (separated.size == expectedCount) return separated
        val compact = payload.replace(Regex("""[\s,，、]+"""), "")
        if (compact.length == expectedCount) return compact.map { it.toString() }
        return separated
    }

    private fun finalizeDrafts(
        bankId: String,
        bankName: String,
        drafts: List<QuestionDraft>,
        externalAnswers: ParsedAnswerSection
    ): ImportParseResult {
        val questions = mutableListOf<BankQuestion>()
        var failedRows = 0
        val numberReusedAcrossSections = drafts
            .mapNotNull { d -> d.number?.let { n -> n to d.sectionIndex } }
            .groupBy { it.first }
            .any { (_, pairs) -> pairs.map { it.second }.distinct().size > 1 }
        val allowCrossSectionFallback = !numberReusedAcrossSections

        drafts.forEachIndexed { idx, draft ->
            var stem = draft.stemLines.joinToString("\n").trim()
            var answer = draft.answer.trim()
            var analysis = draft.analysisLines.joinToString("\n").trim()

            // 若题内无独立答案行，尝试从尾部/独立答案文件按（章节，题号）合并（题号重置时不跨章串答）
            val lookupKey = draft.number ?: (idx + 1)
            val external = externalAnswers.lookup(draft.sectionIndex, lookupKey, allowCrossSectionFallback)
            if (answer.isEmpty() && external != null) {
                answer = external.answer.trim()
            }
            if (external != null && external.analysis.isNotBlank()) {
                analysis = if (analysis.isBlank()) external.analysis else "$analysis\n${external.analysis}"
            }

            // 若仍无答案，尝试提取题干括号内嵌答案：如 "1. OSI 传输层负责可靠传输（√）" 或 "负责可靠传输的是（B）"
            if (answer.isEmpty()) {
                val inlineExtract = extractAndBlankInlineParenAnswer(stem, draft.options.isNotEmpty())
                if (inlineExtract != null) {
                    stem = inlineExtract.first
                    answer = inlineExtract.second
                }
            }

            val rawType = extractTypeHintFromText(stem) ?: draft.sectionTypeHint
            val built = ImportFieldHeuristics.buildBankQuestion(
                bankId = bankId,
                rawStem = stem,
                rawType = rawType,
                options = draft.options,
                rawAnswers = if (answer.isNotEmpty()) listOf(answer) else emptyList(),
                analysis = analysis
            )
            if (built != null) {
                questions.add(built)
            } else {
                failedRows++
            }
        }

        return ImportParseResult(
            bankName = bankName,
            questions = questions,
            failedRows = failedRows
        )
    }

    private fun extractAndBlankInlineParenAnswer(stem: String, hasOptions: Boolean): Pair<String, String>? {
        val matches = INLINE_PAREN_ANSWER_REGEX.findAll(stem).toList()
        if (matches.isEmpty()) return null
        // 优先取最后一个括号中的答案（最常见的末尾括注格式）
        val target = matches.last()
        val token = target.groupValues[1].trim()
        val upper = token.uppercase()
        val isChoiceLetters = upper.matches(Regex("""^[A-H]{1,6}$""")) ||
            upper.matches(Regex("""^[A-H](?:[,，、\s]+[A-H]){1,5}$"""))
        // 若没有选项但括号里是单个字母（如 "(C)" 语言名），避免把英文单词/缩写当成答案
        if (isChoiceLetters && !hasOptions && upper !in setOf("T", "F")) {
            return null
        }
        val cleanedStem = stem.substring(0, target.range.first) + "（ ）" + stem.substring(target.range.last + 1)
        return cleanedStem.trim() to token
    }

    private fun appendStemOrInlineOptions(draft: QuestionDraft, text: String) {
        if (text.isBlank()) return
        val parsed = TextNormalizer.splitScreenInput(text)
        if (parsed.options.size >= 2) {
            if (parsed.stem.isNotBlank()) draft.stemLines.add(parsed.stem)
            draft.options.addAll(parsed.options)
        } else {
            draft.stemLines.add(text)
        }
    }

    private fun extractInlineOptionsFromLine(line: String): List<BankOption> {
        val matches = INLINE_MULTI_OPTIONS_REGEX.findAll(line).toList()
        if (matches.size < 2) return emptyList()
        // 必须从行首第一个选项字母开始，且字母严格递增
        if (matches.first().range.first > 1) return emptyList()
        val options = mutableListOf<BankOption>()
        var lastLetter = '@'
        for (i in matches.indices) {
            val m = matches[i]
            val letter = (m.groupValues[1].ifEmpty { m.groupValues[2] }).uppercase()[0]
            if (letter <= lastLetter) return emptyList()
            lastLetter = letter
            val start = m.range.last + 1
            val end = if (i + 1 < matches.size) matches[i + 1].range.first else line.length
            val body = line.substring(start, end).trim()
            if (body.isEmpty()) return emptyList()
            options.add(BankOption(letter.toString(), body))
        }
        return options
    }

    private fun splitInlineAnalysis(raw: String): Pair<String, String> {
        val idx = Regex("""(?:^|\s)(?:【\s*(?:答案)?(?:解析|详解)\s*】|(?:答案)?(?:解析|详解)\s*[:：])""").find(raw)
        if (idx == null) return raw.trim() to ""
        val ansPart = raw.substring(0, idx.range.first).trim()
        val anaPart = raw.substring(idx.range.last + 1).trim()
        return ansPart to anaPart
    }

    private fun isSectionHeader(line: String): Boolean {
        if (line.length > 36) return false
        if (line.contains('？') || line.contains('?')) return false
        return SECTION_HEADER_REGEX.matches(line)
    }

    private fun extractTypeHintFromText(text: String): String? {
        return when {
            text.contains("多选") || text.contains("多项选择") || text.contains("不定项") -> "multiple"
            text.contains("单选") || text.contains("单项选择") -> "single"
            text.contains("判断") || text.contains("是非") -> "judge"
            text.contains("填空") -> "blank"
            text.contains("简答") || text.contains("问答") || text.contains("论述") || text.contains("名词解释") -> "short"
            else -> null
        }
    }

    private fun isCodeLikeLine(rawLine: String): Boolean {
        if (rawLine.startsWith("    ") || rawLine.startsWith("\t")) {
            // 强缩进且包含典型代码符号
            if (rawLine.any { it in "{};=<>()" }) return true
        }
        return CODE_LINE_PATTERNS.any { it.containsMatchIn(rawLine) }
    }

    private fun isCodeMemberAccess(trimmed: String): Boolean =
        Regex("""^[a-h]\.[a-z_]\w*""").containsMatchIn(trimmed)

    private fun looksLikeStandaloneNewQuestion(line: String): Boolean =
        line.contains('？') || line.contains('?') || INLINE_PAREN_ANSWER_REGEX.containsMatchIn(line)
}
