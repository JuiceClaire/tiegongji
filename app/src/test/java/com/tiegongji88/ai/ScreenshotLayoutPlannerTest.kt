package com.tiegongji88.ai

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenshotLayoutPlannerTest {

    private fun loadLines(name: String): List<AiOcrLine> {
        val text = javaClass.classLoader!!.getResourceAsStream("research/$name")!!
            .bufferedReader(Charsets.UTF_8)
            .use { it.readText() }
        val array = JSONObject(text).getJSONArray("lines")
        val out = ArrayList<AiOcrLine>()
        for (i in 0 until array.length()) {
            val item = array.getJSONObject(i)
            val box = item.getJSONArray("box")
            val flat = FloatArray(8)
            for (p in 0 until 4) {
                val point = box.getJSONArray(p)
                flat[p * 2] = point.getDouble(0).toFloat()
                flat[p * 2 + 1] = point.getDouble(1).toFloat()
            }
            out += AiOcrLine(
                id = i,
                text = item.getString("text"),
                score = item.optDouble("score", 1.0).toFloat(),
                left = flat[0],
                top = flat[1],
                right = flat[4],
                bottom = flat[5],
            )
        }
        return out
    }

    private fun unitTexts(name: String): List<List<String>> =
        ScreenshotLayoutPlanner.plan(loadLines(name)).map { block -> block.map { it.text } }

    @Test
    fun `支付消息三张卡片拆成三个视觉单元`() {
        val units = unitTexts("01_wechat_paymsg_feed_multi.json")
        assertEquals(3, units.size)
        assertTrue(units[0].any { it.contains("21.32") })
        assertTrue(units[1].any { it.contains("18.54") })
        assertTrue(units[2].any { it.contains("44.77") })
    }

    @Test
    fun `详情页实付块与订单金额块合并成一个单元`() {
        val units = unitTexts("02_alipay_bill_detail_c.json")
        assertEquals(1, units.size)
        assertTrue(units.single().any { it.contains("-5.49") })
        assertTrue(units.single().any { it.contains("5.50") })
    }

    @Test
    fun `统计汇总块不会进入候选单元`() {
        val units = unitTexts("03_wechat_paymsg_feed_stats.json")
        assertEquals(2, units.size)
        assertTrue(units.none { block -> block.any { it.contains("139.92") } })
    }

    @Test
    fun `八笔账单列表每行一个单元且汇总单独一块`() {
        val units = unitTexts("06_wechat_bill_list_month.json")
        assertEquals(9, units.size)
        assertTrue(units[0].any { it.contains("398.56") })
        val rows = units.drop(1)
        assertEquals(8, rows.size)
        assertTrue(rows.all { block -> block.any { it.contains("12月") } })
    }

    @Test
    fun `负样本不会产生候选单元`() {
        assertEquals(0, unitTexts("05_wechat_svcmsg_medins_negative.json").size)
    }
}
