package com.tiegongji.data.io

import com.tiegongji.domain.model.Category
import com.tiegongji.domain.model.Direction
import com.tiegongji.domain.model.Scene
import com.tiegongji.domain.model.Source
import com.tiegongji.domain.model.Txn
import com.tiegongji.domain.model.TxnStatus
import org.json.JSONArray
import org.json.JSONObject

/**
 * JSON 全量备份：账单 + 分类 + 商户词典。
 * 纯离线，所以备份恢复是唯一的"云同步"替代品。
 */
object BackupJson {

    const val VERSION = 1

    fun build(
        txns: List<Txn>,
        categories: List<Category>,
        merchantDict: List<Pair<String, String>>,
        exportedAt: Long,
    ): String {
        val root = JSONObject()
        root.put("format", "tiegongji-backup")
        root.put("version", VERSION)
        root.put("exportedAt", exportedAt)

        val txnArr = JSONArray()
        for (txn in txns) {
            txnArr.put(
                JSONObject()
                    .put("occurredAt", txn.occurredAt)
                    .put("amountCents", txn.amountCents)
                    .put("direction", txn.direction.name)
                    .put("category", txn.category)
                    .put("account", txn.account)
                    .put("merchant", txn.merchant)
                    .put("note", txn.note)
                    .put("scene", txn.scene.name)
                    .put("source", txn.source.name)
                    .put("status", txn.status.name)
                    .put("confidence", txn.confidence)
                    .put("fingerprint", txn.fingerprint)
                    .put("dedupeKey", txn.dedupeKey)
                    .put("createdAt", txn.createdAt)
                    .put("updatedAt", txn.updatedAt),
            )
        }
        root.put("txns", txnArr)

        val catArr = JSONArray()
        for (category in categories) {
            catArr.put(
                JSONObject()
                    .put("name", category.name)
                    .put("kind", category.kind.name)
                    .put("sort", category.sort)
                    .put("archived", category.archived),
            )
        }
        root.put("categories", catArr)

        val dictArr = JSONArray()
        for ((merchant, category) in merchantDict) {
            dictArr.put(JSONObject().put("merchant", merchant).put("category", category))
        }
        root.put("merchantDict", dictArr)

        return root.toString()
    }

    data class ParsedBackup(
        val txns: List<Txn>,
        val categories: List<Category>,
        val merchantDict: List<Pair<String, String>>,
    )

    fun parse(json: String): ParsedBackup {
        val root = JSONObject(json)
        require(root.optString("format") == "tiegongji-backup") { "不是铁公鸡备份文件" }

        val txns = ArrayList<Txn>()
        val txnArr = root.optJSONArray("txns")
        if (txnArr != null) {
            for (i in 0 until txnArr.length()) {
                val o = txnArr.optJSONObject(i) ?: continue
                txns += Txn(
                    id = 0,
                    occurredAt = o.optLong("occurredAt"),
                    amountCents = o.optLong("amountCents"),
                    direction = if (o.optString("direction") == "INCOME") Direction.INCOME else Direction.EXPENSE,
                    category = o.optString("category").ifBlank { null },
                    account = o.optString("account").ifBlank { null },
                    merchant = o.optString("merchant").ifBlank { null },
                    note = o.optString("note").ifBlank { null },
                    scene = Scene.ofId(o.optString("scene")),
                    source = Source.of(o.optString("source")),
                    status = TxnStatus.of(o.optString("status")),
                    confidence = o.optDouble("confidence", 1.0),
                    fingerprint = o.optString("fingerprint").ifBlank { null },
                    dedupeKey = o.optString("dedupeKey").ifBlank { null },
                    rawEventId = null,
                    createdAt = o.optLong("createdAt"),
                    updatedAt = o.optLong("updatedAt"),
                )
            }
        }

        val categories = ArrayList<Category>()
        val catArr = root.optJSONArray("categories")
        if (catArr != null) {
            for (i in 0 until catArr.length()) {
                val o = catArr.optJSONObject(i) ?: continue
                categories += Category(
                    name = o.optString("name"),
                    kind = if (o.optString("kind") == "INCOME") Direction.INCOME else Direction.EXPENSE,
                    sort = o.optInt("sort"),
                    archived = o.optBoolean("archived", false),
                )
            }
        }

        val dict = ArrayList<Pair<String, String>>()
        val dictArr = root.optJSONArray("merchantDict")
        if (dictArr != null) {
            for (i in 0 until dictArr.length()) {
                val o = dictArr.optJSONObject(i) ?: continue
                dict += o.optString("merchant") to o.optString("category")
            }
        }

        return ParsedBackup(txns, categories, dict)
    }
}
