package com.hwb.aianswerer.bank.importer

import com.hwb.aianswerer.bank.BankMeta
import com.hwb.aianswerer.bank.BankOption
import com.hwb.aianswerer.bank.BankQuestion
import com.hwb.aianswerer.bank.BankRepository
import com.hwb.aianswerer.bank.QuestionType
import com.hwb.aianswerer.bank.TextNormalizer
import java.io.BufferedInputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

internal class ImportFileTooLargeException : IOException("导入文件超过 20 MiB 上限，请拆分文件后重试")
internal class UnsupportedImportFormatException : IllegalArgumentException("暂不支持该文件格式")
internal class NoValidQuestionsException(val failedRows: Int) : IllegalStateException("未解析到有效题目")

/**
 * 题库导入字段映射配置（支持自动别名推断与导入页手工调整）。
 */
data class FieldMapping(
    val stemField: String? = null,
    val answerField: String? = null,
    val typeField: String? = null,
    val optionsField: String? = null,
    val optionColumnMap: Map<String, String> = emptyMap(), // optionKey("A".."H") -> source column/key name
    val analysisField: String? = null,
    val categoryField: String? = null,
    val blankAnswersField: String? = null,
    val explicitOptionalFields: Boolean = false
) {
    val isComplete: Boolean
        get() = !stemField.isNullOrBlank() && (!answerField.isNullOrBlank() || !blankAnswersField.isNullOrBlank())
}

/**
 * 导入前预检结果（用于导入页展示格式识别、字段映射、样例预览与告警）。
 */
data class ImportPreview(
    val strategyId: String,
    val strategyName: String,
    val suggestedBankName: String,
    val detectedFields: List<String>,
    val autoMapping: FieldMapping,
    val needsManualMapping: Boolean,
    val sampleQuestions: List<BankQuestion>,
    val totalEstimatedRows: Int,
    val warnings: List<String> = emptyList()
)

/**
 * 全量解析结果。
 */
data class ImportParseResult(
    val bankName: String,
    val questions: List<BankQuestion>,
    val failedRows: Int,
    val warnings: List<String> = emptyList()
)

/**
 * 事务落库后的导入结果统计。
 */
data class ImportCommitResult(
    val bank: BankMeta,
    val imported: Int,
    val skippedDuplicates: Int,
    val failedRows: Int,
    val warnings: List<String> = emptyList()
)

/**
 * 可扩展的多策略题库导入接口（M1：Shiroha/扁平 JSON + 流式 CSV/TSV；M3：纯文本 + AI 清洗）。
 */
interface BankImportStrategy {
    val id: String
    val name: String

    /** 根据文件名与头部样例评估匹配度（0..100），0 表示不支持。 */
    fun score(fileName: String, sampleText: String): Int

    /** 预检文件结构、自动推断字段映射并返回前若干条样例题目。 */
    fun preview(
        fileName: String,
        openStream: () -> InputStream,
        mappingOverride: FieldMapping? = null
    ): ImportPreview

    /** 解析全部题目，单行损坏跳过并计入 failedRows，不因脏行中断整批导入。 */
    fun parseAll(
        bankId: String,
        fileName: String,
        openStream: () -> InputStream,
        mappingOverride: FieldMapping? = null
    ): ImportParseResult
}

/**
 * 导入策略路由器与落库编排服务。
 */
object BankImportRouter {

    /** Full-file import parsing is intentionally bounded to avoid loading untrusted files without limit. */
    internal const val MAX_IMPORT_FILE_BYTES: Int = 20 * 1024 * 1024

    private val strategies: List<BankImportStrategy> = listOf(
        ShirohaJsonImporter,
        DelimitedTableImporter,
        PlainTextQuizImporter
    )

    fun detectStrategy(fileName: String, openStream: () -> InputStream): BankImportStrategy? {
        val sampleText = openStream().use { readSampleText(it, maxBytes = 8192) }
        return strategies
            .map { it to it.score(fileName, sampleText) }
            .filter { it.second > 0 }
            .maxByOrNull { it.second }
            ?.first
    }

