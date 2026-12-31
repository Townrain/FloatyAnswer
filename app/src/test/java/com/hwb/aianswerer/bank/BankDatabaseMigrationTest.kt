package com.hwb.aianswerer.bank

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class BankDatabaseMigrationTest {

    private val databaseName = "bank_hash_migration_test.db"

    @After
    fun cleanup() {
        RuntimeEnvironment.getApplication().deleteDatabase(databaseName)
    }

    @Test
    fun `v1 question hashes migrate and same symbolic question remains deduplicated`() {
        val context = RuntimeEnvironment.getApplication()
        context.deleteDatabase(databaseName)
        val stem = "Evaluate the factorial value of 5! now"
        val oldNormalizedStem = TextNormalizer.normalizeStem(stem).substringBefore('\uE000')
        val answer = listOf("120")
        val legacyHash = TextNormalizer.computeContentHash(oldNormalizedStem, emptyList(), answer)
        val newNormalizedStem = TextNormalizer.normalizeStem(stem)
        val expectedNewHash = TextNormalizer.computeContentHash(newNormalizedStem, emptyList(), answer)
        assertNotEquals(legacyHash, expectedNewHash)

        LegacyV1BankDatabase(context, databaseName).use { legacy ->
            val db = legacy.writableDatabase
            db.insertOrThrow(
                BankDatabaseHelper.TABLE_BANKS,
                null,
                ContentValues().apply {
                    put("id", "bank_old")
                    put("name", "Legacy")
                    put("description", "")
                    put("enabled", 1)
                    put("question_count", 1)
                    put("created_at", 1L)
                    put("updated_at", 1L)
                }
            )
            db.insertOrThrow(
                BankDatabaseHelper.TABLE_QUESTIONS,
                null,
                ContentValues().apply {
                    put("id", 1L)
                    put("bank_id", "bank_old")
                    put("question_type", QuestionType.SHORT.wireValue)
                    put("stem", stem)
                    put("normalized_stem", oldNormalizedStem)
                    put("stem_hash", TextNormalizer.computeStemHash(oldNormalizedStem))
                    put("content_hash", legacyHash)
                    put("options_json", BankJsonCodec.serializeOptions(emptyList()))
                    put("answer_json", BankJsonCodec.serializeStringList(answer))
                    put("blank_answers_json", BankJsonCodec.serializeBlankAnswers(emptyList()))
                    put("analysis", "")
                    put("category", "")
                }
            )
            db.insertOrThrow(
                BankDatabaseHelper.TABLE_QUESTIONS_FTS,
                null,
                ContentValues().apply {
                    put("docid", 1L)
                    put("bank_id", "bank_old")
                    put("stem_tokens", TextNormalizer.toSearchTokens(oldNormalizedStem))
                    put("options_tokens", "")
                }
            )
        }

        val upgraded = BankDatabaseHelper(context, databaseName)
        val db = upgraded.writableDatabase
        assertEquals(BankDatabaseHelper.DB_VERSION, db.version)
        db.rawQuery(
            "SELECT content_hash FROM ${BankDatabaseHelper.TABLE_QUESTIONS} WHERE id = 1",
            null
        ).use { cursor ->
            cursor.moveToFirst()
            assertEquals(expectedNewHash, cursor.getString(0))
        }

        val question = BankQuestion(
            bankId = "bank_old",
            questionType = QuestionType.SHORT,
            stem = stem,
            normalizedStem = newNormalizedStem,
            stemHash = TextNormalizer.computeStemHash(newNormalizedStem),
            contentHash = expectedNewHash,
            answer = answer
        )
        val stats = BankRepository(upgraded) {}.insertQuestionsBatch("bank_old", listOf(question))
        assertEquals(0, stats.inserted)
        assertEquals(1, stats.skippedDuplicates)

        val repository = BankRepository(upgraded) {}
        val blankStem = "What is the HTTP port ____?"
        val blankNormalizedStem = TextNormalizer.normalizeStem(blankStem)
        val firstBlankQuestion = BankQuestion(
            bankId = "bank_old",
            questionType = QuestionType.BLANK,
            stem = blankStem,
            normalizedStem = blankNormalizedStem,
            stemHash = TextNormalizer.computeStemHash(blankNormalizedStem),
            contentHash = TextNormalizer.computeContentHash(
                normalizedStem = blankNormalizedStem,
                options = emptyList(),
                answer = listOf("80"),
                blankAnswers = listOf(listOf("80"))
            ),
            answer = listOf("80"),
            blankAnswers = listOf(listOf("80"))
        )
        assertEquals(1, repository.insertQuestionsBatch("bank_old", listOf(firstBlankQuestion)).inserted)
        val expandedAliases = firstBlankQuestion.copy(
            contentHash = TextNormalizer.computeContentHash(
                normalizedStem = blankNormalizedStem,
                options = emptyList(),
                answer = listOf("80"),
                blankAnswers = listOf(listOf("80", "80端口"))
            ),
            blankAnswers = listOf(listOf("80", "80端口"))
        )
        val aliasMergeStats = repository.insertQuestionsBatch("bank_old", listOf(expandedAliases))
        assertEquals(0, aliasMergeStats.inserted)
        assertEquals(1, aliasMergeStats.skippedDuplicates)
        assertEquals(listOf(listOf("80", "80端口")), repository.getQuestionsPage("bank_old").single { it.stem == blankStem }.blankAnswers)
        val reversedAliases = expandedAliases.copy(
            answer = listOf("80端口"),
            blankAnswers = listOf(listOf("80端口", "80")),
            contentHash = TextNormalizer.computeContentHash(
                normalizedStem = blankNormalizedStem,
                options = emptyList(),
                answer = listOf("80端口"),
                blankAnswers = listOf(listOf("80端口", "80"))
            )
        )
        val reorderedAliasStats = repository.insertQuestionsBatch("bank_old", listOf(reversedAliases))
        assertEquals(0, reorderedAliasStats.inserted)
        assertEquals(1, reorderedAliasStats.skippedDuplicates)

        val twoBlankStem = "What is the HTTP port ____ ____?"
        val twoBlankNormalizedStem = TextNormalizer.normalizeStem(twoBlankStem)
        assertEquals(blankNormalizedStem, twoBlankNormalizedStem)
        val twoBlankQuestion = BankQuestion(
            bankId = "bank_old",
            questionType = QuestionType.BLANK,
            stem = twoBlankStem,
            normalizedStem = twoBlankNormalizedStem,
            stemHash = TextNormalizer.computeStemHash(twoBlankNormalizedStem),
            contentHash = TextNormalizer.computeContentHash(
                normalizedStem = twoBlankNormalizedStem,
                options = emptyList(),
                answer = listOf("80", "443"),
                blankAnswers = listOf(listOf("80"), listOf("443"))
            ),
            answer = listOf("80", "443"),
            blankAnswers = listOf(listOf("80"), listOf("443"))
        )
        assertEquals(1, repository.insertQuestionsBatch("bank_old", listOf(twoBlankQuestion)).inserted)

        val answerOnlyStem = "Provide one ____ response now"
        val answerOnlyNormalized = TextNormalizer.normalizeStem(answerOnlyStem)
        val answerOnlyBlank = BankQuestion(
            bankId = "bank_old",
            questionType = QuestionType.BLANK,
            stem = answerOnlyStem,
            normalizedStem = answerOnlyNormalized,
            stemHash = TextNormalizer.computeStemHash(answerOnlyNormalized),
            contentHash = TextNormalizer.computeContentHash(answerOnlyNormalized, emptyList(), listOf("alpha")),
            answer = listOf("alpha")
        )
        assertEquals(1, repository.insertQuestionsBatch("bank_old", listOf(answerOnlyBlank)).inserted)
        val enrichedBlank = answerOnlyBlank.copy(
            blankAnswers = listOf(listOf("alpha", "first")),
            contentHash = TextNormalizer.computeContentHash(
                normalizedStem = answerOnlyNormalized,
                options = emptyList(),
                answer = listOf("alpha"),
                blankAnswers = listOf(listOf("alpha", "first"))
            )
        )
        val enrichStats = repository.insertQuestionsBatch("bank_old", listOf(enrichedBlank))
        assertEquals(0, enrichStats.inserted)
        assertEquals(1, enrichStats.skippedDuplicates)
        assertEquals(
            listOf(listOf("alpha", "first")),
            repository.getQuestionsPage("bank_old").single { it.stem == answerOnlyStem }.blankAnswers
        )

        db.rawQuery(
            "SELECT COUNT(*) FROM ${BankDatabaseHelper.TABLE_QUESTIONS} WHERE bank_id = 'bank_old'",
            null
        ).use { cursor ->
            cursor.moveToFirst()
            assertEquals(4, cursor.getInt(0))
        }
        upgraded.close()
    }

    @Test
    fun `v1 blank rows with the same primary content merge accepted aliases and FTS entries`() {
        val context = RuntimeEnvironment.getApplication()
        context.deleteDatabase(databaseName)
        val stem = "What value completes this ____ question?"
        val oldNormalized = TextNormalizer.normalizeStem(stem).substringBefore('\uE000')

        LegacyV1BankDatabase(context, databaseName).use { legacy ->
            val db = legacy.writableDatabase
            db.insertOrThrow(
                BankDatabaseHelper.TABLE_BANKS,
                null,
                ContentValues().apply {
                    put("id", "bank_blank")
                    put("name", "Legacy blanks")
                    put("description", "")
                    put("enabled", 1)
                    put("question_count", 2)
                    put("created_at", 1L)
                    put("updated_at", 1L)
                }
            )
            val aliasRows = listOf(
                listOf(listOf("80")),
                listOf(listOf("eighty", "80")),
                listOf(listOf("80"), listOf("443"))
            )
            aliasRows.forEachIndexed { index, blankAnswers ->
                val answer = blankAnswers.mapNotNull { it.firstOrNull() }
                val id = index + 1L
                db.insertOrThrow(
                    BankDatabaseHelper.TABLE_QUESTIONS,
                    null,
                    ContentValues().apply {
                        put("id", id)
                        put("bank_id", "bank_blank")
                        put("question_type", QuestionType.BLANK.wireValue)
                        put("stem", stem)
                        put("normalized_stem", oldNormalized)
                        put("stem_hash", TextNormalizer.computeStemHash(oldNormalized))
                        put("content_hash", TextNormalizer.computeContentHash(oldNormalized, emptyList(), answer))
                        put("options_json", BankJsonCodec.serializeOptions(emptyList()))
                        put("answer_json", BankJsonCodec.serializeStringList(answer))
                        put("blank_answers_json", BankJsonCodec.serializeBlankAnswers(blankAnswers))
                        put("analysis", "")
                        put("category", "")
                    }
                )
                db.insertOrThrow(
                    BankDatabaseHelper.TABLE_QUESTIONS_FTS,
                    null,
                    ContentValues().apply {
                        put("docid", id)
                        put("bank_id", "bank_blank")
                        put("stem_tokens", TextNormalizer.toSearchTokens(oldNormalized))
                        put("options_tokens", "")
                    }
                )
            }
        }

        val upgraded = BankDatabaseHelper(context, databaseName)
        val repository = BankRepository(upgraded) {}
        val migratedQuestions = repository.getQuestionsPage("bank_blank")
        assertEquals(2, migratedQuestions.size)
        assertEquals(
            listOf(listOf("80", "eighty")),
            migratedQuestions.single { it.blankAnswers.size == 1 }.blankAnswers
        )
        assertEquals(
            listOf(listOf("80"), listOf("443")),
            migratedQuestions.single { it.blankAnswers.size == 2 }.blankAnswers
        )
        val db = upgraded.readableDatabase
        db.rawQuery("SELECT COUNT(*) FROM ${BankDatabaseHelper.TABLE_QUESTIONS_FTS}", null).use { cursor ->
            cursor.moveToFirst()
            assertEquals(2, cursor.getInt(0))
        }
        assertEquals(2, repository.getBank("bank_blank")?.questionCount)
        upgraded.close()
    }

    @Test
    fun `disjoint blank answers are preserved separately`() {
        val context = RuntimeEnvironment.getApplication()
        context.deleteDatabase(databaseName)
        val stem = "写出下图输出结果：____"
        val oldNormalized = TextNormalizer.normalizeStem(stem).substringBefore('\uE000')

        LegacyV1BankDatabase(context, databaseName).use { legacy ->
            val db = legacy.writableDatabase
            db.insertOrThrow(
                BankDatabaseHelper.TABLE_BANKS,
                null,
                ContentValues().apply {
                    put("id", "bank_disjoint")
                    put("name", "Disjoint blanks")
                    put("description", "")
                    put("enabled", 1)
                    put("question_count", 2)
                    put("created_at", 1L)
                    put("updated_at", 1L)
                }
            )
            listOf(listOf(listOf("100")), listOf(listOf("200"))).forEachIndexed { idx, blanks ->
                val ans = blanks.map { it.first() }
                val id = idx + 1L
                db.insertOrThrow(
                    BankDatabaseHelper.TABLE_QUESTIONS,
                    null,
                    ContentValues().apply {
                        put("id", id)
                        put("bank_id", "bank_disjoint")
                        put("question_type", QuestionType.BLANK.wireValue)
                        put("stem", stem)
                        put("normalized_stem", oldNormalized)
                        put("stem_hash", TextNormalizer.computeStemHash(oldNormalized))
                        put("content_hash", TextNormalizer.computeContentHash(oldNormalized, emptyList(), ans))
                        put("options_json", BankJsonCodec.serializeOptions(emptyList()))
                        put("answer_json", BankJsonCodec.serializeStringList(ans))
                        put("blank_answers_json", BankJsonCodec.serializeBlankAnswers(blanks))
                        put("analysis", "")
                        put("category", "")
                    }
                )
                db.insertOrThrow(
                    BankDatabaseHelper.TABLE_QUESTIONS_FTS,
                    null,
                    ContentValues().apply {
                        put("docid", id)
                        put("bank_id", "bank_disjoint")
                        put("stem_tokens", TextNormalizer.toSearchTokens(oldNormalized))
                        put("options_tokens", "")
                    }
                )
            }
        }

        val upgraded = BankDatabaseHelper(context, databaseName)
        val repository = BankRepository(upgraded) {}
        val afterMigration = repository.getQuestionsPage("bank_disjoint")
        assertEquals("Disjoint blank answers must NOT be merged during v2 migration", 2, afterMigration.size)
        assertEquals(setOf(listOf(listOf("100")), listOf(listOf("200"))), afterMigration.map { it.blankAnswers }.toSet())

        val normStem = TextNormalizer.normalizeStem(stem)
        val thirdDisjoint = BankQuestion(
            bankId = "bank_disjoint",
            questionType = QuestionType.BLANK,
            stem = stem,
            normalizedStem = normStem,
            stemHash = TextNormalizer.computeStemHash(normStem),
            contentHash = TextNormalizer.computeContentHash(normStem, emptyList(), listOf("300"), listOf(listOf("300"))),
            answer = listOf("300"),
            blankAnswers = listOf(listOf("300"))
        )
        val stats = repository.insertQuestionsBatch("bank_disjoint", listOf(thirdDisjoint))
        assertEquals("Disjoint blank answer must insert as distinct question", 1, stats.inserted)
        assertEquals(0, stats.skippedDuplicates)
        assertEquals(3, repository.getQuestionsPage("bank_disjoint").size)
        upgraded.close()
    }

    private class LegacyV1BankDatabase(context: Context, name: String) : SQLiteOpenHelper(context, name, null, 1) {
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE banks (id TEXT PRIMARY KEY, name TEXT NOT NULL, description TEXT NOT NULL DEFAULT '', " +
                    "enabled INTEGER NOT NULL DEFAULT 1, question_count INTEGER NOT NULL DEFAULT 0, " +
                    "created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL)"
            )
            db.execSQL(
                "CREATE TABLE questions (id INTEGER PRIMARY KEY AUTOINCREMENT, bank_id TEXT NOT NULL, " +
                    "question_type TEXT NOT NULL, stem TEXT NOT NULL, normalized_stem TEXT NOT NULL, " +
                    "stem_hash TEXT NOT NULL, content_hash TEXT NOT NULL, options_json TEXT NOT NULL DEFAULT '[]', " +
                    "answer_json TEXT NOT NULL DEFAULT '[]', blank_answers_json TEXT NOT NULL DEFAULT '[]', " +
                    "analysis TEXT NOT NULL DEFAULT '', category TEXT NOT NULL DEFAULT '', " +
                    "FOREIGN KEY(bank_id) REFERENCES banks(id) ON DELETE CASCADE)"
            )
            db.execSQL("CREATE UNIQUE INDEX idx_questions_bank_content_hash ON questions(bank_id, content_hash)")
            db.execSQL("CREATE INDEX idx_questions_stem_hash ON questions(stem_hash, bank_id)")
            db.execSQL("CREATE INDEX idx_questions_bank_id ON questions(bank_id)")
            db.execSQL(
                "CREATE VIRTUAL TABLE questions_fts USING fts4(bank_id, stem_tokens, options_tokens, " +
                    "notindexed=bank_id, tokenize=unicode61)"
            )
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
    }
}
