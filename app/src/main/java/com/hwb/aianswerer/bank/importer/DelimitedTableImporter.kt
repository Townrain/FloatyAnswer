package com.hwb.aianswerer.bank.importer

import com.hwb.aianswerer.bank.BankOption
import com.hwb.aianswerer.bank.BankQuestion
import java.io.BufferedInputStream
import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader
import java.nio.charset.Charset

/**
 * 流式 CSV / TSV 题库导入策略（RFC 4180 完整引号状态机，支持单元格内换行、双引号转义、UTF-8 BOM 与 GBK 自动回退）。
 */
object DelimitedTableImporter : BankImportStrategy {

    override val id: String = "delimited_table"
    override val name: String = "CSV / TSV 表格题库"

    override fun score(fileName: String, sampleText: String): Int {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        val firstLine = sampleText.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty()
        val hasDelim = firstLine.contains(',') || firstLine.contains('\t') || firstLine.contains(';')
        return when {
            ext in setOf("csv", "tsv") -> 95
            firstLine.trimStart().startsWith("{") || firstLine.trimStart().startsWith("[") -> 0
            hasDelim && sampleText.lineSequence().count { it.isNotBlank() } >= 2 -> 60
            else -> 0
        }
    }

    override fun preview(
        fileName: String,
        openStream: () -> InputStream,
        mappingOverride: FieldMapping?
    ): ImportPreview {
        val bankName = BankImportRouter.stripExtension(fileName).ifBlank { "表格题库" }
        val (charset, delimiter) = openStream().use { probeCharsetAndDelimiter(it, fileName) }

        var headers = emptyList<String>()
        val sampleRows = mutableListOf<List<String>>()
        var totalDataRows = 0

        openStream().use { raw ->
            streamCsvRecords(raw, charset, delimiter) { record ->
                if (record.all { it.isBlank() }) return@streamCsvRecords
                if (headers.isEmpty()) {
                    headers = record.mapIndexed { idx, col ->
                        col.removePrefix("\uFEFF").trim().ifEmpty { "列${idx + 1}" }
                    }
                } else {
                    totalDataRows++
                    if (sampleRows.size < 10) sampleRows.add(record)
                }
            }
        }

        val autoMapping = ImportFieldHeuristics.autoDetectMapping(headers)
        val effectiveMapping = ImportFieldHeuristics.mergeMapping(autoMapping, mappingOverride)
        val colIndex = headers.withIndex().associate { (idx, name) -> name to idx }

        val sampleQuestions = mutableListOf<BankQuestion>()
        if (effectiveMapping.isComplete) {
            for (row in sampleRows) {
                if (sampleQuestions.size >= 5) break
                parseRow("preview", row, colIndex, effectiveMapping)?.let { sampleQuestions.add(it) }
            }
        }

        val warnings = mutableListOf<String>()
        if (headers.isEmpty()) warnings.add("未检测到表头行")
        if (charset != Charsets.UTF_8) warnings.add("已自动按 ${charset.name()} 编码解析")

        return ImportPreview(
            strategyId = id,
            strategyName = name,
            suggestedBankName = bankName,
            detectedFields = headers,
            autoMapping = effectiveMapping,
            needsManualMapping = !effectiveMapping.isComplete,
            sampleQuestions = sampleQuestions,
            totalEstimatedRows = totalDataRows,
            warnings = warnings
        )
    }

    override fun parseAll(
        bankId: String,
        fileName: String,
        openStream: () -> InputStream,
        mappingOverride: FieldMapping?
    ): ImportParseResult {
        val bankName = BankImportRouter.stripExtension(fileName).ifBlank { "表格题库" }
        val (charset, delimiter) = openStream().use { probeCharsetAndDelimiter(it, fileName) }

        var headers = emptyList<String>()
        var colIndex = emptyMap<String, Int>()
        var mapping: FieldMapping? = null
        val questions = mutableListOf<BankQuestion>()
        var failedRows = 0

        openStream().use { raw ->
            streamCsvRecords(raw, charset, delimiter) { record ->
                if (record.all { it.isBlank() }) return@streamCsvRecords
                if (headers.isEmpty()) {
                    headers = record.mapIndexed { idx, col ->
                        col.removePrefix("\uFEFF").trim().ifEmpty { "列${idx + 1}" }
                    }
                    colIndex = headers.withIndex().associate { (idx, name) -> name to idx }
                    val auto = ImportFieldHeuristics.autoDetectMapping(headers)
                    mapping = ImportFieldHeuristics.mergeMapping(auto, mappingOverride)
                } else {
                    val activeMapping = mapping
                    val parsed = if (activeMapping != null) {
                        runCatching { parseRow(bankId, record, colIndex, activeMapping) }.getOrNull()
                    } else null
                    if (parsed != null) {
                        questions.add(parsed)
                    } else {
                        failedRows++
                    }
                }
            }
        }

        val warnings = if (charset != Charsets.UTF_8) {
            listOf("已自动按 ${charset.name()} 编码解析")
        } else {
            emptyList()
        }

        return ImportParseResult(
            bankName = bankName,
            questions = questions,
            failedRows = failedRows,
            warnings = warnings
        )
    }