    fun preview(
        fileName: String,
        openStream: () -> InputStream,
        mappingOverride: FieldMapping? = null
    ): ImportPreview {
        val strategy = detectStrategy(fileName, openStream)
            ?: throw UnsupportedImportFormatException()
        return strategy.preview(fileName, openStream, mappingOverride)
    }

    /**
     * 将已解析/清洗完成并经用户预览确认的题目列表事务写入题库。
     */
    fun commitPreparedQuestions(
        repository: BankRepository,
        bankName: String,
        questions: List<BankQuestion>,
        failedRows: Int = 0,
        warnings: List<String> = emptyList(),
        targetBankId: String? = null,
        onProgress: ((processed: Int, total: Int) -> Unit)? = null
    ): ImportCommitResult {
        val existingBank = targetBankId?.let { repository.getBank(it) }
        if (existingBank == null && questions.isEmpty()) {
            throw NoValidQuestionsException(failedRows)
        }
        val bank = existingBank ?: repository.createBank(
            name = bankName.trim().ifBlank { "导入题库" }
        )
        val rebound = questions.map { q -> if (q.bankId == bank.id) q else q.copy(bankId = bank.id) }
        val total = rebound.size
        val stats = repository.insertQuestionsBatch(
            bankId = bank.id,
            questions = rebound,
            onProgress = { done -> onProgress?.invoke(done, total) }
        )
        val latestBank = repository.getBank(bank.id) ?: bank.copy(questionCount = stats.inserted)
        return ImportCommitResult(
            bank = latestBank,
            imported = stats.inserted,
            skippedDuplicates = stats.skippedDuplicates,
            failedRows = failedRows,
            warnings = warnings
        )
    }

    /**
     * 双文件合并导入（题目文本文件 + 独立答案文本文件）。
     */
    fun importDualTextFiles(
        repository: BankRepository,
        bankName: String,
        questionsStream: () -> InputStream,
        answersStream: () -> InputStream,
        targetBankId: String? = null,
        onProgress: ((processed: Int, total: Int) -> Unit)? = null
    ): ImportCommitResult {
        val parsed = PlainTextQuizImporter.parseDualFiles(
            bankId = targetBankId ?: "pending",
            bankName = bankName,
            questionsStream = questionsStream,
            answersStream = answersStream
        )
        return commitPreparedQuestions(
            repository = repository,
            bankName = bankName.ifBlank { parsed.bankName },
            questions = parsed.questions,
            failedRows = parsed.failedRows,
            warnings = parsed.warnings,
            targetBankId = targetBankId,
            onProgress = onProgress
        )
    }

    fun importIntoRepository(
        repository: BankRepository,
        fileName: String,
        openStream: () -> InputStream,
        targetBankId: String? = null,
        bankNameOverride: String? = null,
        mappingOverride: FieldMapping? = null,
        onProgress: ((processed: Int, total: Int) -> Unit)? = null
    ): ImportCommitResult {
        val strategy = detectStrategy(fileName, openStream)
            ?: throw UnsupportedImportFormatException()

        val existingBank = targetBankId?.let { repository.getBank(it) }
        val parsed = strategy.parseAll(
            bankId = existingBank?.id ?: "pending",
            fileName = fileName,
            openStream = openStream,
            mappingOverride = mappingOverride
        )

        if (existingBank == null && parsed.questions.isEmpty()) {
            throw NoValidQuestionsException(parsed.failedRows)
        }

        val resolvedName = bankNameOverride?.trim()?.takeIf { it.isNotEmpty() }
            ?: parsed.bankName.trim().takeIf { it.isNotEmpty() }
            ?: stripExtension(fileName).ifBlank { "导入题库" }

        val bank = existingBank ?: repository.createBank(name = resolvedName)
        val rebound = parsed.questions.map { q -> if (q.bankId == bank.id) q else q.copy(bankId = bank.id) }
        val total = rebound.size
        val stats = repository.insertQuestionsBatch(
            bankId = bank.id,
            questions = rebound,
            onProgress = { done -> onProgress?.invoke(done, total) }
        )

        val latestBank = repository.getBank(bank.id) ?: bank.copy(questionCount = stats.inserted)
        return ImportCommitResult(
            bank = latestBank,
            imported = stats.inserted,
            skippedDuplicates = stats.skippedDuplicates,
            failedRows = parsed.failedRows,
            warnings = parsed.warnings
        )
    }

