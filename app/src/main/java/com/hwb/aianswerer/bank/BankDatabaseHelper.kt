package com.hwb.aianswerer.bank

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.hwb.aianswerer.utils.AppLog

/**
 * 本地题库原生 SQLite + FTS4 存储引擎（不依赖 Room/KSP，兼容 minSdk 29+ 全 Android 机型）。
 *
 * 索引策略：
 * - `idx_questions_bank_content_hash`（唯一索引）：基于题干 + 选项 + 答案的 `content_hash` 去重，
 *   避免“下列说法正确的是”等通用题干被误判重复而静默丢弃。
 * - `idx_questions_stem_hash`（非唯一索引）：供 Stage 0 O(1) 毫秒级精确命中。
 * - `questions_fts`（标准内容型 FTS4，`notindexed=bank_id`，`docid = questions.id`）：
 *   支持安全按 `bank_id` 级联清理，避免 contentless 表删库失败。
 */
class BankDatabaseHelper(
    context: Context,
    dbName: String? = DB_NAME
) : SQLiteOpenHelper(context, dbName, null, DB_VERSION) {

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.setForeignKeyConstraintsEnabled(true)
        // 内存库（dbName == null）在部分运行环境下不支持 WAL，忽略返回值即可
        if (!db.isReadOnly && databaseName != null) {
            runCatching {
                db.enableWriteAheadLogging()
            }.onFailure {
                AppLog.w("BankDB", "enableWriteAheadLogging failed: ${it.message}")
            }
        }
    }

    override fun onOpen(db: SQLiteDatabase) {
        super.onOpen(db)
        if (!db.isReadOnly) {
            runCatching { db.execSQL("PRAGMA foreign_keys = ON;") }
            runCatching { db.execSQL("PRAGMA synchronous = NORMAL;") }
        }
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE $TABLE_BANKS (
                id             TEXT PRIMARY KEY,
                name           TEXT NOT NULL,
                description    TEXT NOT NULL DEFAULT '',
                enabled        INTEGER NOT NULL DEFAULT 1,
                question_count INTEGER NOT NULL DEFAULT 0,
                created_at     INTEGER NOT NULL,
                updated_at     INTEGER NOT NULL
            )
            """.trimIndent()
        )

        db.execSQL(
            """
            CREATE TABLE $TABLE_QUESTIONS (
                id                 INTEGER PRIMARY KEY AUTOINCREMENT,
                bank_id            TEXT NOT NULL,
                question_type      TEXT NOT NULL,
                stem               TEXT NOT NULL,
                normalized_stem    TEXT NOT NULL,
                stem_hash          TEXT NOT NULL,
                content_hash       TEXT NOT NULL,
                options_json       TEXT NOT NULL DEFAULT '[]',
                answer_json        TEXT NOT NULL DEFAULT '[]',
                blank_answers_json TEXT NOT NULL DEFAULT '[]',
                analysis           TEXT NOT NULL DEFAULT '',
                category           TEXT NOT NULL DEFAULT '',
                FOREIGN KEY(bank_id) REFERENCES $TABLE_BANKS(id) ON DELETE CASCADE
            )
            """.trimIndent()
        )

        db.execSQL(
            "CREATE UNIQUE INDEX idx_questions_bank_content_hash ON $TABLE_QUESTIONS(bank_id, content_hash)"
        )
        db.execSQL(
            "CREATE INDEX idx_questions_stem_hash ON $TABLE_QUESTIONS(stem_hash, bank_id)"
        )
        db.execSQL(
            "CREATE INDEX idx_questions_bank_id ON $TABLE_QUESTIONS(bank_id)"
        )

        db.execSQL(
            """
            CREATE VIRTUAL TABLE $TABLE_QUESTIONS_FTS USING fts4(
                bank_id,
                stem_tokens,
                options_tokens,
                notindexed=bank_id,
                tokenize=unicode61
            )
            """.trimIndent()
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) migrateSymbolAwareContentHashes(db)
    }

    private data class RehashedQuestion(
        val id: Long,
        val bankId: String,
        val questionType: String,
        val stem: String,
        val oldNormalizedStem: String,
        val options: List<BankOption>,
        val answer: List<String>,
        val blankAnswers: List<List<String>>
    )

    /** Rebuild hashes after semantic symbols and blank-answer aliases became part of question identity. */
    private fun migrateSymbolAwareContentHashes(db: SQLiteDatabase) {
        // Drop the old unique index while recomputing so canonical-equivalent legacy rows can be consolidated.
        db.execSQL("DROP INDEX IF EXISTS idx_questions_bank_content_hash")
        db.execSQL("DROP TABLE IF EXISTS bank_hash_migration_seen")
        db.execSQL("CREATE TEMP TABLE bank_hash_migration_seen (bank_id TEXT NOT NULL, identity_key TEXT NOT NULL, canonical_id INTEGER NOT NULL, PRIMARY KEY(bank_id, identity_key))")

        // Read in bounded pages and keep canonical identities in SQLite so a large local bank does not
        // require loading every question, answer, and option into the app process during upgrade.
        var lastId = 0L
        while (true) {
            val page = mutableListOf<RehashedQuestion>()
            db.rawQuery(
                "SELECT id, bank_id, question_type, stem, normalized_stem, options_json, answer_json, blank_answers_json " +
                    "FROM $TABLE_QUESTIONS WHERE id > ? ORDER BY id LIMIT $MIGRATION_PAGE_SIZE",
                arrayOf(lastId.toString())
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    page += RehashedQuestion(
                        id = cursor.getLong(0),
                        bankId = cursor.getString(1),
                        questionType = cursor.getString(2),
                        stem = cursor.getString(3),
                        oldNormalizedStem = cursor.getString(4),
                        options = BankJsonCodec.deserializeOptions(cursor.getString(5)),
                        answer = BankJsonCodec.deserializeStringList(cursor.getString(6)),
                        blankAnswers = BankJsonCodec.deserializeBlankAnswers(cursor.getString(7))
                    )
                }
            }
            if (page.isEmpty()) break
            lastId = page.last().id

            for (question in page) {
                val normalizedStem = TextNormalizer.normalizeStem(question.stem)
                val stemHash = TextNormalizer.computeStemHash(normalizedStem)
                val isBlank = question.questionType == QuestionType.BLANK.wireValue
                val blankGroups = if (isBlank) {
                    question.blankAnswers.ifEmpty { question.answer.map { listOf(it) } }
                } else {
                    emptyList()
                }
                val hasBlankAnswers = isBlank && blankGroups.isNotEmpty()
                val primaryHash = TextNormalizer.computeContentHash(
                    normalizedStem = normalizedStem,
                    options = question.options,
                    answer = emptyList()
                )

                if (hasBlankAnswers) {
                    // Only merge previously migrated BLANK rows in the same bank whose primary stem/options
                    // match AND whose per-blank answer groups actually overlap (true synonym expansion).
                    val overlapping = mutableListOf<Triple<Long, String, List<List<String>>>>()
                    db.rawQuery(
                        "SELECT id, normalized_stem, options_json, answer_json, blank_answers_json " +
                            "FROM $TABLE_QUESTIONS WHERE bank_id = ? AND stem_hash = ? AND question_type = ? AND id < ? ORDER BY id",
                        arrayOf(question.bankId, stemHash, QuestionType.BLANK.wireValue, question.id.toString())
                    ).use { cursor ->
                        while (cursor.moveToNext()) {
                            val existingId = cursor.getLong(0)
                            val existingNorm = cursor.getString(1)
                            val existingOpts = BankJsonCodec.deserializeOptions(cursor.getString(2))
                            val existingAns = BankJsonCodec.deserializeStringList(cursor.getString(3))
                            val existingBlanks = BankJsonCodec.deserializeBlankAnswers(cursor.getString(4))
                                .ifEmpty { existingAns.map { listOf(it) } }
                            val existingPrimary = TextNormalizer.computeContentHash(
                                normalizedStem = existingNorm,
                                options = existingOpts,
                                answer = emptyList()
                            )
                            if (existingPrimary == primaryHash && blankGroupsOverlap(existingBlanks, blankGroups)) {
                                overlapping += Triple(existingId, existingNorm, existingBlanks)
                            }
                        }
                    }

                    if (overlapping.isNotEmpty()) {
                        val canonical = overlapping.first()
                        val mergedBlankAnswers = overlapping
                            .drop(1)
                            .fold(canonical.third) { acc, item -> mergeBlankAnswerGroups(acc, item.third) }
                            .let { mergeBlankAnswerGroups(it, blankGroups) }
                        val mergedHash = TextNormalizer.computeContentHash(
                            normalizedStem = canonical.second,
                            options = question.options,
                            answer = emptyList(),
                            blankAnswers = mergedBlankAnswers
                        )
                        overlapping.drop(1).forEach { duplicate ->
                            db.delete(TABLE_QUESTIONS_FTS, "docid = ?", arrayOf(duplicate.first.toString()))
                            db.delete(TABLE_QUESTIONS, "id = ?", arrayOf(duplicate.first.toString()))
                        }
                        db.update(
                            TABLE_QUESTIONS,
                            ContentValues().apply {
                                put("blank_answers_json", BankJsonCodec.serializeBlankAnswers(mergedBlankAnswers))
                                put("answer_json", BankJsonCodec.serializeStringList(mergedBlankAnswers.mapNotNull { it.firstOrNull() }))
                                put("content_hash", mergedHash)
                            },
                            "id = ?",
                            arrayOf(canonical.first.toString())
                        )
                        db.delete(TABLE_QUESTIONS_FTS, "docid = ?", arrayOf(question.id.toString()))
                        db.delete(TABLE_QUESTIONS, "id = ?", arrayOf(question.id.toString()))
                    } else {
                        val canonicalBlankAnswers = if (question.blankAnswers.isNotEmpty()) {
                            mergeBlankAnswerGroups(emptyList(), question.blankAnswers)
                        } else {
                            emptyList()
                        }
                        val canonicalHash = TextNormalizer.computeContentHash(
                            normalizedStem = normalizedStem,
                            options = question.options,
                            answer = if (canonicalBlankAnswers.isNotEmpty()) emptyList() else question.answer,
                            blankAnswers = canonicalBlankAnswers
                        )
                        val values = ContentValues().apply {
                            put("normalized_stem", normalizedStem)
                            put("stem_hash", stemHash)
                            put("content_hash", canonicalHash)
                            if (canonicalBlankAnswers.isNotEmpty()) {
                                put("blank_answers_json", BankJsonCodec.serializeBlankAnswers(canonicalBlankAnswers))
                                put("answer_json", BankJsonCodec.serializeStringList(canonicalBlankAnswers.mapNotNull { it.firstOrNull() }))
                            }
                        }
                        db.update(TABLE_QUESTIONS, values, "id = ?", arrayOf(question.id.toString()))
                        refreshFtsIfTokensChanged(db, question, normalizedStem)
                    }
                    continue
                }

                val contentHash = TextNormalizer.computeContentHash(
                    normalizedStem = normalizedStem,
                    options = question.options,
                    answer = question.answer,
                    blankAnswers = question.blankAnswers
                )
                val identityKey = "content:$contentHash"
                val canonicalId = db.rawQuery(
                    "SELECT canonical_id FROM bank_hash_migration_seen WHERE bank_id = ? AND identity_key = ?",
                    arrayOf(question.bankId, identityKey)
                ).use { cursor -> if (cursor.moveToFirst()) cursor.getLong(0) else null }

                if (canonicalId == null) {
                    val values = ContentValues().apply {
                        put("normalized_stem", normalizedStem)
                        put("stem_hash", stemHash)
                        put("content_hash", contentHash)
                    }
                    db.update(TABLE_QUESTIONS, values, "id = ?", arrayOf(question.id.toString()))
                    refreshFtsIfTokensChanged(db, question, normalizedStem)
                    db.insertOrThrow(
                        "bank_hash_migration_seen",
                        null,
                        ContentValues().apply {
                            put("bank_id", question.bankId)
                            put("identity_key", identityKey)
                            put("canonical_id", question.id)
                        }
                    )
                } else {
                    db.delete(TABLE_QUESTIONS_FTS, "docid = ?", arrayOf(question.id.toString()))
                    db.delete(TABLE_QUESTIONS, "id = ?", arrayOf(question.id.toString()))
                }
            }
        }
        db.execSQL("DROP TABLE bank_hash_migration_seen")
        db.execSQL(
            "CREATE UNIQUE INDEX idx_questions_bank_content_hash ON $TABLE_QUESTIONS(bank_id, content_hash)"
        )
        db.execSQL(
            "UPDATE $TABLE_BANKS SET question_count = " +
                "(SELECT COUNT(*) FROM $TABLE_QUESTIONS WHERE $TABLE_QUESTIONS.bank_id = $TABLE_BANKS.id)"
        )
    }

    private fun refreshFtsIfTokensChanged(
        db: SQLiteDatabase,
        question: RehashedQuestion,
        newNormalizedStem: String
    ) {
        val oldTokens = TextNormalizer.toSearchTokens(question.oldNormalizedStem)
        val newTokens = TextNormalizer.toSearchTokens(newNormalizedStem)
        if (oldTokens == newTokens) return
        db.delete(TABLE_QUESTIONS_FTS, "docid = ?", arrayOf(question.id.toString()))
        db.insertOrThrow(
            TABLE_QUESTIONS_FTS,
            null,
            ContentValues().apply {
                put("docid", question.id)
                put("bank_id", question.bankId)
                put("stem_tokens", newTokens)
                put("options_tokens", TextNormalizer.optionsToSearchTokens(question.options))
            }
        )
    }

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

    private fun mergeBlankAnswerGroups(
        existing: List<List<String>>,
        incoming: List<List<String>>
    ): List<List<String>> = (0 until maxOf(existing.size, incoming.size)).map { index ->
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

    companion object {
        private const val MIGRATION_PAGE_SIZE = 256
        const val DB_NAME = "local_question_bank.db"
        const val DB_VERSION = 2

        const val TABLE_BANKS = "banks"
        const val TABLE_QUESTIONS = "questions"
        const val TABLE_QUESTIONS_FTS = "questions_fts"
    }
}