    private fun parseRow(
        bankId: String,
        row: List<String>,
        colIndex: Map<String, Int>,
        mapping: FieldMapping
    ): BankQuestion? {
        fun cell(fieldName: String?): String {
            if (fieldName.isNullOrBlank()) return ""
            val idx = colIndex[fieldName] ?: return ""
            return row.getOrNull(idx)?.trim().orEmpty()
        }

        val stem = cell(mapping.stemField)
        if (stem.isEmpty()) return null

        val rawType = cell(mapping.typeField).ifEmpty { null }
        val answerRaw = cell(mapping.answerField)
        val analysis = cell(mapping.analysisField)
        val category = cell(mapping.categoryField)

        val options = mutableListOf<BankOption>()
        // 与 ShirohaJsonImporter 保持一致：优先采用显式映射的合并选项列，无内容时再回退 A..H 分列
        if (!mapping.optionsField.isNullOrBlank()) {
            val combined = cell(mapping.optionsField)
            if (combined.isNotEmpty()) {
                options.addAll(ImportFieldHeuristics.parseCombinedOptionsString(combined))
            }
        }
        if (options.isEmpty() && mapping.optionColumnMap.isNotEmpty()) {
            mapping.optionColumnMap.entries
                .sortedBy { it.key }
                .forEach { (letter, colName) ->
                    val text = cell(colName)
                    if (text.isNotEmpty()) options.add(BankOption(key = letter, text = text))
                }
        }

        val rawAnswers = if (answerRaw.isNotEmpty()) listOf(answerRaw) else emptyList()
        return ImportFieldHeuristics.buildBankQuestion(
            bankId = bankId,
            rawStem = stem,
            rawType = rawType,
            options = options,
            rawAnswers = rawAnswers,
            analysis = analysis,
            category = category
        )
    }

    private fun probeCharsetAndDelimiter(input: InputStream, fileName: String): Pair<Charset, Char> {
        val sampleBytes = ByteArray(16 * 1024)
        var total = 0
        var hitEof = false
        while (total < sampleBytes.size) {
            val r = input.read(sampleBytes, total, sampleBytes.size - total)
            if (r <= 0) {
                hitEof = true
                break
            }
            total += r
        }
        val slice = sampleBytes.copyOf(total)
        val truncated = !hitEof
        val charset = BankImportRouter.detectCharset(slice, isTruncatedSample = truncated)
        val safeSlice = if (charset == Charsets.UTF_8 && truncated) {
            BankImportRouter.trimIncompleteTrailingUtf8(slice)
        } else {
            slice
        }
        val sampleText = String(safeSlice, charset).removePrefix("\uFEFF")

        val ext = fileName.substringAfterLast('.', "").lowercase()
        val firstLine = sampleText.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty()
        val delimiter = when {
            ext == "tsv" -> '\t'
            firstLine.count { it == '\t' } > firstLine.count { it == ',' } -> '\t'
            firstLine.count { it == ',' } >= firstLine.count { it == ';' } -> ','
            firstLine.count { it == ';' } > 0 -> ';'
            else -> ','
        }
        return charset to delimiter
    }

    /**
     * 逐条流式解析 RFC 4180 CSV/TSV 记录，避免将超大表格全量读入字符串列表。
     */
    internal fun streamCsvRecords(
        input: InputStream,
        charset: Charset,
        delimiter: Char,
        onRecord: (List<String>) -> Unit
    ) {
        BufferedReader(InputStreamReader(BufferedInputStream(input), charset)).use { reader ->
            val currentRow = ArrayList<String>(12)
            val currentField = StringBuilder()
            var inQuotes = false
            var fieldJustStarted = true
            var isFirstChar = true

            while (true) {
                val code = reader.read()
                if (code == -1) {
                    if (currentField.isNotEmpty() || currentRow.isNotEmpty()) {
                        currentRow.add(currentField.toString())
                        onRecord(currentRow.toList())
                    }
                    break
                }
                val ch = code.toChar()
                if (isFirstChar) {
                    isFirstChar = false
                    if (ch == '\uFEFF') continue
                }

                if (inQuotes) {
                    if (ch == '"') {
                        reader.mark(1)
                        val next = reader.read()
                        if (next == '"'.code) {
                            currentField.append('"')
                        } else {
                            inQuotes = false
                            if (next != -1) reader.reset()
                        }
                    } else {
                        currentField.append(ch)
                    }
                } else {
                    when (ch) {
                        '"' -> {
                            if (fieldJustStarted && currentField.isEmpty()) {
                                inQuotes = true
                                fieldJustStarted = false
                            } else {
                                currentField.append(ch)
                            }
                        }
                        delimiter -> {
                            currentRow.add(currentField.toString())
                            currentField.setLength(0)
                            fieldJustStarted = true
                        }
                        '\r' -> {
                            reader.mark(1)
                            val next = reader.read()
                            if (next != '\n'.code && next != -1) reader.reset()
                            currentRow.add(currentField.toString())
                            onRecord(currentRow.toList())
                            currentRow.clear()
                            currentField.setLength(0)
                            fieldJustStarted = true
                        }
                        '\n' -> {
                            currentRow.add(currentField.toString())
                            onRecord(currentRow.toList())
                            currentRow.clear()
                            currentField.setLength(0)
                            fieldJustStarted = true
                        }
                        else -> {
                            currentField.append(ch)
                            fieldJustStarted = false
                        }
                    }
                }
            }
        }
    }
}
