package com.tiegongji88.auto.parse

import com.tiegongji88.data.model.TxnKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 规则快路径测试（移植口径改造：拿不准不降级 LLM，出待填草稿）。
 */
class RulesFastPathTest {

    private fun line(text: String, y: Int, x: Int = 70, score: Float = 0.99f) = OcrLine(
        text = text, score = score,
        box = listOf(
            x.toFloat(), y.toFloat(), (x + 200).toFloat(), y.toFloat(),
            (x + 200).toFloat(), (y + 40).toFloat(), x.toFloat(), (y + 40).toFloat(),
        ),
    )

    @Test
    fun `强锚实付行直接出草稿`() {
        val block = listOf(
            line("老王川菜馆", 0),
            line("实付款 ¥51.60", 100),
            line("完成", 200),
        )
        val d = RulesFastPath.tryBuild(block, 2026)
        assertEquals(5160L, d.amountCents)
        assertFalse(d.needsReview)
        assertEquals(TxnKind.EXPENSE, d.kind)
    }

    @Test
    fun `唯一候选无强锚也出草稿`() {
        val block = listOf(line("格瑞思", 0), line("¥51.60", 100))
        val d = RulesFastPath.tryBuild(block, 2026)
        assertEquals(5160L, d.amountCents)
    }

    @Test
    fun `多候选打架时金额待填且needsReview`() {
        // 「付款金额15.5」与「实付款28」分差不足 → 不猜金额
        val block = listOf(
            line("付款金额15.5", 0),
            line("实付款28", 100),
        )
        val d = RulesFastPath.tryBuild(block, 2026)
        assertNull(d.amountCents)
        assertTrue(d.needsReview)
    }

    @Test
    fun `无金额候选出待填草稿不丢弃`() {
        val block = listOf(line("微信支付", 0), line("支付成功", 100), line("完成", 200))
        val d = RulesFastPath.tryBuild(block, 2026)
        assertNull(d.amountCents)
        assertTrue(d.needsReview)
    }

    @Test
    fun `品牌字典命中回填类别`() {
        val block = listOf(line("蜜雪冰城(光福店)", 0), line("实付款￥8.00", 100))
        val d = RulesFastPath.tryBuild(block, 2026)
        assertEquals("餐饮", d.suggestedCategoryName)
        assertEquals("蜜雪冰城", d.merchant)
    }

    @Test
    fun `商户覆盖优先于字典`() {
        val block = listOf(line("蜜雪冰城", 0), line("实付款￥8.00", 100))
        val d = RulesFastPath.tryBuild(block, 2026, merchantOverride = "页面结构认出的店")
        assertEquals("页面结构认出的店", d.merchant)
    }

    @Test
    fun `日期锚定唯一时带日期`() {
        val block = listOf(
            line("支付时间", 0),
            line("2026-09-17 20:08:46", 40),
            line("实付款￥39.5", 100),
        )
        val d = RulesFastPath.tryBuild(block, 2026)
        assertEquals("2026-09-17", d.dateIso)
        assertEquals(3950L, d.amountCents)
    }

    @Test
    fun `中文缺年日期用上下文年兜底`() {
        assertEquals("2026-12-12 16:01:00", OcrPostProcessor.normalizeDate("12月12日下午4:01", 2026))
        assertEquals("2026-12-10 16:33:00", OcrPostProcessor.normalizeDate("12月10日下午4:33", 2026))
        assertEquals("2026-12-12 15:40:00", OcrPostProcessor.normalizeDate("12月12日15:40", 2026))
        // 无上下文年不乱猜
        assertNull(OcrPostProcessor.normalizeDate("12月12日下午4:01", null))
        // 星期形态没有绝对日期 → null（上层兜底）
        assertNull(OcrPostProcessor.normalizeDate("星期二晚上8:32", 2026))
    }

    @Test
    fun `金额锚定兜底强改无背书输出`() {
        val material = OcrPostProcessor.StructuredMaterial(
            blockText = "", normalizedDates = emptyList(),
            amounts = listOf(51.6), currencyAmounts = listOf(51.6),
        )
        val draft = Draft(amountPaid = 20.0, datePaid = "", category = "餐饮")
        val final = DraftNormalizer.finalize(draft, material)
        assertEquals(51.6, final.amountPaid, 0.0001)
    }
}