    internal fun readSampleText(input: InputStream, maxBytes: Int = 8192): String {
        val buf = ByteArray(maxBytes)
        var total = 0
        var hitEof = false
        while (total < maxBytes) {
            val read = input.read(buf, total, maxBytes - total)
            if (read <= 0) {
                hitEof = true
                break
            }
            total += read
        }
        val slice = buf.copyOf(total)
        val charset = detectCharset(slice, isTruncatedSample = !hitEof)
        val safeBytes = if (charset == Charsets.UTF_8 && !hitEof) trimIncompleteTrailingUtf8(slice) else slice
        return String(safeBytes, charset).removePrefix("\uFEFF")
    }

    internal fun decodeStreamWithCharset(input: InputStream): Pair<String, Charset> {
        val bytes = BufferedInputStream(input).use { readImportBytes(it) }
        val charset = detectCharset(bytes, isTruncatedSample = false)
        val text = String(bytes, charset).removePrefix("\uFEFF")
        return text to charset
    }

    private fun readImportBytes(input: InputStream): ByteArray {
        val output = ByteArrayOutputStream(minOf(MAX_IMPORT_FILE_BYTES, 32 * 1024))
        val buffer = ByteArray(8 * 1024)
        while (true) {
            val remainingIncludingOverflowCheck = MAX_IMPORT_FILE_BYTES - output.size() + 1
            val read = input.read(buffer, 0, minOf(buffer.size, remainingIncludingOverflowCheck))
            if (read < 0) break
            if (read == 0) continue
            if (read > MAX_IMPORT_FILE_BYTES - output.size()) {
                throw ImportFileTooLargeException()
            }
            output.write(buffer, 0, read)
        }
        return output.toByteArray()
    }

    internal fun decodeTextBytes(bytes: ByteArray, isTruncatedSample: Boolean = false): String {
        val charset = detectCharset(bytes, isTruncatedSample = isTruncatedSample)
        val safeBytes = if (charset == Charsets.UTF_8 && isTruncatedSample) trimIncompleteTrailingUtf8(bytes) else bytes
        return String(safeBytes, charset).removePrefix("\uFEFF")
    }

    /**
     * 优先严格 UTF-8 解码；遇到非法 UTF-8 字节序列时自动回退 GB18030/GBK（兼容中文 Excel 导出 CSV）。
     * 当 [isTruncatedSample] 为 true（固定字节采样未读到 EOF）时，先剥离末尾可能被截断的 1–3 字节 UTF-8 尾序列，
     * 避免大体积 UTF-8 中文文件在第 16KB 处截断汉字而被误判为 GB18030 乱码。
     */
    internal fun detectCharset(bytes: ByteArray, isTruncatedSample: Boolean = false): Charset {
        if (bytes.size >= 3 &&
            bytes[0] == 0xEF.toByte() &&
            bytes[1] == 0xBB.toByte() &&
            bytes[2] == 0xBF.toByte()
        ) {
            return Charsets.UTF_8
        }
        if (bytes.size >= 2) {
            if (bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) return Charsets.UTF_16LE
            if (bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) return Charsets.UTF_16BE
        }
        val toInspect = if (isTruncatedSample) trimIncompleteTrailingUtf8(bytes) else bytes
        val decoder = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        return try {
            decoder.decode(ByteBuffer.wrap(toInspect))
            Charsets.UTF_8
        } catch (_: CharacterCodingException) {
            runCatching { Charset.forName("GB18030") }
                .recoverCatching { Charset.forName("GBK") }
                .getOrDefault(Charsets.UTF_8)
        }
    }

