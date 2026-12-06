package com.tiegongji.data.db

import android.content.ContentValues
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import com.tiegongji.domain.model.Direction
import com.tiegongji.domain.model.Scene
import com.tiegongji.domain.model.Source
import com.tiegongji.domain.model.Txn
import com.tiegongji.domain.model.TxnDraft
import com.tiegongji.domain.model.TxnStatus

/** 账单表读写。全部同步接口，由 Repository 切到 IO 线程。 */
class TxnDao(private val helper: TjDb) {

    private val db: SQLiteDatabase get() = helper.writableDatabase

    fun insert(txn: Txn): Long = db.insertWithOnConflict(
        TABLE, null, txn.toValues(), SQLiteDatabase.CONFLICT_IGNORE,
    )

    fun insertDraft(
        draft: TxnDraft,
        rawEventId: Long?,
        now: Long,
        status: TxnStatus = TxnStatus.DRAFT,
    ): Long = db.insertWithOnConflict(
        TABLE,
        null,
        ContentValues().apply {
            put("occurred_at", draft.occurredAt)
            put("amount_cents", draft.amountCents)
            put("direction", draft.direction.name)
            put("category", draft.category)
            put("account", draft.account)
            put("merchant", draft.merchant)
            put("note", draft.note)
            put("scene", draft.scene.name)
            put("source", Source.NOTIFICATION.name)
            put("status", status.name)
            put("confidence", draft.confidence)
            put("fingerprint", draft.fingerprint)
            put("dedupe_key", null as String?)
            put("raw_event_id", rawEventId)
            put("created_at", now)
            put("updated_at", now)
        },
        SQLiteDatabase.CONFLICT_IGNORE,
    )

    fun byId(id: Long): Txn? =
        db.query(TABLE, null, "id = ?", arrayOf(id.toString()), null, null, null, "1")
            .use { if (it.moveToFirst()) it.toTxn() else null }

    fun drafts(limit: Int = 200): List<Txn> =
        db.query(
            TABLE, null, "status = ?", arrayOf(TxnStatus.DRAFT.name),
            null, null, "occurred_at DESC", limit.toString(),
        ).use { it.toTxnList() }

    fun countByStatus(status: TxnStatus): Int =
        db.rawQuery("SELECT COUNT(*) FROM $TABLE WHERE status = ?", arrayOf(status.name)).use {
            if (it.moveToFirst()) it.getInt(0) else 0
        }

    fun listMonth(start: Long, endExclusive: Long, status: TxnStatus, limit: Int, offset: Int): List<Txn> =
        db.rawQuery(
            """
            SELECT * FROM $TABLE
            WHERE occurred_at >= ? AND occurred_at < ? AND status = ?
            ORDER BY occurred_at DESC, id DESC
            LIMIT ? OFFSET ?
            """.trimIndent(),
            arrayOf(start.toString(), endExclusive.toString(), status.name, limit.toString(), offset.toString()),
        ).use { it.toTxnList() }

    fun listRange(start: Long, endExclusive: Long, status: TxnStatus, limit: Int): List<Txn> =
        listMonth(start, endExclusive, status, limit, 0)

    /** 全量（导出/备份用），按时间倒序 */
    fun all(): List<Txn> =
        db.query(TABLE, null, "status != ?", arrayOf(TxnStatus.DELETED.name), null, null, "occurred_at DESC")
            .use { it.toTxnList() }

    fun update(txn: Txn): Int = db.update(
        TABLE,
        txn.toValues(),
        "id = ?",
        arrayOf(txn.id.toString()),
    )

    fun updateCategory(id: Long, category: String?, now: Long): Int = db.update(
        TABLE,
        ContentValues().apply {
            put("category", category)
            put("updated_at", now)
        },
        "id = ?",
        arrayOf(id.toString()),
    )

    fun updateStatus(id: Long, status: TxnStatus, now: Long): Int = db.update(
        TABLE,
        ContentValues().apply {
            put("status", status.name)
            put("updated_at", now)
        },
        "id = ?",
        arrayOf(id.toString()),
    )

    fun sumByDirection(start: Long, endExclusive: Long, status: TxnStatus = TxnStatus.POSTED): Pair<Long, Long> {
        val sql = """
            SELECT direction, COALESCE(SUM(amount_cents), 0)
            FROM $TABLE
            WHERE occurred_at >= ? AND occurred_at < ? AND status = ?
            GROUP BY direction
        """.trimIndent()
        var expense = 0L
        var income = 0L
        db.rawQuery(sql, arrayOf(start.toString(), endExclusive.toString(), status.name)).use { c ->
            while (c.moveToNext()) {
                when (c.getString(0)) {
                    Direction.EXPENSE.name -> expense = c.getLong(1)
                    Direction.INCOME.name -> income = c.getLong(1)
                }
            }
        }
        return expense to income
    }

