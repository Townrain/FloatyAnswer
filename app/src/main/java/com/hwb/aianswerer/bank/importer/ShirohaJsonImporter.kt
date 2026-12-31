package com.hwb.aianswerer.bank.importer

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.hwb.aianswerer.bank.BankOption
import com.hwb.aianswerer.bank.BankQuestion
import java.io.InputStream

/**
 * Shiroha 标准 JSON + 通用扁平 JSON / JSONL 导入策略（Clean-Room 实现，零匿名 TypeToken）。
 *
 * 兼容结构：
 * 1. Shiroha 包装对象：`{ "name": "...", "questions": [...] }`（兼容 `items`/`data`/`list`）
 * 2. 根数组题列表：`[ { "question": "...", "options": [...], "answer": [...] }, ... ]`
 * 3. 多题库数组：`[ { "name": "...", "questions": [...] }, ... ]`
 * 4. JSONL / NDJSON：每行一条 JSON 题目对象
 *
 * 兼容选项格式：`[{"key":"A","text":"..."}]`、`{"A":"...","B":"..."}`、`["A. xxx","B. yyy"]`、`["xxx","yyy"]`、扁平列 `optionA..H` / `A..H`。
 */
object ShirohaJsonImporter : BankImportStrategy {

    override val id: String = "shiroha_json"
    override val name: String = "JSON / Shiroha 题库"

    private val CONTAINER_LIST_KEYS = listOf("questions", "items", "data", "list", "rows", "records")
    private val NAME_KEYS = listOf("name", "title", "bankName", "bank_name", "名称", "题库名称")

    override fun score(fileName: String, sampleText: String): Int {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        val trimmed = sampleText.trimStart()
        val looksLikeJson = trimmed.startsWith("{") || trimmed.startsWith("[")
        return when {
            ext in setOf("json", "jsonl", "ndjson") && looksLikeJson -> 98
            ext in setOf("json", "jsonl", "ndjson") -> 75
            looksLikeJson && (trimmed.contains("\":") || trimmed.contains("\" :")) -> 85
            else -> 0
        }
    }

    override fun preview(
        fileName: String,
        openStream: () -> InputStream,
        mappingOverride: FieldMapping?
    ): ImportPreview {
        val (text, _) = openStream().use { BankImportRouter.decodeStreamWithCharset(it) }
        val extracted = extractRawItems(text, fileName)

        val detectedFields = linkedSetOf<String>()
        extracted.items.take(30).forEach { obj ->
            obj.keySet().forEach { detectedFields.add(it) }
        }
        val fieldList = detectedFields.toList()
        val autoMapping = ImportFieldHeuristics.autoDetectMapping(fieldList)
        val effectiveMapping = ImportFieldHeuristics.mergeMapping(autoMapping, mappingOverride)

        val samples = mutableListOf<BankQuestion>()
        if (effectiveMapping.isComplete) {
            for (obj in extracted.items) {
                if (samples.size >= 5) break
                parseQuestionObject("preview", obj, effectiveMapping)?.let { samples.add(it) }
            }
        }

        return ImportPreview(
            strategyId = id,
            strategyName = name,
            suggestedBankName = extracted.bankName,
            detectedFields = fieldList,
            autoMapping = effectiveMapping,
            needsManualMapping = !effectiveMapping.isComplete,
            sampleQuestions = samples,
            totalEstimatedRows = extracted.items.size,
            warnings = extracted.warnings
        )
    }

    override fun parseAll(
        bankId: String,
        fileName: String,
        openStream: () -> InputStream,
        mappingOverride: FieldMapping?
    ): ImportParseResult {
        val (text, _) = openStream().use { BankImportRouter.decodeStreamWithCharset(it) }
        val extracted = extractRawItems(text, fileName)

        val detectedFields = linkedSetOf<String>()
        extracted.items.take(50).forEach { obj ->
            obj.keySet().forEach { detectedFields.add(it) }
        }
        val autoMapping = ImportFieldHeuristics.autoDetectMapping(detectedFields.toList())
        val mapping = ImportFieldHeuristics.mergeMapping(autoMapping, mappingOverride)

        val questions = ArrayList<BankQuestion>(extracted.items.size)
        var failedRows = extracted.malformedLines

        for (obj in extracted.items) {
            val parsed = runCatching { parseQuestionObject(bankId, obj, mapping) }.getOrNull()
            if (parsed != null) {
                questions.add(parsed)
            } else {
                failedRows++
            }
        }

        return ImportParseResult(
            bankName = extracted.bankName,
            questions = questions,
            failedRows = failedRows,
            warnings = extracted.warnings
        )
    }

    private data class ExtractedJsonItems(
        val bankName: String,
        val items: List<JsonObject>,
        val malformedLines: Int = 0,
        val warnings: List<String> = emptyList()
    )

