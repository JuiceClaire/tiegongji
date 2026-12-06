package com.tiegongji.domain.parse

import com.tiegongji.domain.model.Direction
import com.tiegongji.domain.model.Source
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Golden Test：解析引擎的质量地基（技术方案 6.5）。
 * case 全部来自真机通知原文（脱敏），改 rules.json 必须保证这里全绿。
 */
class ParsePipelineGoldenTest {

    private val rules: RuleSet = loadRules()
    private val fixedTime = 1_770_000_000_000L

    private val emptyLookup = object : MerchantCategoryLookup {
        override fun lookup(merchant: String): MerchantCategoryHit? = null
    }

    @Test
    fun goldenCasesAllPass() {
        val cases = JSONArray(loadText("golden/cases.json"))
        val failures = ArrayList<String>()

        for (i in 0 until cases.length()) {
            val case = cases.getJSONObject(i)
            val id = case.getString("id")
            val pkg = case.optString("pkg").ifBlank { null }
            val text = case.getString("text")
            val expect = case.getJSONObject("expect")

            val result = ParsePipeline(rules, emptyLookup).parse(
                RawEvent(
                    source = Source.NOTIFICATION,
                    pkg = pkg,
                    title = null,
                    text = text,
                    postedAt = fixedTime,
                ),
            )

            val expectedReject = expect.optString("rejected", "")
            if (expectedReject.isNotEmpty()) {
                if (result !is ParseResult.Rejected || !result.reason.startsWith(expectedReject)) {
                    failures += "$id: 期望被拒($expectedReject)，实际=$result"
                }
                continue
            }

            if (result !is ParseResult.Drafted) {
                failures += "$id: 期望生成草稿，实际=$result"
                continue
            }

            val draft = result.draft
            if (expect.has("amountCents") && draft.amountCents != expect.getLong("amountCents")) {
                failures += "$id: 金额期望 ${expect.getLong("amountCents")} 实际 ${draft.amountCents}"
            }
            if (expect.has("direction")) {
                val expected = if (expect.getString("direction") == "INCOME") Direction.INCOME else Direction.EXPENSE
                if (draft.direction != expected) failures += "$id: 方向期望 $expected 实际 ${draft.direction}"
            }
            if (expect.has("scene") && draft.scene.id != expect.getString("scene")) {
                failures += "$id: 场景期望 ${expect.getString("scene")} 实际 ${draft.scene.id}"
            }
            if (expect.has("merchant")) {
                val expected = expect.optString("merchant", "")
                if (draft.merchant != expected) failures += "$id: 商户期望「$expected」实际「${draft.merchant}」"
            }
            if (expect.has("category")) {
                val expected = expect.optString("category", "")
                if (draft.category != expected) failures += "$id: 分类期望「$expected」实际「${draft.category}」"
            }
            if (expect.has("minConfidence")) {
                val min = expect.getDouble("minConfidence")
                if (draft.confidence < min) {
                    failures += "$id: 置信度期望 >= $min 实际 ${draft.confidence}"
                }
            }
        }

        assertTrue("Golden 用例失败：\n" + failures.joinToString("\n"), failures.isEmpty())
    }

    @Test
    fun rulesJsonLoadsAllSections() {
        assertTrue("金额规则为空", rules.amountPatterns.isNotEmpty())
        assertTrue("场景规则为空", rules.scenes.isNotEmpty())
        assertTrue("分类关键词为空", rules.categoryKeywords.isNotEmpty())
        assertTrue("商户模板为空", rules.merchantTemplates.isNotEmpty())
        // 场景顺序：微信红包规则必须在微信支付之前，否则红包会被当成普通支付
        val wxRpIndex = rules.scenes.indexOfFirst { it.id == "WX_RP_SEND" }
        val wxPayIndex = rules.scenes.indexOfFirst { it.id == "WX_PAY" }
        assertTrue("WX_RP_SEND 必须排在 WX_PAY 前面", wxRpIndex in 0 until wxPayIndex)
    }

    @Test
    fun sameTextDifferentMinuteProducesDifferentFingerprint() {
        val pipeline = ParsePipeline(rules, emptyLookup)
        val raw = RawEvent(Source.NOTIFICATION, "com.tencent.mm", null, "微信支付\n支付成功\n¥23.50\n星巴克", fixedTime)
        val later = raw.copy(postedAt = fixedTime + 60_000L)

        val first = pipeline.parse(raw) as ParseResult.Drafted
        val second = pipeline.parse(later) as ParseResult.Drafted
        assertTrue("不同分钟桶的指纹应不同", first.draft.fingerprint != second.draft.fingerprint)

        val again = pipeline.parse(raw) as ParseResult.Drafted
        assertTrue("同一输入指纹应稳定", again.draft.fingerprint == first.draft.fingerprint)
    }

    @Test
    fun userDictionaryBeatsKeywordMatch() {
        val userLookup = object : MerchantCategoryLookup {
            override fun lookup(merchant: String): MerchantCategoryHit? =
                if (merchant.contains("星巴克")) MerchantCategoryHit("请客", true) else null
        }
        val result = ParsePipeline(rules, userLookup).parse(
            RawEvent(Source.NOTIFICATION, "com.tencent.mm", null, "微信支付\n支付成功\n¥23.50\n星巴克", fixedTime),
        ) as ParseResult.Drafted
        assertTrue("用户词典应优先于关键词", result.draft.category == "请客")
    }

    private fun loadRules(): RuleSet = RuleSet.fromJson(JSONObject(loadText("rules/rules.json")))

    private fun loadText(path: String): String {
        val stream = javaClass.classLoader!!.getResourceAsStream(path)
            ?: error("测试资源缺失: $path")
        return stream.bufferedReader(Charsets.UTF_8).use { it.readText() }
    }
}
