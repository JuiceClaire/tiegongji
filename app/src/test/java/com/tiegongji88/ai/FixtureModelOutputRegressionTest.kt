package com.tiegongji88.ai

import com.tiegongji88.data.model.TxnKind
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 真实截图回归闸门（离线回放版）：
 * OCR JSON 和 Qwen3.5-0.8B 在桌面 LiteRT-LM 0.21.0 的真实原始输出都固定在 test resources，
 * 每次 JVM 单测都会重跑 Android 端同一套分块 + 证据校验逻辑，防止“测试通过但解析退化”。
 */
class FixtureModelOutputRegressionTest {

    private fun readResource(name: String): String =
        javaClass.classLoader!!.getResourceAsStream("research/$name")!!
            .bufferedReader(Charsets.UTF_8)
            .use { it.readText() }

    private fun loadLines(name: String): List<AiOcrLine> {
        val array = JSONObject(readResource(name)).getJSONArray("lines")
        val out = ArrayList<AiOcrLine>()
        for (i in 0 until array.length()) {
            val item = array.getJSONObject(i)
            val box = item.getJSONArray("box")
            val pts = Array(4) { p -> box.getJSONArray(p).let { it.getDouble(0).toFloat() to it.getDouble(1).toFloat() } }
            out += AiOcrLine(
                id = i,
                text = item.getString("text").trim(),
                score = item.optDouble("score", 1.0).toFloat(),
                left = pts[0].first,
                top = pts[0].second,
                right = pts[2].first,
                bottom = pts[2].second,
            )
        }
        return out
    }

    @Test
    fun `八张真实截图按人工标注做到金额零错误且订单数一致`() {
        val annotations = JSONObject(readResource("annotations.json")).getJSONArray("cases")
        val outputs = JSONObject(readResource("qwen35_model_outputs_2026-12-28.json")).getJSONObject("cases")

        for (i in 0 until annotations.length()) {
            val case = annotations.getJSONObject(i)
            val image = case.getString("image")
            val ocrName = image.removeSuffix(".png") + ".json"
            val lines = loadLines(ocrName)
            val units = ScreenshotLayoutPlanner.plan(lines)
            val unitOutputs = outputs.getJSONObject(ocrName).getJSONArray("unitOutputs")
            assertEquals("$image 分块数", unitOutputs.length(), units.size)

            val parsed = ArrayList<AiResponseValidator.BlockExtraction>()
            for (u in units.indices) {
                val raw = unitOutputs.getJSONObject(u).getString("raw")
                AiResponseValidator.parseBlock(raw, units[u], 2026)?.let { parsed += it }
            }
            if (parsed.size == 1 && parsed[0].dateIso == null) {
                val fullDate = AiResponseValidator.uniqueDate(lines, 2026)
                if (fullDate != null) parsed[0] = parsed[0].copy(dateIso = fullDate)
            }

            val expected = case.getJSONArray("orders")
            assertEquals("$image 订单数", expected.length(), parsed.size)
            for (j in 0 until expected.length()) {
                val e = expected.getJSONObject(j)
                val amount = e.getLong("amountCents")
                val merchant = e.getString("merchant")
                val kind = when (e.getString("kind")) {
                    "income" -> TxnKind.INCOME
                    else -> TxnKind.EXPENSE
                }
                val hit = parsed.firstOrNull {
                    it.amountCents == amount && it.merchant == merchant && it.kind == kind
                }
                assertNotNull("$image 第${j + 1}单找不到：$amount $merchant $kind，实际=$parsed", hit)
                if (e.isNull("date")) {
                    assertNull("$image 第${j + 1}单不应补造日期", hit!!.dateIso)
                } else {
                    assertEquals("$image 第${j + 1}单日期", e.getString("date"), hit!!.dateIso)
                }
                assertTrue(hit!!.amountCents in 1..100_000_000L)
            }
        }
    }
}