    private fun extractRawItems(text: String, fileName: String): ExtractedJsonItems {
        val defaultName = BankImportRouter.stripExtension(fileName).ifBlank { "导入题库" }
        val trimmed = text.trim()
        if (trimmed.isEmpty()) {
            return ExtractedJsonItems(defaultName, emptyList(), warnings = listOf("文件内容为空"))
        }

        // 1. 尝试整文件标准 JSON 解析
        val parsedRoot = runCatching { JsonParser.parseString(trimmed) }.getOrNull()
        if (parsedRoot != null && (parsedRoot.isJsonObject || parsedRoot.isJsonArray)) {
            return when {
                parsedRoot.isJsonObject -> extractFromRootObject(parsedRoot.asJsonObject, defaultName)
                parsedRoot.isJsonArray -> extractFromRootArray(parsedRoot.asJsonArray, defaultName)
                else -> ExtractedJsonItems(defaultName, emptyList())
            }
        }

        // 2. 回退按 JSONL / NDJSON 逐行解析
        val items = mutableListOf<JsonObject>()
        var malformed = 0
        for (line in trimmed.lineSequence()) {
            val l = line.trim()
            if (l.isEmpty()) continue
            val elem = runCatching { JsonParser.parseString(l) }.getOrNull()
            if (elem != null && elem.isJsonObject) {
                items.add(elem.asJsonObject)
            } else {
                malformed++
            }
        }
        val warnings = if (items.isEmpty()) listOf("JSON 语法无效，无法解析题目列表") else emptyList()
        return ExtractedJsonItems(defaultName, items, malformedLines = malformed, warnings = warnings)
    }

    private fun extractFromRootObject(root: JsonObject, defaultName: String): ExtractedJsonItems {
        val bankName = NAME_KEYS.firstNotNullOfOrNull { key ->
            root.getStringOrNull(key)?.takeIf { it.isNotBlank() }
        } ?: defaultName

        for (listKey in CONTAINER_LIST_KEYS) {
            val elem = root.get(listKey)
            if (elem != null && elem.isJsonArray) {
                val arr = elem.asJsonArray
                val objs = mutableListOf<JsonObject>()
                var bad = 0
                arr.forEach { item ->
                    if (item.isJsonObject) objs.add(item.asJsonObject) else bad++
                }
                return ExtractedJsonItems(bankName, objs, malformedLines = bad)
            }
        }

        // 嵌套对象情况：例如 { "data": { "questions": [...] } }
        val dataObj = root.get("data")?.takeIf { it.isJsonObject }?.asJsonObject
        if (dataObj != null) {
            return extractFromRootObject(dataObj, bankName)
        }

        // 单道题 JSON 对象
        return ExtractedJsonItems(bankName, listOf(root))
    }

    private fun extractFromRootArray(arr: JsonArray, defaultName: String): ExtractedJsonItems {
        val objs = mutableListOf<JsonObject>()
        var bad = 0
        var detectedName = defaultName
        var multiBankDetected = false

        for (elem in arr) {
            if (!elem.isJsonObject) {
                bad++
                continue
            }
            val obj = elem.asJsonObject
            // 检测是否为多题库数组元素 [{ "name": "...", "questions": [...] }]
            val nestedListKey = CONTAINER_LIST_KEYS.firstOrNull { key ->
                obj.get(key)?.isJsonArray == true
            }
            if (nestedListKey != null) {
                multiBankDetected = true
                if (detectedName == defaultName) {
                    NAME_KEYS.firstNotNullOfOrNull { obj.getStringOrNull(it)?.takeIf(String::isNotBlank) }
                        ?.let { detectedName = it }
                }
                obj.getAsJsonArray(nestedListKey).forEach { qElem ->
                    if (qElem.isJsonObject) objs.add(qElem.asJsonObject) else bad++
                }
            } else {
                objs.add(obj)
            }
        }

        val warnings = if (multiBankDetected) {
            listOf("检测到多题库数组结构，已自动合并题目至当前目标题库")
        } else {
            emptyList()
        }
        return ExtractedJsonItems(detectedName, objs, malformedLines = bad, warnings = warnings)
    }

    private fun parseQuestionObject(
        bankId: String,
        obj: JsonObject,
        mapping: FieldMapping
    ): BankQuestion? {
        val stem = mapping.stemField?.let { obj.getStringOrNull(it) }.orEmpty()
        if (stem.isBlank()) return null

        val rawType = mapping.typeField?.let { obj.getStringOrNull(it) }
        val options = extractOptions(obj, mapping)
        val blankAnswers = extractBlankAnswers(obj, mapping.blankAnswersField)
        val rawAnswers = mapping.answerField?.let { extractAnswers(obj.get(it)) }.orEmpty()
        val analysis = mapping.analysisField?.let { obj.getStringOrNull(it) }.orEmpty()
        val category = mapping.categoryField?.let { obj.getStringOrNull(it) }.orEmpty()

        return ImportFieldHeuristics.buildBankQuestion(
            bankId = bankId,
            rawStem = stem,
            rawType = rawType,
            options = options,
            rawAnswers = rawAnswers,
            blankAnswers = blankAnswers,
            analysis = analysis,
            category = category
        )
    }