    /**
     * 若采样缓冲区末尾恰好截断了多字节 UTF-8 字符（如 3 字节中文只读入 1–2 字节），剥离该不完整尾序列。
     */
    internal fun trimIncompleteTrailingUtf8(bytes: ByteArray): ByteArray {
        if (bytes.isEmpty()) return bytes
        var idx = bytes.lastIndex
        var continuationCount = 0
        while (idx >= 0 && continuationCount < 3 && (bytes[idx].toInt() and 0xC0) == 0x80) {
            idx--
            continuationCount++
        }
        if (idx < 0) return bytes
        val lead = bytes[idx].toInt() and 0xFF
        val expectedLen = when {
            (lead and 0x80) == 0 -> 1
            (lead and 0xE0) == 0xC0 -> 2
            (lead and 0xF0) == 0xE0 -> 3
            (lead and 0xF8) == 0xF0 -> 4
            else -> return bytes
        }
        val actualLen = bytes.size - idx
        return if (actualLen < expectedLen) bytes.copyOf(idx) else bytes
    }

    internal fun stripExtension(fileName: String): String {
        val base = fileName.substringAfterLast('/').substringAfterLast('\\')
        val dot = base.lastIndexOf('.')
        return if (dot > 0) base.substring(0, dot).trim() else base.trim()
    }
}

/**
 * 题库字段别名自动匹配与规范化构造工具（供 JSON / CSV 导入策略共享）。
 */
internal object ImportFieldHeuristics {

    private val STEM_ALIASES = listOf(
        "question", "stem", "title", "q", "content", "subject", "problem",
        "题目", "题干", "题目内容", "问题", "试题", "试题内容"
    )
    private val ANSWER_ALIASES = listOf(
        "answer", "answers", "rightanswer", "correctanswer", "correct", "ans", "key",
        "答案", "正确答案", "参考答案", "标准答案", "a"
    )
    private val TYPE_ALIASES = listOf(
        "type", "questiontype", "qtype", "kind", "format",
        "题型", "类型", "题目类型"
    )
    private val OPTIONS_ALIASES = listOf(
        "options", "choices", "option", "choice", "items",
        "选项", "备选项", "候选答案"
    )
    private val ANALYSIS_ALIASES = listOf(
        "analysis", "explain", "explanation", "note", "comment", "solution", "rationale",
        "解析", "答案解析", "详解", "解释", "备注"
    )
    private val CATEGORY_ALIASES = listOf(
        "category", "chapter", "tag", "tags", "section", "module", "course",
        "分类", "章节", "标签", "科目", "知识点"
    )
    private val BLANK_ANSWERS_ALIASES = listOf(
        "blankanswers", "blank_answers", "blanks", "填空答案"
    )

    private val OPTION_COL_PATTERNS = listOf(
        Regex("""^([A-Ha-h])$"""),
        Regex("""^(?:option|opt|choice|item|选项)[_\-\s]*([A-Ha-h])$""", RegexOption.IGNORE_CASE),
        Regex("""^([A-Ha-h])[_\-\s]*(?:选项|option|text)$""", RegexOption.IGNORE_CASE)
    )

