package com.tiegongji88.auto.parse

import com.tiegongji88.data.model.TxnKind
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 真实截图闸门测试：读 research/ocr_out 下的 JSON（PP-OCRv4 已跑好的行+坐标+置信度）
 * 与 annotations.json（人工标注），对每张图跑新解析管线，逐单核对硬字段。
 *
 * 口径：
 * - 金额错 0 容忍：任何一单金额错 → 直接 FAIL
 * - noiseMustNotBeAmount 里的分值绝不能出现在任何草稿金额中
 *   （例外：该值同时是某单的标注金额——如列表页收入 5000 与页头汇总 50.00 同值，
 *    此时只要求它不出现在「非该单」的草稿里）
 * - negative 图出单数 = 0；feed/list 图拆单数 = 标注数
 * - 日期 null 的标注允许解析器兜底（不核对日期）
 * - 硬字段（金额/方向/日期）准确率 ≥95% 才 PASS（约 17 单允许错 ≤1 单，但金额错除外）
 */
class RealScreenshotGateTest {

    private fun resource(name: String): String =
        javaClass.classLoader!!.getResourceAsStream("research/$name")!!
            .bufferedReader(Charsets.UTF_8).use { it.readText() }

    private fun loadLines(image: String): List<OcrLine> {
        val fileName = image.removeSuffix(".png") + ".json"
        val root = JSONObject(resource(fileName))
        val arr = root.getJSONArray("lines")
        return (0 until arr.length()).map { i ->
            val l = arr.getJSONObject(i)
            val box = l.getJSONArray("box")
            val flat = mutableListOf<Float>()
            for (p in 0 until box.length()) {
                val pt = box.getJSONArray(p)
                flat.add(pt.getDouble(0).toFloat())
                flat.add(pt.getDouble(1).toFloat())
            }
            OcrLine(l.getString("text"), l.getDouble("score").toFloat(), flat)
        }
    }

    private data class Expected(
        val merchant: String,
        val amountCents: Long,
        val kind: TxnKind,
        val date: String?,
    )

    private data class CaseResult(
        val image: String,
        val expected: List<Expected>,
        val actual: List<ParsedDraft>,
        val fieldErrors: List<String>,
        val amountErrors: List<String>,
        val noiseErrors: List<String>,
        val countError: String?,
    )

    /** 上下文年用标注年份（截图都是 2026-12 拍的），与 App 里 Year.now() 同语义。 */
    private val contextYear = 2026

    private fun runCase(case: JSONObject): CaseResult {
        val image = case.getString("image")
        val lines = loadLines(image)
        val drafts = ScreenshotPipeline.parse(lines, contextYear)

        val orders = case.optJSONArray("orders") ?: JSONArray()
        val expected = (0 until orders.length()).map { i ->
            val o = orders.getJSONObject(i)
            Expected(
                merchant = o.optString("merchant", ""),
                amountCents = o.getLong("amountCents"),
                kind = if (o.getString("kind") == "income") TxnKind.INCOME else TxnKind.EXPENSE,
                date = if (o.isNull("date")) null else o.getString("date"),
            )
        }

        val fieldErrors = mutableListOf<String>()
        val amountErrors = mutableListOf<String>()
        val noiseErrors = mutableListOf<String>()

        // 逐单配对：按金额+方向找（金额是硬字段，配不上就是金额错）
        val remaining = drafts.toMutableList()
        for (exp in expected) {
            val hit = remaining.firstOrNull { it.amountCents == exp.amountCents && it.kind == exp.kind }
            if (hit == null) {
                val sameAmount = remaining.firstOrNull { it.amountCents == exp.amountCents }
                if (sameAmount != null) {
                    fieldErrors.add("$image 商户${exp.merchant} 方向错：期望${exp.kind} 实际${sameAmount.kind}")
                    remaining.remove(sameAmount)
                } else {
                    amountErrors.add("$image 商户${exp.merchant} 金额错/缺：期望${exp.amountCents} 实际候选=${drafts.map { it.amountCents }}")
                }
                continue
            }
            remaining.remove(hit)
            if (exp.date != null && hit.dateIso != exp.date) {
                fieldErrors.add("$image 商户${exp.merchant} 日期错：期望${exp.date} 实际${hit.dateIso}")
            }
        }
        // 多出来的单：金额不在标注里 → 金额错（噪音成单）
        for (extra in remaining) {
            amountErrors.add("$image 多出账单：${extra.merchant} ${extra.amountCents} ${extra.kind}")
        }

        // 拆单数
        val countError = if (drafts.size != expected.size) {
            "$image 拆单数错：期望${expected.size} 实际${drafts.size}"
        } else null

        // 噪音分值检查（同值标注单豁免）
        val noise = case.optJSONArray("noiseMustNotBeAmount")
        if (noise != null) {
            val legitAmounts = expected.map { it.amountCents }.toSet()
            for (i in 0 until noise.length()) {
                val n = noise.getLong(i)
                val bad = drafts.filter { it.amountCents == n }
                if (n in legitAmounts) {
                    // 同值合法单存在：只允许多出「该值合法单数」条
                    val legitCount = expected.count { it.amountCents == n }
                    if (bad.size > legitCount) {
                        noiseErrors.add("$image 噪音分值 $n 出现 ${bad.size} 次（合法 $legitCount 次）")
                    }
                } else if (bad.isNotEmpty()) {
                    noiseErrors.add("$image 噪音分值 $n 被当成金额：${bad.map { it.merchant }}")
                }
            }
        }

        return CaseResult(image, expected, drafts, fieldErrors, amountErrors, noiseErrors, countError)
    }

