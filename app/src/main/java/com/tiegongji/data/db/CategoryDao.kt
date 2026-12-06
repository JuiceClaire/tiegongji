package com.tiegongji.data.db

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import com.tiegongji.domain.model.Category
import com.tiegongji.domain.model.Direction

class CategoryDao(private val helper: TjDb) {

    private val db: SQLiteDatabase get() = helper.writableDatabase

    fun listAll(): List<Category> =
        db.query("category", null, null, null, null, null, "kind, sort").use { c ->
            val out = ArrayList<Category>(c.count)
            while (c.moveToNext()) {
                out += Category(
                    name = c.getString(c.getColumnIndexOrThrow("name")),
                    kind = if (c.getString(c.getColumnIndexOrThrow("kind")) == "INCOME") {
                        Direction.INCOME
                    } else {
                        Direction.EXPENSE
                    },
                    sort = c.getInt(c.getColumnIndexOrThrow("sort")),
                    archived = c.getInt(c.getColumnIndexOrThrow("archived")) == 1,
                )
            }
            out
        }

    fun listByKind(kind: Direction): List<Category> =
        listAll().filter { it.kind == kind && !it.archived }

    fun exists(name: String): Boolean =
        db.query("category", arrayOf("name"), "name = ?", arrayOf(name), null, null, null)
            .use { it.moveToFirst() }

    fun add(name: String, kind: Direction, sort: Int): Boolean {
        if (name.isBlank()) return false
        val values = ContentValues().apply {
            put("name", name)
            put("kind", kind.name)
            put("sort", sort)
            put("archived", 0)
        }
        return db.insertWithOnConflict("category", null, values, SQLiteDatabase.CONFLICT_IGNORE) != -1L
    }
}
