package com.tiegongji88.data.export

import com.tiegongji88.data.db.BudgetEntity
import com.tiegongji88.data.db.CategoryEntity
import com.tiegongji88.data.db.TxnEntity
import com.tiegongji88.data.model.TxnKind
import com.tiegongji88.data.model.TxnSource
import org.json.JSONArray
import org.json.JSONObject

/**
 * 完整备份（JSON）。换手机、刷机、误删都靠它恢复。
 *
 * 用 org.json（安卓自带）而不是引第三方序列化库——省体积，格式也看得懂。
 * 版本号写在文件里，以后格式变了能认出来。
 */
object BackupCodec {

    const val FORMAT_VERSION = 1
    private const val MAGIC = "tiegongji88-backup"

    data class Backup(
        val exportedAt: Long,
        val txns: List<TxnEntity>,
        val categories: List<CategoryEntity>,
        val budgets: List<BudgetEntity>,
    )

    fun encode(backup: Backup): String {
        val root = JSONObject().apply {
            put("magic", MAGIC)
            put("formatVersion", FORMAT_VERSION)
            put("exportedAt", backup.exportedAt)
            put("categories", JSONArray().apply {
                backup.categories.forEach { c ->
                    put(JSONObject().apply {
                        put("id", c.id)
                        put("name", c.name)
                        put("kind", c.kind.name)
                        put("iconName", c.iconName)
                        put("sortOrder", c.sortOrder)
                        put("builtIn", c.builtIn)
                    })
                }
            })
            put("txns", JSONArray().apply {
                backup.txns.forEach { t ->
                    put(JSONObject().apply {
                        put("kind", t.kind.name)
                        put("amountCents", t.amountCents)
                        put("categoryId", t.categoryId)
                        put("occurredAt", t.occurredAt)
                        put("note", t.note)
                        put("merchant", t.merchant)

                        put("merchantLegal", t.merchantLegal)
                        put("source", t.source.name)
                        put("createdAt", t.createdAt)
                        put("fingerprint", t.fingerprint ?: JSONObject.NULL)
                    })
                }
            })
            put("budgets", JSONArray().apply {
                backup.budgets.forEach { b ->
                    put(JSONObject().apply {
                        put("monthKey", b.monthKey)
                        put("categoryId", b.categoryId ?: JSONObject.NULL)
                        put("limitCents", b.limitCents)
                    })
                }
            })
        }
        return root.toString(2)
    }

    /** 解析备份文件。格式不对就抛异常，让上层告诉用户"这不是本 App 的备份"。 */
    fun decode(json: String): Backup {
        val root = JSONObject(json)
        require(root.optString("magic") == MAGIC) { "这不是 88铁公鸡 的备份文件" }
        val version = root.optInt("formatVersion", 0)
        require(version == FORMAT_VERSION) { "备份格式版本 $version 暂不支持（当前支持 $FORMAT_VERSION）" }

        val categories = mutableListOf<CategoryEntity>()
        val catArray = root.optJSONArray("categories") ?: JSONArray()
        for (i in 0 until catArray.length()) {
            val o = catArray.getJSONObject(i)
            categories.add(
                CategoryEntity(
                    id = o.optLong("id"),
                    name = o.getString("name"),
                    kind = TxnKind.valueOf(o.getString("kind")),
                    iconName = o.optString("iconName", "label"),
                    sortOrder = o.optInt("sortOrder", i),
                    builtIn = o.optBoolean("builtIn", false),
                )
            )
        }

        val txns = mutableListOf<TxnEntity>()
        val txnArray = root.optJSONArray("txns") ?: JSONArray()
        for (i in 0 until txnArray.length()) {
            val o = txnArray.getJSONObject(i)
            val amount = o.getLong("amountCents")
            require(amount > 0) { "第 ${i + 1} 笔金额不合法" }
            txns.add(
                TxnEntity(
                    kind = TxnKind.valueOf(o.getString("kind")),
                    amountCents = amount,
                    categoryId = o.getLong("categoryId"),
                    occurredAt = o.getLong("occurredAt"),
                    note = o.optString("note", ""),
                    merchant = o.optString("merchant", ""),

                    merchantLegal = o.optString("merchantLegal", ""),
                    source = runCatching { TxnSource.valueOf(o.optString("source", "IMPORT")) }
                        .getOrDefault(TxnSource.IMPORT),
                    createdAt = o.optLong("createdAt", o.getLong("occurredAt")),
                    fingerprint = o.optString("fingerprint").takeIf { it.isNotBlank() && it != "null" },
                )
            )
        }

        val budgets = mutableListOf<BudgetEntity>()
        val budgetArray = root.optJSONArray("budgets") ?: JSONArray()
        for (i in 0 until budgetArray.length()) {
            val o = budgetArray.getJSONObject(i)
            budgets.add(
                BudgetEntity(
                    monthKey = o.getString("monthKey"),
                    categoryId = if (o.isNull("categoryId")) null else o.optLong("categoryId"),
                    limitCents = o.getLong("limitCents"),
                )
            )
        }

        return Backup(
            exportedAt = root.optLong("exportedAt", 0),
            txns = txns,
            categories = categories,
            budgets = budgets,
        )
    }

    fun fileName(now: Long = System.currentTimeMillis()): String =
        "88铁公鸡备份-${com.tiegongji88.core.Dates.fromEpochMillis(now)}.json"
}