    fun autoDetectMapping(fields: List<String>): FieldMapping {
        val normalizedLookup = fields.associateBy { normalizeKey(it) }

        fun findByAliases(aliases: List<String>, excluded: Set<String> = emptySet()): String? {
            for (alias in aliases) {
                val matched = normalizedLookup[normalizeKey(alias)]
                if (matched != null && matched !in excluded) return matched
            }
            return null
        }

        val optionColumnMap = linkedMapOf<String, String>()
        for (field in fields) {
            val trimmed = field.trim()
            for (pat in OPTION_COL_PATTERNS) {
                val m = pat.matchEntire(trimmed)
                if (m != null) {
                    val letter = m.groupValues[1].uppercase()
                    // 避免单字母 "a" 列被误判成答案（仅当存在 B 列时把 A..H 作为选项列）
                    optionColumnMap.putIfAbsent(letter, field)
                    break
                }
            }
        }
        val validOptionColumns = if (optionColumnMap.size >= 2 && "A" in optionColumnMap && "B" in optionColumnMap) {
            optionColumnMap
        } else {
            emptyMap()
        }

        val answerField = findByAliases(ANSWER_ALIASES, excluded = validOptionColumns.values.toSet())

        return FieldMapping(
            stemField = findByAliases(STEM_ALIASES),
            answerField = answerField,
            typeField = findByAliases(TYPE_ALIASES),
            optionsField = findByAliases(OPTIONS_ALIASES),
            optionColumnMap = validOptionColumns,
            analysisField = findByAliases(ANALYSIS_ALIASES),
            categoryField = findByAliases(CATEGORY_ALIASES),
            blankAnswersField = findByAliases(BLANK_ANSWERS_ALIASES)
        )
    }

    fun mergeMapping(auto: FieldMapping, override: FieldMapping?): FieldMapping {
        if (override == null) return auto
        return FieldMapping(
            stemField = override.stemField ?: auto.stemField,
            answerField = if (override.explicitOptionalFields) override.answerField else (override.answerField ?: auto.answerField),
            typeField = override.typeField ?: auto.typeField,
            optionsField = if (override.explicitOptionalFields) override.optionsField else (override.optionsField ?: auto.optionsField),
            optionColumnMap = override.optionColumnMap.ifEmpty { auto.optionColumnMap },
            analysisField = if (override.explicitOptionalFields) override.analysisField else (override.analysisField ?: auto.analysisField),
            categoryField = override.categoryField ?: auto.categoryField,
            blankAnswersField = if (override.explicitOptionalFields) {
                override.blankAnswersField
            } else {
                override.blankAnswersField ?: auto.blankAnswersField
            },
            explicitOptionalFields = override.explicitOptionalFields
        )
    }

    fun buildBankQuestion(
        bankId: String,
        rawStem: String,
        rawType: String?,
        options: List<BankOption>,
        rawAnswers: List<String>,
        blankAnswers: List<List<String>> = emptyList(),
        analysis: String = "",
        category: String = ""
    ): BankQuestion? {
        val stem = rawStem.trim()
        val normStem = TextNormalizer.normalizeStem(stem)
        if (stem.isEmpty() || TextNormalizer.normalizedTextLength(normStem) == 0) return null

        val cleanedOptions = options
            .mapIndexed { idx, opt ->
                val key = opt.key.trim().uppercase().ifEmpty { ('A' + idx).toString() }
                BankOption(key = key, text = opt.text.trim())
            }
            .filter { it.text.isNotEmpty() }

        val type = QuestionType.fromRaw(rawType, cleanedOptions, rawAnswers, blankAnswers)
        val normalizedAnswers = normalizeAnswers(type, rawAnswers, blankAnswers)
        if (normalizedAnswers.isEmpty() && blankAnswers.isEmpty()) return null

        val stemHash = TextNormalizer.computeStemHash(normStem)
        val contentHash = TextNormalizer.computeContentHash(
            normalizedStem = normStem,
            options = cleanedOptions,
            answer = normalizedAnswers,
            blankAnswers = blankAnswers
        )

        return BankQuestion(
            bankId = bankId,
            questionType = type,
            stem = stem,
            normalizedStem = normStem,
            stemHash = stemHash,
            contentHash = contentHash,
            options = cleanedOptions,
            answer = normalizedAnswers,
            blankAnswers = blankAnswers,
            analysis = analysis.trim(),
            category = category.trim()
        )
    }

