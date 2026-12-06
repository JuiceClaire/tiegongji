package com.tiegongji.data.db

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import com.tiegongji.domain.parse.MerchantCategoryHit
import com.tiegongji.domain.parse.MerchantCategoryLookup

/**
 * 商户 -> 分类 词典，解析层通过 [MerchantCategoryLookup] 只读访问。
 * source=USER 优先级最高（用户显式改过），RULE 次之。
 */
class MerchantDictDao(private val helper: TjDb) : MerchantCategoryLookup {

    private val db: SQLiteDatabase get() = helper.writableDatabase

    override fun lookup(merchant: String): MerchantCategoryHit? {
        if (merchant.isBlank()) return null
        db.query(
            "merchant_category",
            arrayOf("category", "source"),
            "merchant = ?",
            arrayOf(merchant),
            null, null, null, "1",
        ).use { c ->
            if (!c.moveToFirst()) return null
            return MerchantCategoryHit(
                category = c.getString(0),
                userConfirmed = c.getString(1) == SOURCE_USER,
            )
        }
    }

    fun upsert(merchant: String, category: String, user: Boolean, now: Long) {
        if (merchant.isBlank() || category.isBlank()) return
        val source = if (user) SOURCE_USER else SOURCE_RULE
        val existing = lookup(merchant)
        if (existing != null && existing.userConfirmed && !user) return // 用户结论不被规则覆盖
        val values = ContentValues().apply {
            put("merchant", merchant)
            put("category", category)
            put("source", source)
            put("updated_at", now)
            put("hit_count", (existing?.let { 1 } ?: 1))
        }
        db.insertWithOnConflict("merchant_category", null, values, SQLiteDatabase.CONFLICT_REPLACE)
        db.execSQL(
            "UPDATE merchant_category SET hit_count = hit_count + 1, updated_at = ? WHERE merchant = ?",
            arrayOf<Any>(now, merchant),
        )
    }

    fun allPairs(): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>()
        db.query("merchant_category", arrayOf("merchant", "category"), null, null, null, null, "updated_at DESC")
            .use { c ->
                while (c.moveToNext()) out += c.getString(0) to c.getString(1)
            }
        return out
    }

    fun clear(): Int = db.delete("merchant_category", null, null)

    companion object {
        const val SOURCE_USER = "USER"
        const val SOURCE_RULE = "RULE"
    }
}
