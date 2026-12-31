package com.hwb.aianswerer.bank

import android.content.ContentValues
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import com.hwb.aianswerer.MyApplication
import com.hwb.aianswerer.config.ConfigRevision
import com.hwb.aianswerer.utils.AppLog
import java.util.UUID

/**
 * 批量事务写入统计。
 */
data class BatchInsertStats(
    val inserted: Int,
    val skippedDuplicates: Int
)

/**
 * 本地题库仓储：负责题库与题目 CRUD、分批事务导入（500 条/批）、FTS4 索引同步与检索召回。
 */
class BankRepository(
    private val dbHelper: BankDatabaseHelper,
    private val onMutation: () -> Unit = { ConfigRevision.bump() }
) {
    @Volatile
    private var cachedHasEnabledQuestions: Boolean? = null

    private fun notifyMutation() {
        cachedHasEnabledQuestions = null
        onMutation()
    }

    fun listBanks(): List<BankMeta> {
        val db = dbHelper.readableDatabase
        val result = mutableListOf<BankMeta>()
        db.rawQuery(
            "SELECT id, name, description, enabled, question_count, created_at, updated_at " +
                "FROM ${BankDatabaseHelper.TABLE_BANKS} ORDER BY updated_at DESC, created_at DESC",
            null
        ).use { cursor ->
            while (cursor.moveToNext()) {
                result.add(cursor.toBankMeta())
            }
        }
        cachedHasEnabledQuestions = result.any { it.enabled && it.questionCount > 0 }
        return result
    }

    fun getBank(bankId: String): BankMeta? {
        val db = dbHelper.readableDatabase
        db.rawQuery(
            "SELECT id, name, description, enabled, question_count, created_at, updated_at " +
                "FROM ${BankDatabaseHelper.TABLE_BANKS} WHERE id = ?",
            arrayOf(bankId)
        ).use { cursor ->
            return if (cursor.moveToFirst()) cursor.toBankMeta() else null
        }
    }

    fun getEnabledBankIds(): List<String> {
        val db = dbHelper.readableDatabase
        val ids = mutableListOf<String>()
        db.rawQuery(
            "SELECT id FROM ${BankDatabaseHelper.TABLE_BANKS} WHERE enabled = 1 AND question_count > 0",
            null
        ).use { cursor ->
            while (cursor.moveToNext()) {
                ids.add(cursor.getString(0))
            }
        }
        return ids
    }

    fun hasEnabledQuestions(): Boolean {
        cachedHasEnabledQuestions?.let { return it }
        val db = dbHelper.readableDatabase
        val exists = db.rawQuery(
            "SELECT 1 FROM ${BankDatabaseHelper.TABLE_BANKS} WHERE enabled = 1 AND question_count > 0 LIMIT 1",
            null
        ).use { cursor ->
            cursor.moveToFirst()
        }
        cachedHasEnabledQuestions = exists
        return exists
    }

    fun createBank(
        name: String,
        description: String = "",
        enabled: Boolean = true,
        id: String = "bank_${UUID.randomUUID().toString().replace("-", "").take(12)}"
    ): BankMeta {
        val now = System.currentTimeMillis()
        val trimmedName = name.trim().ifBlank { "未命名题库" }
        val trimmedDesc = description.trim()
        val values = ContentValues().apply {
            put("id", id)
            put("name", trimmedName)
            put("description", trimmedDesc)
            put("enabled", if (enabled) 1 else 0)
            put("question_count", 0)
            put("created_at", now)
            put("updated_at", now)
        }
        dbHelper.writableDatabase.insertOrThrow(BankDatabaseHelper.TABLE_BANKS, null, values)
        notifyMutation()
        return BankMeta(
            id = id,
            name = trimmedName,
            description = trimmedDesc,
            enabled = enabled,
            questionCount = 0,
            createdAt = now,
            updatedAt = now
        )
    }

    fun setBankEnabled(bankId: String, enabled: Boolean) {
        val values = ContentValues().apply {
            put("enabled", if (enabled) 1 else 0)
            put("updated_at", System.currentTimeMillis())
        }
        val updated = dbHelper.writableDatabase.update(
            BankDatabaseHelper.TABLE_BANKS,
            values,
            "id = ?",
            arrayOf(bankId)
        )
        if (updated > 0) notifyMutation()
    }

    fun updateBankMeta(bankId: String, name: String, description: String) {
        val trimmedName = name.trim()
        if (trimmedName.isEmpty()) return
        val values = ContentValues().apply {
            put("name", trimmedName)
            put("description", description.trim())
            put("updated_at", System.currentTimeMillis())
        }
        val updated = dbHelper.writableDatabase.update(
            BankDatabaseHelper.TABLE_BANKS,
            values,
            "id = ?",
            arrayOf(bankId)
        )
        if (updated > 0) notifyMutation()
    }

    fun deleteBank(bankId: String) {
        val db = dbHelper.writableDatabase
        db.beginTransaction()
        try {
            db.delete(BankDatabaseHelper.TABLE_QUESTIONS_FTS, "bank_id = ?", arrayOf(bankId))
            db.delete(BankDatabaseHelper.TABLE_BANKS, "id = ?", arrayOf(bankId))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        notifyMutation()
    }

    /**
     * 按批次（默认 500 条）事务写入题目并同步 FTS4 索引，按 `(bank_id, content_hash)` 自动去重。
     */
    fun insertQuestionsBatch(
        bankId: String,
        questions: Iterable<BankQuestion>,
        batchSize: Int = DEFAULT_BATCH_SIZE,
        onProgress: ((processed: Int) -> Unit)? = null
    ): BatchInsertStats {
        val db = dbHelper.writableDatabase
        val effectiveBatch = batchSize.coerceIn(1, 2000)
        var inserted = 0
        var skipped = 0
        var processed = 0

        val iterator = questions.iterator()
        while (iterator.hasNext()) {
            db.beginTransaction()
            try {
                var countInBatch = 0
                while (countInBatch < effectiveBatch && iterator.hasNext()) {
                    val q = iterator.next()
                    val existingBlankQuestions = if (q.questionType == QuestionType.BLANK && q.blankAnswers.isNotEmpty()) {
                        findBlankQuestionsWithSamePrimaryContent(db, bankId, q)
                    } else {
                        emptyList()
                    }
                    if (existingBlankQuestions.isNotEmpty()) {
                        val canonical = existingBlankQuestions.first()
                        val mergedBlankAnswers = existingBlankQuestions
                            .drop(1)
                            .fold(blankAnswerGroupsOf(canonical)) { merged, existing ->
                                mergeBlankAnswers(merged, blankAnswerGroupsOf(existing))
                            }
                            .let { mergeBlankAnswers(it, q.blankAnswers) }
                        if (mergedBlankAnswers != canonical.blankAnswers || existingBlankQuestions.size > 1) {
                            val mergedHash = TextNormalizer.computeContentHash(
                                normalizedStem = canonical.normalizedStem,
                                options = canonical.options,
                                answer = emptyList(),
                                blankAnswers = mergedBlankAnswers
                            )
                            existingBlankQuestions.drop(1).forEach { duplicate ->
                                db.delete(BankDatabaseHelper.TABLE_QUESTIONS_FTS, "docid = ?", arrayOf(duplicate.id.toString()))
                                db.delete(
                                    BankDatabaseHelper.TABLE_QUESTIONS,
                                    "id = ? AND bank_id = ?",
                                    arrayOf(duplicate.id.toString(), bankId)
                                )
                            }
                            val mergedValues = ContentValues().apply {
                                put("blank_answers_json", BankJsonCodec.serializeBlankAnswers(mergedBlankAnswers))
                                put("answer_json", BankJsonCodec.serializeStringList(mergedBlankAnswers.mapNotNull { it.firstOrNull() }))
                                put("content_hash", mergedHash)
                            }
                            db.update(
                                BankDatabaseHelper.TABLE_QUESTIONS,
                                mergedValues,
                                "id = ? AND bank_id = ?",
                                arrayOf(canonical.id.toString(), bankId)
                            )
                        }
                        skipped++
                        countInBatch++
                        processed++
                        continue
                    }
                    val qValues = ContentValues().apply {
                        put("bank_id", bankId)
                        put("question_type", q.questionType.wireValue)
                        put("stem", q.stem)
                        put("normalized_stem", q.normalizedStem)
                        put("stem_hash", q.stemHash)
                        put("content_hash", q.contentHash)
                        put("options_json", BankJsonCodec.serializeOptions(q.options))
                        put("answer_json", BankJsonCodec.serializeStringList(q.answer))
                        put("blank_answers_json", BankJsonCodec.serializeBlankAnswers(q.blankAnswers))
                        put("analysis", q.analysis)
                        put("category", q.category)
                    }
                    val rowId = db.insertWithOnConflict(
                        BankDatabaseHelper.TABLE_QUESTIONS,
                        null,
                        qValues,
                        SQLiteDatabase.CONFLICT_IGNORE
                    )
                    if (rowId != -1L) {
                        val ftsValues = ContentValues().apply {
                            put("docid", rowId)
                            put("bank_id", bankId)
                            put("stem_tokens", TextNormalizer.toSearchTokens(q.normalizedStem))
                            put("options_tokens", TextNormalizer.optionsToSearchTokens(q.options))
                        }
                        db.insertOrThrow(BankDatabaseHelper.TABLE_QUESTIONS_FTS, null, ftsValues)
                        inserted++
                    } else {
                        skipped++
                    }
                    countInBatch++
                    processed++
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
            onProgress?.invoke(processed)
        }

        refreshBankQuestionCount(db, bankId)
        notifyMutation()
        return BatchInsertStats(inserted = inserted, skippedDuplicates = skipped)
    }

    private fun findBlankQuestionsWithSamePrimaryContent(
        db: SQLiteDatabase,
        bankId: String,
        incoming: BankQuestion
    ): List<BankQuestion> {
        val incomingGroups = blankAnswerGroupsOf(incoming)
        if (incomingGroups.isEmpty()) return emptyList()
        val incomingBaseHash = TextNormalizer.computeContentHash(
            normalizedStem = incoming.normalizedStem,
            options = incoming.options,
            answer = emptyList()
        )
        val matches = mutableListOf<BankQuestion>()
        db.rawQuery(
            "SELECT $QUESTION_COLUMNS FROM ${BankDatabaseHelper.TABLE_QUESTIONS} " +
                "WHERE bank_id = ? AND stem_hash = ? AND question_type = ? ORDER BY id",
            arrayOf(bankId, incoming.stemHash, QuestionType.BLANK.wireValue)
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val existing = cursor.toBankQuestion()
                val existingBaseHash = TextNormalizer.computeContentHash(
                    normalizedStem = existing.normalizedStem,
                    options = existing.options,
                    answer = emptyList()
                )
                val existingGroups = blankAnswerGroupsOf(existing)
                if (existingBaseHash == incomingBaseHash && blankGroupsOverlap(existingGroups, incomingGroups)) {
                    matches += existing
                }
            }
        }
        return matches
    }

    private fun blankAnswerGroupsOf(question: BankQuestion): List<List<String>> =
        question.blankAnswers.ifEmpty { question.answer.map { listOf(it) } }

    private fun blankGroupsOverlap(
        existing: List<List<String>>,
        incoming: List<List<String>>
    ): Boolean {
        if (existing.isEmpty() || existing.size != incoming.size) return false
        return existing.indices.all { index ->
            val existingSet = existing[index].mapNotNull(::canonicalBlankAnswer).toSet()
            val incomingSet = incoming[index].mapNotNull(::canonicalBlankAnswer)
            existingSet.isNotEmpty() && incomingSet.any { it in existingSet }
        }
    }

    private fun canonicalBlankAnswer(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        return TextNormalizer.normalizeOptionText(trimmed).ifEmpty { trimmed.lowercase() }
    }

    private fun mergeBlankAnswers(
        existing: List<List<String>>,
        incoming: List<List<String>>
    ): List<List<String>> {
        return (0 until maxOf(existing.size, incoming.size)).map { index ->
            val merged = LinkedHashMap<String, String>()
            (existing.getOrNull(index).orEmpty() + incoming.getOrNull(index).orEmpty()).forEach { answer ->
                val trimmed = answer.trim()
                if (trimmed.isNotEmpty()) {
                    val canonical = TextNormalizer.normalizeOptionText(trimmed).ifEmpty { trimmed.lowercase() }
                    merged.putIfAbsent(canonical, trimmed)
                }
            }
            merged.values.toList()
        }
    }

    fun deleteQuestion(bankId: String, questionId: Long) {
        val db = dbHelper.writableDatabase
        var deleted = 0
        db.beginTransaction()
        try {
            deleted = db.delete(
                BankDatabaseHelper.TABLE_QUESTIONS,
                "id = ? AND bank_id = ?",
                arrayOf(questionId.toString(), bankId)
            )
            if (deleted > 0) {
                db.delete(BankDatabaseHelper.TABLE_QUESTIONS_FTS, "docid = ?", arrayOf(questionId.toString()))
                refreshBankQuestionCount(db, bankId)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        if (deleted > 0) notifyMutation()
    }

    fun getQuestionsPage(
        bankId: String,
        query: String = "",
        limit: Int = 50,
        offset: Int = 0
    ): List<BankQuestion> {
        val db = dbHelper.readableDatabase
        val trimmed = query.trim()
        if (trimmed.isEmpty()) {
            val result = mutableListOf<BankQuestion>()
            db.rawQuery(
                "SELECT $QUESTION_COLUMNS FROM ${BankDatabaseHelper.TABLE_QUESTIONS} " +
                    "WHERE bank_id = ? ORDER BY id DESC LIMIT ? OFFSET ?",
                arrayOf(bankId, limit.toString(), offset.toString())
            ).use { cursor ->
                while (cursor.moveToNext()) result.add(cursor.toBankQuestion())
            }
            return result
        }

        // 先尝试 FTS4 检索，若无结果（如标点/子串）回退 LIKE
        val normQuery = TextNormalizer.normalizeStem(trimmed)
        val tokens = TextNormalizer.selectQueryTokens(normQuery, maxTokens = 6)
        if (tokens.isNotEmpty()) {
            val matchExpr = tokens.joinToString(" ") { quoteFtsToken(it) }
            val ftsResult = mutableListOf<BankQuestion>()
            runCatching {
                db.rawQuery(
                    "SELECT $QUALIFIED_QUESTION_COLUMNS FROM ${BankDatabaseHelper.TABLE_QUESTIONS_FTS} f " +
                        "CROSS JOIN ${BankDatabaseHelper.TABLE_QUESTIONS} q ON q.id = f.docid " +
                        "WHERE f.${BankDatabaseHelper.TABLE_QUESTIONS_FTS} MATCH ? AND q.bank_id = ? " +
                        "ORDER BY q.id DESC LIMIT ? OFFSET ?",
                    arrayOf(matchExpr, bankId, limit.toString(), offset.toString())
                ).use { cursor ->
                    while (cursor.moveToNext()) ftsResult.add(cursor.toBankQuestion())
                }
            }
            if (ftsResult.isNotEmpty()) return ftsResult
        }

        val escapedLike = trimmed
            .replace("\\", "\\\\")
            .replace("%", "\\%")
            .replace("_", "\\_")
        val likePattern = "%$escapedLike%"
        val fallback = mutableListOf<BankQuestion>()
        db.rawQuery(
            "SELECT $QUESTION_COLUMNS FROM ${BankDatabaseHelper.TABLE_QUESTIONS} " +
                "WHERE bank_id = ? AND (stem LIKE ? ESCAPE '\\' OR analysis LIKE ? ESCAPE '\\' OR category LIKE ? ESCAPE '\\') " +
                "ORDER BY id DESC LIMIT ? OFFSET ?",
            arrayOf(bankId, likePattern, likePattern, likePattern, limit.toString(), offset.toString())
        ).use { cursor ->
            while (cursor.moveToNext()) fallback.add(cursor.toBankQuestion())
        }
        return fallback
    }

    /**
     * 按导入顺序读取整本本地题库的全部题目（供 Shiroha 兼容 JSON 导出使用）。
     */
    fun getAllQuestions(bankId: String): List<BankQuestion> {
        val db = dbHelper.readableDatabase
        val result = mutableListOf<BankQuestion>()
        db.rawQuery(
            "SELECT $QUESTION_COLUMNS FROM ${BankDatabaseHelper.TABLE_QUESTIONS} " +
                "WHERE bank_id = ? ORDER BY id ASC",
            arrayOf(bankId)
        ).use { cursor ->
            while (cursor.moveToNext()) result.add(cursor.toBankQuestion())
        }
        return result
    }

    /**
     * Stage 0：通过 B-Tree 索引按 `stem_hash` 毫秒级精确查找（兼容多道同题干不同选项的考题）。
     */
    fun findByStemHash(
        stemHash: String,
        enabledBankIds: List<String>,
        limit: Int = 20
    ): List<BankQuestion> {
        if (stemHash.isBlank() || enabledBankIds.isEmpty()) return emptyList()
        val db = dbHelper.readableDatabase
        val placeholders = enabledBankIds.joinToString(",") { "?" }
        val args = ArrayList<String>(enabledBankIds.size + 2).apply {
            add(stemHash)
            addAll(enabledBankIds)
            add(limit.toString())
        }.toTypedArray()
        val result = mutableListOf<BankQuestion>()
        db.rawQuery(
            "SELECT $QUESTION_COLUMNS FROM ${BankDatabaseHelper.TABLE_QUESTIONS} " +
                "WHERE stem_hash = ? AND bank_id IN ($placeholders) LIMIT ?",
            args
        ).use { cursor ->
            while (cursor.moveToNext()) result.add(cursor.toBankQuestion())
        }
        return result
    }

    /**
     * Stage 1：FTS4 分层高召回检索（题干与选项独立配额，避免高频选项词饿死题干召回，也避免通用题干被 LIMIT 截断）。
     *
     * 1. 题干通道（独立上限 [maxCandidates]）：
     *    - Tight AND（3 个跨题干采样词）→ Stride Pairwise AND（题干命中 <3 时）→ Single-token OR 兜底；
     * 2. 选项通道（独立上限 `maxCandidates / 2`，仅当存在 >=2 个屏幕选项词时）：
     *    - 在 `options_tokens` 列执行 Tight AND / Stride Pairwise AND，精准命中海量“下列说法正确的是”等通用题干；
     * 3. 合并双通道去重输出。
     */
    fun recallCandidatesFts(
        queryTokens: List<String>,
        enabledBankIds: List<String>,
        maxCandidates: Int = 40,
        optionTokens: List<String> = emptyList()
    ): List<BankQuestion> {
        if ((queryTokens.isEmpty() && optionTokens.isEmpty()) || enabledBankIds.isEmpty()) return emptyList()
        val db = dbHelper.readableDatabase
        val stemCollected = LinkedHashMap<Long, BankQuestion>(maxCandidates)

        // 1a. 题干 Tight AND（3 个均匀采样题干词）
        if (queryTokens.size >= 3) {
            val tight = listOf(
                queryTokens.first(),
                queryTokens[queryTokens.size / 2],
                queryTokens.last()
            ).distinct()
            if (tight.size >= 2) {
                runFtsQuery(
                    db,
                    tight.joinToString(" ") { quoteFtsToken(it) },
                    enabledBankIds,
                    maxCandidates,
                    stemCollected
                )
            }
        }

        // 1b. 题干跨步双词 AND（覆盖不同位置，即使题干局部有 OCR 错字也能召回）
        if (stemCollected.size < 3 && queryTokens.size >= 2) {
            val pairs = buildStridePairs(queryTokens, maxPairs = 4)
            for ((a, b) in pairs) {
                if (stemCollected.size >= maxCandidates) break
                val expr = "${quoteFtsToken(a)} ${quoteFtsToken(b)}"
                runFtsQuery(db, expr, enabledBankIds, maxCandidates - stemCollected.size, stemCollected)
            }
        }

        // 2. 选项列独立配额召回（破解大题库中海量“下列说法正确的是”被题干 LIMIT 截断，且不挤占题干召回配额）
        val optionBudget = if (queryTokens.isEmpty()) maxCandidates else (maxCandidates / 2).coerceAtLeast(15)
        val optionCollected = LinkedHashMap<Long, BankQuestion>(optionBudget)
        if (optionTokens.size >= 2) {
            val optTight = listOf(
                optionTokens.first(),
                optionTokens[optionTokens.size / 2],
                optionTokens.last()
            ).distinct()
            if (optTight.size >= 2) {
                val optExpr = optTight.joinToString(" ") { "options_tokens:${quoteFtsToken(it)}" }
                runFtsQuery(db, optExpr, enabledBankIds, optionBudget, optionCollected)
            }
            if (optionCollected.size < 3) {
                val optPairs = buildStridePairs(optionTokens, maxPairs = 3)
                for ((a, b) in optPairs) {
                    if (optionCollected.size >= optionBudget) break
                    val expr = "options_tokens:${quoteFtsToken(a)} options_tokens:${quoteFtsToken(b)}"
                    runFtsQuery(db, expr, enabledBankIds, optionBudget - optionCollected.size, optionCollected)
                }
            }
        }

        val merged = LinkedHashMap<Long, BankQuestion>(stemCollected.size + optionCollected.size)
        merged.putAll(stemCollected)
        optionCollected.forEach { (id, q) -> merged.putIfAbsent(id, q) }

        // 3. 单语素 OR 兜底（仅当双通道均 0 命中时触发，覆盖极短题干或严重 OCR 噪声）
        if (merged.isEmpty()) {
            val fallbackTokens = queryTokens.ifEmpty { optionTokens }.take(6)
            val expr = fallbackTokens.joinToString(" OR ") { quoteFtsToken(it) }
            runFtsQuery(db, expr, enabledBankIds, maxCandidates, merged)
        }

        return merged.values.toList()
    }

    private fun runFtsQuery(
        db: SQLiteDatabase,
        matchExpr: String,
        enabledBankIds: List<String>,
        limit: Int,
        out: MutableMap<Long, BankQuestion>
    ) {
        if (limit <= 0 || matchExpr.isBlank()) return
        val placeholders = enabledBankIds.joinToString(",") { "?" }
        val args = ArrayList<String>(enabledBankIds.size + 2).apply {
            add(matchExpr)
            addAll(enabledBankIds)
            add(limit.toString())
        }.toTypedArray()

        runCatching {
            // 使用 CROSS JOIN 强制 SQLite 先走 FTS4 倒排索引 MATCH，再按 docid=q.id 主键回表，
            // 防止查询优化器反选 idx_questions_bank_id 退化为全库嵌套循环扫描。
            db.rawQuery(
                "SELECT $QUALIFIED_QUESTION_COLUMNS FROM ${BankDatabaseHelper.TABLE_QUESTIONS_FTS} f " +
                    "CROSS JOIN ${BankDatabaseHelper.TABLE_QUESTIONS} q ON q.id = f.docid " +
                    "WHERE f.${BankDatabaseHelper.TABLE_QUESTIONS_FTS} MATCH ? " +
                    "AND q.bank_id IN ($placeholders) LIMIT ?",
                args
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    val q = cursor.toBankQuestion()
                    out.putIfAbsent(q.id, q)
                }
            }
        }.onFailure { e ->
            AppLog.w("BankRepo", "FTS4 query failed for expr=$matchExpr: ${e.message}")
        }
    }

    private fun buildStridePairs(tokens: List<String>, maxPairs: Int): List<Pair<String, String>> {
        val n = tokens.size
        if (n < 2) return emptyList()
        val half = (n / 2).coerceAtLeast(1)
        val result = ArrayList<Pair<String, String>>(maxPairs)
        val seen = HashSet<Pair<String, String>>()
        for (i in 0 until half) {
            val j = (i + half).coerceAtMost(n - 1)
            if (i != j) {
                val pair = tokens[i] to tokens[j]
                if (seen.add(pair)) {
                    result.add(pair)
                    if (result.size >= maxPairs) return result
                }
            }
        }
        // 若词数较少，补相邻对
        for (i in 0 until n - 1) {
            val pair = tokens[i] to tokens[i + 1]
            if (seen.add(pair)) {
                result.add(pair)
                if (result.size >= maxPairs) return result
            }
        }
        return result
    }

    private fun refreshBankQuestionCount(db: SQLiteDatabase, bankId: String) {
        var count = 0
        db.rawQuery(
            "SELECT COUNT(*) FROM ${BankDatabaseHelper.TABLE_QUESTIONS} WHERE bank_id = ?",
            arrayOf(bankId)
        ).use { c ->
            if (c.moveToFirst()) count = c.getInt(0)
        }
        val values = ContentValues().apply {
            put("question_count", count)
            put("updated_at", System.currentTimeMillis())
        }
        db.update(BankDatabaseHelper.TABLE_BANKS, values, "id = ?", arrayOf(bankId))
    }

    private fun Cursor.toBankMeta(): BankMeta = BankMeta(
        id = getString(0),
        name = getString(1),
        description = getString(2),
        enabled = getInt(3) != 0,
        questionCount = getInt(4),
        createdAt = getLong(5),
        updatedAt = getLong(6)
    )

    private fun Cursor.toBankQuestion(): BankQuestion = BankQuestion(
        id = getLong(0),
        bankId = getString(1),
        questionType = QuestionType.fromRaw(getString(2)),
        stem = getString(3),
        normalizedStem = getString(4),
        stemHash = getString(5),
        contentHash = getString(6),
        options = BankJsonCodec.deserializeOptions(getString(7)),
        answer = BankJsonCodec.deserializeStringList(getString(8)),
        blankAnswers = BankJsonCodec.deserializeBlankAnswers(getString(9)),
        analysis = getString(10),
        category = getString(11)
    )

    private fun quoteFtsToken(token: String): String {
        val cleaned = token.replace("\"", "").replace("*", "").trim()
        return "\"$cleaned\""
    }

    companion object {
        const val DEFAULT_BATCH_SIZE = 500

        private const val QUESTION_COLUMNS =
            "id, bank_id, question_type, stem, normalized_stem, stem_hash, content_hash, " +
                "options_json, answer_json, blank_answers_json, analysis, category"

        private const val QUALIFIED_QUESTION_COLUMNS =
            "q.id, q.bank_id, q.question_type, q.stem, q.normalized_stem, q.stem_hash, q.content_hash, " +
                "q.options_json, q.answer_json, q.blank_answers_json, q.analysis, q.category"

        @Volatile
        private var instance: BankRepository? = null

        fun getInstance(): BankRepository {
            return instance ?: synchronized(this) {
                instance ?: BankRepository(
                    BankDatabaseHelper(MyApplication.getAppContext())
                ).also { instance = it }
            }
        }

        /**
         * 安全检测是否存在已启用且非空的本地题库（无可用 Context 时返回 false，不抛异常）。
         */
        fun hasEnabledQuestionsSafe(): Boolean = runCatching {
            getInstance().hasEnabledQuestions()
        }.getOrDefault(false)
    }
}