    fun sumByCategory(
        start: Long,
        endExclusive: Long,
        direction: Direction,
        status: TxnStatus = TxnStatus.POSTED,
    ): List<Pair<String, Long>> {
        val sql = """
            SELECT COALESCE(category, '未分类'), SUM(amount_cents) AS total
            FROM $TABLE
            WHERE occurred_at >= ? AND occurred_at < ? AND status = ? AND direction = ?
            GROUP BY COALESCE(category, '未分类')
            ORDER BY ABS(total) DESC
        """.trimIndent()
        val out = ArrayList<Pair<String, Long>>()
        db.rawQuery(
            sql,
            arrayOf(start.toString(), endExclusive.toString(), status.name, direction.name),
        ).use { c ->
            while (c.moveToNext()) out += c.getString(0) to c.getLong(1)
        }
        return out
    }

    fun dailyTotals(start: Long, endExclusive: Long, status: TxnStatus = TxnStatus.POSTED): List<Pair<Long, Long>> {
        // 按本地日切分由调用方传日边界，这里按 occurred_at 的天桶计算依赖时区，
        // 简化：返回逐笔时间戳，由调用方聚合（个人账本量级足够小）
        val out = ArrayList<Pair<Long, Long>>()
        db.rawQuery(
            "SELECT occurred_at, amount_cents FROM $TABLE WHERE occurred_at >= ? AND occurred_at < ? AND status = ? ORDER BY occurred_at",
            arrayOf(start.toString(), endExclusive.toString(), status.name),
        ).use { c ->
            while (c.moveToNext()) out += c.getLong(0) to c.getLong(1)
        }
        return out
    }

    fun fingerprintExists(fingerprint: String): Boolean =
        db.rawQuery("SELECT 1 FROM $TABLE WHERE fingerprint = ? LIMIT 1", arrayOf(fingerprint)).use {
            it.moveToFirst()
        }

    /** 跨源去重：金额相同且时间落在 ±window 内的已存在账单 */
    fun fuzzyDuplicate(amountCents: Long, occurredAt: Long, windowMillis: Long): Boolean =
        db.rawQuery(
            "SELECT 1 FROM $TABLE WHERE amount_cents = ? AND occurred_at BETWEEN ? AND ? AND status != ? LIMIT 1",
            arrayOf(
                amountCents.toString(),
                (occurredAt - windowMillis).toString(),
                (occurredAt + windowMillis).toString(),
                TxnStatus.DELETED.name,
            ),
        ).use { it.moveToFirst() }

    fun deleteAll(): Int = db.delete(TABLE, null, null)

    fun insertBatch(txns: List<Txn>): Int {        if (txns.isEmpty()) return 0
        var inserted = 0
        db.beginTransaction()
        try {
            for (txn in txns) {
                val id = insert(txn)
                if (id != -1L) inserted++
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        return inserted
    }

    private fun Cursor.toTxn(): Txn = Txn(
        id = getLong(getColumnIndexOrThrow("id")),
        occurredAt = getLong(getColumnIndexOrThrow("occurred_at")),
        amountCents = getLong(getColumnIndexOrThrow("amount_cents")),
        direction = if (getString(getColumnIndexOrThrow("direction")) == Direction.INCOME.name) {
            Direction.INCOME
        } else {
            Direction.EXPENSE
        },
        category = getString(getColumnIndexOrThrow("category")),
        account = getString(getColumnIndexOrThrow("account")),
        merchant = getString(getColumnIndexOrThrow("merchant")),
        note = getString(getColumnIndexOrThrow("note")),
        scene = Scene.ofId(getString(getColumnIndexOrThrow("scene"))),
        source = Source.of(getString(getColumnIndexOrThrow("source"))),
        status = TxnStatus.of(getString(getColumnIndexOrThrow("status"))),
        confidence = getColumnIndex("confidence").let { if (isNull(it)) 0.0 else getDouble(it) },
        fingerprint = getString(getColumnIndexOrThrow("fingerprint")),
        dedupeKey = getString(getColumnIndexOrThrow("dedupe_key")),
        rawEventId = getColumnIndex("raw_event_id").let { if (isNull(it)) null else getLong(it) },
        createdAt = getLong(getColumnIndexOrThrow("created_at")),
        updatedAt = getLong(getColumnIndexOrThrow("updated_at")),
    )

    private fun Cursor.toTxnList(): List<Txn> {
        val out = ArrayList<Txn>(count)
        while (moveToNext()) out += toTxn()
        return out
    }

    private fun Txn.toValues(): ContentValues = ContentValues().apply {
        put("occurred_at", occurredAt)
        put("amount_cents", amountCents)
        put("direction", direction.name)
        put("category", category)
        put("account", account)
        put("merchant", merchant)
        put("note", note)
        put("scene", scene.name)
        put("source", source.name)
        put("status", status.name)
        put("confidence", confidence)
        put("fingerprint", fingerprint)
        put("dedupe_key", dedupeKey)
        put("raw_event_id", rawEventId)
        put("created_at", createdAt)
        put("updated_at", updatedAt)
    }

    companion object {
        const val TABLE = "txn"
    }
}
