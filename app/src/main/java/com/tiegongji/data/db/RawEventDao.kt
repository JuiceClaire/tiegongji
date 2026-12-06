package com.tiegongji.data.db

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import com.tiegongji.domain.model.Source

data class RawEventRow(
    val id: Long,
    val source: Source,
    val pkg: String?,
    val title: String?,
    val text: String,
    val postedAt: Long,
    val capturedAt: Long,
    val outcome: String,
    val detail: String?,
)

/** 原始事件表：只为调试/迭代规则服务，保留 7 天。 */
class RawEventDao(private val helper: TjDb) {

    private val db: SQLiteDatabase get() = helper.writableDatabase

    fun insert(
        source: Source,
        pkg: String?,
        title: String?,
        text: String,
        postedAt: Long,
        capturedAt: Long,
        outcome: String,
        detail: String?,
    ): Long = db.insert("raw_event", null, ContentValues().apply {
        put("source", source.name)
        put("pkg", pkg)
        put("title", title)
        put("text", text)
        put("posted_at", postedAt)
        put("captured_at", capturedAt)
        put("outcome", outcome)
        put("detail", detail)
    })

    fun updateOutcome(id: Long, outcome: String, detail: String?) {
        db.update(
            "raw_event",
            ContentValues().apply {
                put("outcome", outcome)
                put("detail", detail)
            },
            "id = ?",
            arrayOf(id.toString()),
        )
    }

    fun recent(limit: Int = 100): List<RawEventRow> =
        db.query("raw_event", null, null, null, null, null, "captured_at DESC", limit.toString())
            .use { c ->
                val out = ArrayList<RawEventRow>(c.count)
                while (c.moveToNext()) {
                    out += RawEventRow(
                        id = c.getLong(c.getColumnIndexOrThrow("id")),
                        source = Source.of(c.getString(c.getColumnIndexOrThrow("source"))),
                        pkg = c.getString(c.getColumnIndexOrThrow("pkg")),
                        title = c.getString(c.getColumnIndexOrThrow("title")),
                        text = c.getString(c.getColumnIndexOrThrow("text")),
                        postedAt = c.getLong(c.getColumnIndexOrThrow("posted_at")),
                        capturedAt = c.getLong(c.getColumnIndexOrThrow("captured_at")),
                        outcome = c.getString(c.getColumnIndexOrThrow("outcome")),
                        detail = c.getString(c.getColumnIndexOrThrow("detail")),
                    )
                }
                out
            }

    fun byId(id: Long): RawEventRow? = recent(limit = 1_000).firstOrNull { it.id == id }

    fun purgeOlderThan(beforeMillis: Long): Int =
        db.delete("raw_event", "captured_at < ?", arrayOf(beforeMillis.toString()))

    fun distinctPackages(limit: Int = 30): List<Pair<String, Int>> {
        val out = ArrayList<Pair<String, Int>>()
        db.rawQuery(
            "SELECT pkg, COUNT(*) FROM raw_event WHERE pkg IS NOT NULL GROUP BY pkg ORDER BY COUNT(*) DESC LIMIT ?",
            arrayOf(limit.toString()),
        ).use { c ->
            while (c.moveToNext()) out += c.getString(0) to c.getInt(1)
        }
        return out
    }

    fun clear(): Int = db.delete("raw_event", null, null)
}