    /**
     * 解析组合在一起的选项字符串（如 "A. 网络层 | B. 传输层"、换行分隔或分号分隔）。
     */
    fun parseCombinedOptionsString(raw: String): List<BankOption> {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return emptyList()

        // 1. 若显式包含 | / 换行 / 分号 分隔符，优先按分隔符拆分，避免把分隔符（如 " |"）残留在选项末尾
        val parts = when {
            trimmed.contains('\n') -> trimmed.lines()
            trimmed.contains('|') -> trimmed.split('|')
            trimmed.contains('；') -> trimmed.split('；')
            trimmed.contains(';') -> trimmed.split(';')
            else -> emptyList()
        }.map { it.trim() }.filter { it.isNotEmpty() }

        if (parts.size >= 2) {
            val labelPrefix = Regex("""^\s*[\(（]?\s*([A-Ha-h])\s*[\)）]?\s*[.、:：．)\s]\s*(.*)$""")
            val splitOpts = parts.take(8).mapIndexed { idx, part ->
                val m = labelPrefix.matchEntire(part)
                if (m != null) {
                    BankOption(m.groupValues[1].uppercase(), m.groupValues[2].trim())
                } else {
                    BankOption(('A' + idx).toString(), part)
                }
            }.filter { it.text.isNotEmpty() }
            if (splitOpts.size >= 2) return splitOpts
        }

        // 2. 回退用同行 A./B./C. 选项前缀拆分（如 "A. 网络层  B. 传输层"）
        val parsed = TextNormalizer.splitScreenInput("占位题干\n$trimmed")
        if (parsed.options.size >= 2) return parsed.options
        return emptyList()
    }

    fun normalizeAnswerString(type: QuestionType, raw: String): List<String> {
        val trimmed = TextNormalizer.toHalfWidth(raw).trim()
        if (trimmed.isEmpty()) return emptyList()

        if (type.isChoice) {
            val upper = trimmed.uppercase()
            if (upper.matches(Regex("""^[A-H]{1,8}$"""))) {
                return upper.map { it.toString() }.distinct()
            }
            if (upper.matches(Regex("""^[A-H](?:[\s,，、;；/|&+]+[A-H])+$"""))) {
                return Regex("[A-H]").findAll(upper).map { it.value }.distinct().toList()
            }
            // 带正文如 "B. 传输层"
            Regex("""^([A-H])[.、:：)\s]""").find(upper)?.let {
                return listOf(it.groupValues[1])
            }
        }

        if (type == QuestionType.JUDGE) {
            return when (trimmed.lowercase()) {
                "true", "t", "1", "yes", "y", "对", "正确", "是", "√", "✓" -> listOf("正确")
                "false", "f", "0", "no", "n", "错", "错误", "否", "×", "✗" -> listOf("错误")
                else -> listOf(trimmed)
            }
        }

        if (type == QuestionType.BLANK && (trimmed.contains('；') || trimmed.contains(';'))) {
            return trimmed.split('；', ';').map { it.trim() }.filter { it.isNotEmpty() }
        }

        return listOf(trimmed)
    }

    private fun normalizeAnswers(
        type: QuestionType,
        rawAnswers: List<String>,
        blankAnswers: List<List<String>>
    ): List<String> {
        val expanded = rawAnswers.flatMap { normalizeAnswerString(type, it) }.filter { it.isNotBlank() }
        if (expanded.isNotEmpty()) {
            return if (type.isChoice) expanded.distinct() else expanded
        }
        if (blankAnswers.isNotEmpty()) {
            return blankAnswers.mapNotNull { group -> group.firstOrNull { it.isNotBlank() }?.trim() }
        }
        return emptyList()
    }

    private fun normalizeKey(key: String): String =
        key.trim().lowercase().replace(Regex("""[\s_\-]+"""), "")
}
