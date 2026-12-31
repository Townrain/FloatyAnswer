package com.hwb.aianswerer.bank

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
        // v1 初始版本，后续版本在此增量迁移
    }

    companion object {
        const val DB_NAME = "local_question_bank.db"
        const val DB_VERSION = 1

        const val TABLE_BANKS = "banks"
        const val TABLE_QUESTIONS = "questions"
        const val TABLE_QUESTIONS_FTS = "questions_fts"
    }
}