    private fun extractOptions(obj: JsonObject, mapping: FieldMapping): List<BankOption> {
        // 1. 优先从 options 字段提取（数组 / 对象 / 字符串）
        val optElem = mapping.optionsField?.let { obj.get(it) }
        if (optElem != null && !optElem.isJsonNull) {
            val fromField = parseOptionsElement(optElem)
            if (fromField.isNotEmpty()) return fromField
        }

        // 2. 回退从扁平列 optionA..optionH / A..H 提取
        if (mapping.optionColumnMap.isNotEmpty()) {
            return mapping.optionColumnMap.entries
                .sortedBy { it.key }
                .mapNotNull { (letter, colKey) ->
                    val value = obj.getStringOrNull(colKey)?.trim().orEmpty()
                    if (value.isEmpty()) null else BankOption(key = letter, text = value)
                }
        }
        return emptyList()
    }

    private fun parseOptionsElement(elem: JsonElement): List<BankOption> {
        return when {
            elem.isJsonArray -> {
                val arr = elem.asJsonArray
                val labelPrefix = Regex("""^\s*[\(（]?\s*([A-Ha-h])\s*[\)）]?\s*[.、:：．)\s]\s*(.*)$""")
                arr.mapIndexedNotNull { idx, item ->
                    when {
                        item.isJsonObject -> {
                            val o = item.asJsonObject
                            val k = (o.getStringOrNull("key") ?: o.getStringOrNull("label") ?: o.getStringOrNull("id"))
                                ?.trim()?.uppercase()
                                ?.ifEmpty { ('A' + idx).toString() }
                                ?: ('A' + idx).toString()
                            val t = (o.getStringOrNull("text") ?: o.getStringOrNull("value") ?: o.getStringOrNull("content"))
                                ?.trim().orEmpty()
                            if (t.isEmpty()) null else BankOption(k, t)
                        }
                        item.isJsonPrimitive -> {
                            val raw = item.asString.trim()
                            if (raw.isEmpty()) null
                            else {
                                val m = labelPrefix.matchEntire(raw)
                                if (m != null) {
                                    BankOption(m.groupValues[1].uppercase(), m.groupValues[2].trim())
                                } else {
                                    BankOption(('A' + idx).toString(), raw)
                                }
                            }
                        }
                        else -> null
                    }
                }
            }
            elem.isJsonObject -> {
                // 兼容 {"A": "网络层", "B": "传输层"} 对象映射格式
                elem.asJsonObject.entrySet()
                    .mapNotNull { (k, v) ->
                        if (v.isJsonNull || !v.isJsonPrimitive) null
                        else {
                            val text = v.asString.trim()
                            if (text.isEmpty()) null else BankOption(k.trim().uppercase(), text)
                        }
                    }
                    .sortedBy { it.key }
            }
            elem.isJsonPrimitive -> {
                ImportFieldHeuristics.parseCombinedOptionsString(elem.asString)
            }
            else -> emptyList()
        }
    }

    private fun extractAnswers(elem: JsonElement?): List<String> {
        if (elem == null || elem.isJsonNull) return emptyList()
        return when {
            elem.isJsonArray -> elem.asJsonArray.mapNotNull { item ->
                if (item.isJsonNull) null
                else if (item.isJsonPrimitive) item.asString.trim().takeIf { it.isNotEmpty() }
                else null
            }
            elem.isJsonPrimitive -> {
                val prim = elem.asJsonPrimitive
                when {
                    prim.isBoolean -> listOf(if (prim.asBoolean) "正确" else "错误")
                    else -> listOf(prim.asString.trim()).filter { it.isNotEmpty() }
                }
            }
            else -> emptyList()
        }
    }

    private fun extractBlankAnswers(obj: JsonObject, fieldName: String?): List<List<String>> {
        val elem = fieldName?.let { obj.get(it) } ?: obj.get("blankAnswers") ?: return emptyList()
        if (!elem.isJsonArray) return emptyList()
        return elem.asJsonArray.mapNotNull { group ->
            when {
                group.isJsonArray -> {
                    val alts = group.asJsonArray.mapNotNull { item ->
                        if (item.isJsonPrimitive) item.asString.trim().takeIf { it.isNotEmpty() } else null
                    }
                    alts.takeIf { it.isNotEmpty() }
                }
                group.isJsonPrimitive -> {
                    group.asString.trim().takeIf { it.isNotEmpty() }?.let { listOf(it) }
                }
                else -> null
            }
        }
    }

    private fun JsonObject.getStringOrNull(key: String): String? {
        val elem = get(key) ?: return null
        if (elem.isJsonNull) return null
        return if (elem.isJsonPrimitive) elem.asString else null
    }
}