    @Test
    fun `真实截图闸门——金额零容忍且硬字段准确率不低于95`() {
        val annotations = JSONObject(resource("annotations.json"))
        val cases = annotations.getJSONArray("cases")
        val results = (0 until cases.length()).map { runCase(cases.getJSONObject(it)) }

        // 逐图结果表（测试输出里可见）
        println("==== 真实截图闸门逐图结果 ====")
        var totalOrders = 0
        var fieldErrorCount = 0
        for (r in results) {
            totalOrders += r.expected.size
            fieldErrorCount += r.fieldErrors.size
            val status = if (r.amountErrors.isEmpty() && r.noiseErrors.isEmpty() && r.countError == null && r.fieldErrors.isEmpty()) "PASS" else "FAIL"
            println(
                "${r.image}: 期望${r.expected.size}单 实际${r.actual.size}单 [$status]" +
                    if (r.fieldErrors.isNotEmpty()) " 字段错:${r.fieldErrors}" else "",
            )
            r.amountErrors.forEach { println("  金额错: $it") }
            r.noiseErrors.forEach { println("  噪音错: $it") }
            r.countError?.let { println("  $it") }
        }

        // negative 图必须 0 单
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            if (c.optBoolean("negative", false)) {
                val r = results[i]
                assertEquals("negative 图 ${r.image} 不应出单", 0, r.actual.size)
            }
        }

        // 金额错 0 容忍
        val allAmountErrors = results.flatMap { it.amountErrors }
        assertTrue("金额错直接 FAIL：\n${allAmountErrors.joinToString("\n")}", allAmountErrors.isEmpty())
        // 噪音分值 0 容忍
        val allNoiseErrors = results.flatMap { it.noiseErrors }
        assertTrue("噪音分值被当金额：\n${allNoiseErrors.joinToString("\n")}", allNoiseErrors.isEmpty())
        // 拆单数必须等于标注数
        val countErrors = results.mapNotNull { it.countError }
        assertTrue("拆单数错：\n${countErrors.joinToString("\n")}", countErrors.isEmpty())

