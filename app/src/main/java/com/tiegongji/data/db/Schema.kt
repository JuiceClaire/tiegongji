package com.tiegongji.data.db

import android.database.sqlite.SQLiteDatabase

/**
 * 原生 SQLite 表结构（不用 Room：省一个注解处理器、省 ~300KB，见技术方案变更记录）。
 */
object Schema {

    const val VERSION = 1

    private val CREATE = listOf(
        """
        CREATE TABLE txn (
          id            INTEGER PRIMARY KEY AUTOINCREMENT,
          occurred_at   INTEGER NOT NULL,
          amount_cents  INTEGER NOT NULL,
          direction     TEXT    NOT NULL,
          category      TEXT,
          account       TEXT,
          merchant      TEXT,
          note          TEXT,
          scene         TEXT    NOT NULL,
          source        TEXT    NOT NULL,
          status        TEXT    NOT NULL,
          confidence    REAL,
          fingerprint   TEXT,
          dedupe_key    TEXT,
          raw_event_id  INTEGER,
          created_at    INTEGER NOT NULL,
          updated_at    INTEGER NOT NULL
        )
        """.trimIndent(),
        "CREATE INDEX idx_txn_occurred ON txn(occurred_at DESC)",
        "CREATE INDEX idx_txn_status ON txn(status)",
        // SQLite 唯一索引允许多个 NULL，所以手动/导入（fingerprint 为 NULL）不受影响
        "CREATE UNIQUE INDEX idx_txn_fp ON txn(fingerprint)",
        "CREATE UNIQUE INDEX idx_txn_dk ON txn(dedupe_key)",
        """
        CREATE TABLE category (
          name     TEXT PRIMARY KEY,
          kind     TEXT NOT NULL,
          sort     INTEGER NOT NULL,
          archived INTEGER NOT NULL DEFAULT 0
        )
        """.trimIndent(),
        """
        CREATE TABLE raw_event (
          id          INTEGER PRIMARY KEY AUTOINCREMENT,
          source      TEXT NOT NULL,
          pkg         TEXT,
          title       TEXT,
          text        TEXT NOT NULL,
          posted_at   INTEGER NOT NULL,
          captured_at INTEGER NOT NULL,
          outcome     TEXT NOT NULL,
          detail      TEXT
        )
        """.trimIndent(),
        "CREATE INDEX idx_raw_captured ON raw_event(captured_at DESC)",
        """
        CREATE TABLE merchant_category (
          merchant   TEXT PRIMARY KEY,
          category   TEXT NOT NULL,
          hit_count  INTEGER NOT NULL DEFAULT 1,
          source     TEXT NOT NULL,
          updated_at INTEGER NOT NULL
        )
        """.trimIndent(),
    )

    /** 种子分类：名字即业务主键（规则文件直接引用名字） */
    private val SEED_CATEGORIES = listOf(
        "餐饮" to 10, "买菜" to 20, "零食饮料" to 30, "交通" to 40, "居住" to 50,
        "通讯" to 60, "购物" to 70, "服饰" to 80, "数码" to 90, "医疗" to 100,
        "教育" to 110, "娱乐" to 120, "旅行" to 130, "人情" to 140, "宠物" to 150,
        "运动" to 160, "美容" to 170, "订阅" to 180, "保险" to 190, "还款" to 200,
        "手续费" to 210, "其他支出" to 220,
    )

    private val SEED_INCOME = listOf(
        "工资" to 10, "奖金" to 20, "红包" to 30, "退款" to 40, "投资收益" to 50, "其他收入" to 60,
    )

    fun create(db: SQLiteDatabase) {
        CREATE.forEach(db::execSQL)
    }

    fun seed(db: SQLiteDatabase) {
        // 注意：onCreate 本身已经在一个事务里，这里不能再 beginTransaction()
        SEED_CATEGORIES.forEach { (name, sort) ->
            insertCategory(db, name, "EXPENSE", sort)
        }
        SEED_INCOME.forEach { (name, sort) ->
            insertCategory(db, name, "INCOME", sort)
        }
    }

    private fun insertCategory(db: SQLiteDatabase, name: String, kind: String, sort: Int) {
        val values = android.content.ContentValues().apply {
            put("name", name)
            put("kind", kind)
            put("sort", sort)
            put("archived", 0)
        }
        db.insertWithOnConflict("category", null, values, SQLiteDatabase.CONFLICT_IGNORE)
    }
}
