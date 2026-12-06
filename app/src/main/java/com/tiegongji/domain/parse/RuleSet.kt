package com.tiegongji.domain.parse

import com.tiegongji.domain.model.Direction
import org.json.JSONObject

/** 场景规则：包名 + 关键词组 + 方向 */
data class SceneRule(
    val id: String,
    val pkg: String?,
    val all: List<String>,
    val any: List<String>,
    val direction: Direction,
)

/**
 * 全部解析规则，来自 assets/rules/rules.json。
 * 规则外置的原因见技术方案 ADR-09：本 App 不联网，规则只能靠"改文件 + 重打包"迭代。
 */
data class RuleSet(
    val version: Int,
    val stripWords: List<String>,
    val amountPatterns: List<Regex>,
    val amountContextBoost: List<String>,
    val amountIgnoreNear: List<String>,
    val expenseWords: List<String>,
    val incomeWords: List<String>,
    val refundWords: List<String>,
    val scenes: List<SceneRule>,
    val merchantTemplates: List<Regex>,
    val categoryKeywords: Map<String, List<String>>,
    val accountKeywords: Map<String, List<String>>,
) {
    companion object {

        fun fromJson(json: JSONObject): RuleSet {
            val text = json.optJSONObject("text")
            val amount = json.optJSONObject("amount")
            val direction = json.optJSONObject("direction")
            val merchant = json.optJSONObject("merchant")

            val scenes = mutableListOf<SceneRule>()
            val sceneArr = json.optJSONArray("scenes")
            if (sceneArr != null) {
                for (i in 0 until sceneArr.length()) {
                    val o = sceneArr.optJSONObject(i) ?: continue
                    val id = o.optString("id", "")
                    if (id.isBlank()) continue
                    scenes += SceneRule(
                        id = id,
                        pkg = o.optString("pkg", "").ifBlank { null },
                        all = o.stringList("all"),
                        any = o.stringList("any"),
                        direction = if (o.optString("direction") == "INCOME") {
                            Direction.INCOME
                        } else {
                            Direction.EXPENSE
                        },
                    )
                }
            }

            return RuleSet(
                version = json.optInt("version", 1),
                stripWords = text?.stringList("strip").orEmpty(),
                amountPatterns = amount?.stringList("patterns").orEmpty().map { Regex(it) },
                amountContextBoost = amount?.stringList("contextBoost").orEmpty(),
                amountIgnoreNear = amount?.stringList("ignoreNear").orEmpty(),
                expenseWords = direction?.stringList("expense").orEmpty(),
                incomeWords = direction?.stringList("income").orEmpty(),
                refundWords = direction?.stringList("refund").orEmpty(),
                scenes = scenes,
                merchantTemplates = merchant?.stringList("templates").orEmpty().map { Regex(it) },
                categoryKeywords = json.stringMap("categoryKeywords"),
                accountKeywords = json.stringMap("accountKeywords"),
            )
        }

        private fun JSONObject.stringList(key: String): List<String> {
            val arr = optJSONArray(key) ?: return emptyList()
            val out = ArrayList<String>(arr.length())
            for (i in 0 until arr.length()) {
                val s = arr.optString(i, "")
                if (s.isNotEmpty()) out += s
            }
            return out
        }

        private fun JSONObject.stringMap(key: String): Map<String, List<String>> {
            val obj = optJSONObject(key) ?: return emptyMap()
            val out = LinkedHashMap<String, List<String>>()
            val it = obj.keys()
            while (it.hasNext()) {
                val k = it.next()
                val arr = obj.optJSONArray(k) ?: continue
                val values = ArrayList<String>(arr.length())
                for (i in 0 until arr.length()) {
                    val s = arr.optString(i, "")
                    if (s.isNotEmpty()) values += s
                }
                if (values.isNotEmpty()) out[k] = values
            }
            return out
        }
    }
}