        // 硬字段准确率 ≥95%（金额/拆单已零容忍，这里主要是日期/方向）
        val accuracy = if (totalOrders == 0) 1.0 else 1.0 - fieldErrorCount.toDouble() / totalOrders
        println("硬字段准确率: ${"%.1f".format(accuracy * 100)}% ($totalOrders 单, $fieldErrorCount 处字段错)")
        assertTrue("硬字段准确率 $accuracy < 95%", accuracy >= 0.95)
    }

    @Test
    fun `微信支付消息feed一屏拆三单`() {
        val drafts = ScreenshotPipeline.parse(loadLines("01_wechat_paymsg_feed_multi.png"), contextYear)
        assertEquals(3, drafts.size)
        assertEquals(listOf(1938L, 1685L, 4070L), drafts.map { it.amountCents })
        assertEquals(listOf("示例生活超市1", "示例零食量贩", "示例生活超市1"), drafts.map { it.merchant })
        assertEquals(listOf("2026-12-12", "2026-12-12", "2026-12-10"), drafts.map { it.dateIso })
        assertTrue(drafts.all { it.kind == TxnKind.EXPENSE })
    }

    @Test
    fun `feed带统计条拆两单且星期时间兜底`() {
        val drafts = ScreenshotPipeline.parse(loadLines("03_wechat_paymsg_feed_stats.png"), contextYear)
        assertEquals(2, drafts.size)
        assertEquals(499L, drafts[0].amountCents)
        assertEquals("示例电子商户", drafts[0].merchant)
        // 「星期二晚上8:32」无绝对日期 → null 兜底
        assertEquals(null, drafts[0].dateIso)
        assertEquals(1938L, drafts[1].amountCents)
        assertEquals("2026-12-12", drafts[1].dateIso)
    }

    @Test
    fun `支付宝详情页取实付不取原价`() {
        val drafts = ScreenshotPipeline.parse(loadLines("02_alipay_bill_detail_c.png"), contextYear)
        assertEquals(1, drafts.size)
        assertEquals(499L, drafts[0].amountCents) // -4.99 实付，不是订单金额 5.00
        assertEquals("示例电子商户", drafts[0].merchant)
        assertEquals("2026-12-15", drafts[0].dateIso)
        assertEquals(TxnKind.EXPENSE, drafts[0].kind)
    }

    @Test
    fun `微信详情页顺丰负数金额`() {
        val drafts = ScreenshotPipeline.parse(loadLines("07_wechat_bill_detail_sf.png"), contextYear)
        assertEquals(1, drafts.size)
        assertEquals(1300L, drafts[0].amountCents)
        assertEquals("顺丰速运", drafts[0].merchant)
        assertEquals("2026-12-12", drafts[0].dateIso)
    }

    @Test
    fun `账单列表一屏八单含收入`() {
        val drafts = ScreenshotPipeline.parse(loadLines("06_wechat_bill_list_month.png"), contextYear)
        assertEquals(8, drafts.size)
        assertEquals(
            listOf(1300L, 5000L, 500L, 2400L, 10000L, 1298L, 4135L, 14000L),
            drafts.map { it.amountCents },
        )
        assertEquals(TxnKind.INCOME, drafts[1].kind) // +50.00 红包
        assertEquals("微信红包-来自示例好友", drafts[1].merchant)
        assertEquals("2026-12-11", drafts[1].dateIso)
        assertTrue(drafts.filterIndexed { i, _ -> i != 1 }.all { it.kind == TxnKind.EXPENSE })
        // 页头汇总 362.33 不能成单
        assertTrue(drafts.none { it.amountCents == 36233L })
    }

    @Test
    fun `示例医保服务消息不出单`() {
        val drafts = ScreenshotPipeline.parse(loadLines("05_wechat_svcmsg_medins_negative.png"), contextYear)
        assertEquals(0, drafts.size)
    }

    @Test
    fun `缩放到1600后详情页仍解析正确——真机Bitmap缩放回归`() {
        // App 里截图按最长边 1600 缩放（真机 1080x2400 → 720x1600），
        // 行高阈值必须相对化，否则详情页路由失效（真机冒烟发现的 bug）
        for (name in listOf(
            "02_alipay_bill_detail_c.png",
            "04_alipay_bill_detail_b.png",
            "07_wechat_bill_detail_sf.png",
            "08_wechat_bill_detail_a.png",
        )) {
            val scaled = loadLines(name).map { l ->
                l.copy(box = l.box.map { it * (1600f / 2400f) })
            }
            val drafts = ScreenshotPipeline.parse(scaled, contextYear)
            assertEquals("$name 缩放后应出 1 单", 1, drafts.size)
        }
        // feed 与列表页缩放后同样要稳
        assertEquals(3, ScreenshotPipeline.parse(
            loadLines("01_wechat_paymsg_feed_multi.png").map { l -> l.copy(box = l.box.map { it * (1600f / 2400f) }) },
            contextYear,
        ).size)
        assertEquals(8, ScreenshotPipeline.parse(
            loadLines("06_wechat_bill_list_month.png").map { l -> l.copy(box = l.box.map { it * (1600f / 2400f) }) },
            contextYear,
        ).size)
    }
}