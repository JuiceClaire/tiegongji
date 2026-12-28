package com.tiegongji88.ai

import com.tiegongji88.data.model.TxnKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AiResponseValidatorTest {
    private fun line(id: Int, text: String, top: Float = id * 30f) =
        AiOcrLine(id, text, 0.98f, 10f, top, 500f, top + 24f)

    @Test
    fun `金额候选只接受短金额行并保留正负号`() {
        assertTrue(AiResponseValidator.hasAmountCandidate("￥12.34"))
        assertTrue(AiResponseValidator.hasAmountCandidate("-0.32"))
        assertTrue(AiResponseValidator.hasAmountCandidate("+50.00"))
        assertFalse(AiResponseValidator.hasAmountCandidate("本月支出￥139.92，较上月降低>"))
        assertFalse(AiResponseValidator.hasAmountCandidate("到店支付立减券0.32"))
        assertFalse(AiResponseValidator.hasAmountCandidate("12月12日下午4:01"))
        val plus = AiResponseValidator.amountTokens("+50.00").single()
        assertEquals(5000L, plus.signedCents)
        assertTrue(plus.hasSign)
        val minus = AiResponseValidator.amountTokens("-13.00").single()
        assertEquals(-1300L, minus.signedCents)
        assertTrue(minus.hasSign)
    }

    @Test
    fun `模型漏掉店名末尾 1 时能还原 OCR 完整行`() {
        val block = listOf(
            line(0, "示例生活超市1"),
            line(1, "12月12日下午4:01"),
            line(2, "付款成功"),
            line(3, "￥12.34"),
            line(4, "付款方式"),
            line(5, "示例银行储蓄卡(0000)"),
            line(6, "抵扣金额"),
            line(7, "到店支付立减券0.32"),
            line(8, "你有0.72元支付红包待领取"),
        )
        val raw = """{"amount":"-12.34","merchant":"示例生活超市","date":"2026-12-19","kind":"expense"}"""
        val result = AiResponseValidator.parseBlock(raw, block, 2026)
        assertNotNull(result)
        assertEquals(1234L, result!!.amountCents)
        assertEquals("示例生活超市1", result.merchant)
        assertEquals("2026-12-12", result.dateIso)
        assertEquals(TxnKind.EXPENSE, result.kind)
        assertEquals(3, result.amountLineId)
        assertEquals(0, result.merchantLineId)
    }

    @Test
    fun `列表行正号收入会覆盖模型误判的方向并还原完整商户`() {
        val block = listOf(
            line(0, "示例红包-来自好友"),
            line(1, "+50.00"),
            line(2, "12月18日17:31"),
        )
        val raw = """{"amount":"50.00","merchant":"示例红包","date":"2026-12-18","kind":"expense"}"""
        val result = AiResponseValidator.parseBlock(raw, block, 2026)!!
        assertEquals(5000L, result.amountCents)
        assertEquals("示例红包-来自好友", result.merchant)
        assertEquals(TxnKind.INCOME, result.kind)
        assertEquals("2026-12-18", result.dateIso)
    }

    @Test
    fun `多行候选时取最长的完整商户行`() {
        val block = listOf(
            line(0, "示例影城示例广场店"),
            line(1, "-100.00"),
            line(2, "示例影城"),
            line(3, "12月16日17:26"),
        )
        val raw = """{"amount":"-100.00","merchant":"示例影城","date":"2026-12-16","kind":"expense"}"""
        val result = AiResponseValidator.parseBlock(raw, block, 2026)!!
        assertEquals("示例影城示例广场店", result.merchant)
    }

    @Test
    fun `统计长句和示例幻觉不会被当成订单`() {
        val statsBlock = listOf(
            line(0, "12月统计支出"),
            line(1, "本月支出￥139.92，较上月降低>"),
        )
        val statsRaw = """{"amount":"-139.92","merchant":"12月统计支出","date":"2026-12-01","kind":"expense"}"""
        assertNull(AiResponseValidator.parseBlock(statsRaw, statsBlock, 2026))

        val onlyAmount = listOf(line(0, "￥12.34"))
        val hallucinated = """{"amount":"12.34","merchant":"某超市","date":"2026-01-02","kind":"expense"}"""
        assertNull(AiResponseValidator.parseBlock(hallucinated, onlyAmount, 2026))
    }

    @Test
    fun `日期缺失时保留金额商户并标记待核对`() {
        val block = listOf(
            line(0, "示例生活超市1"),
            line(1, "-12.34"),
            line(2, "交易成功"),
        )
        val raw = """{"amount":"-12.34","merchant":"示例生活超市1","date":"2026","kind":"expense"}"""
        val result = AiResponseValidator.parseBlock(raw, block, 2026)!!
        assertNull(result.dateIso)
        assertTrue("date_missing" in result.reviewReasons)
    }

    @Test
    fun `全页唯一日期只在整个页面只有一个日期时兜底`() {
        val lines = listOf(
            line(0, "半夜12:04"),
            line(1, "支付时间"),
            line(2, "2026-12-19 16:00:59"),
        )
        assertEquals("2026-12-19", AiResponseValidator.uniqueDate(lines, 2026))

        val multiple = lines + line(3, "12月13日10:00")
        assertNull(AiResponseValidator.uniqueDate(multiple, 2026))
    }

    @Test
    fun `全称只接受标签附近上下文里真实存在的 OCR 文本`() {
        val context = listOf(
            line(0, "收款方全称"),
            line(1, "示例市示例食品超市"),
            line(2, "更多"),
        )
        assertEquals(
            "示例市示例食品超市",
            AiResponseValidator.parseLegal("""{"legalMerchant":"示例市示例食品超市"}""", context),
        )
        assertNull(AiResponseValidator.parseLegal("""{"legalMerchant":"收款方全称"}""", context))
        assertNull(AiResponseValidator.parseLegal("""{"legalMerchant":""}""", context))

        val sameLine = listOf(line(0, "商户全称：示例速运有限公司"))
        assertEquals(
            "示例速运有限公司",
            AiResponseValidator.parseLegal("""{"legalMerchant":"示例速运有限公司"}""", sameLine),
        )
    }

    @Test(expected = AiParseException::class)
    fun `顶层坏 JSON 抛解析异常`() {
        AiResponseValidator.parseBlock("not json", listOf(line(0, "￥12.34")), 2026)
    }
}
