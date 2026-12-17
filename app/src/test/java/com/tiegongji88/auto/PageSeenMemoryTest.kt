package com.tiegongji88.auto

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PageSeenMemoryTest {

    @Test
    fun `首次指纹放行`() {
        val m = PageSeenMemory()
        assertTrue(m.markIfFresh("abc", 0))
    }

    @Test
    fun `TTL内同指纹拒绝`() {
        val m = PageSeenMemory()
        assertTrue(m.markIfFresh("abc", 0))
        assertFalse(m.markIfFresh("abc", 60_000))
        assertFalse(m.markIfFresh("abc", 29 * 60 * 1000))
    }

    @Test
    fun `过TTL后同指纹再放行`() {
        val m = PageSeenMemory()
        assertTrue(m.markIfFresh("abc", 0))
        assertTrue(m.markIfFresh("abc", 30 * 60 * 1000))
    }

    @Test
    fun `不同指纹互不影响`() {
        val m = PageSeenMemory()
        assertTrue(m.markIfFresh("abc", 0))
        assertTrue(m.markIfFresh("def", 0))
    }

    @Test
    fun `reset后重新放行`() {
        val m = PageSeenMemory()
        m.markIfFresh("abc", 0)
        m.reset()
        assertTrue(m.markIfFresh("abc", 1000))
    }
}

class WechatBlankDetectionTest {

    @Test
    fun `全空判为空白`() {
        assertTrue(PaymentPageRules.isBlankOrNavigationOnly(emptyList()))
        assertTrue(PaymentPageRules.isBlankOrNavigationOnly(listOf("  ", "")))
    }

    @Test
    fun `仅导航词判为空白`() {
        assertTrue(PaymentPageRules.isBlankOrNavigationOnly(listOf("返回", "关闭", "更多", "微信", "查看详情")))
    }

    @Test
    fun `有正文不算空白`() {
        assertFalse(PaymentPageRules.isBlankOrNavigationOnly(listOf("返回", "支付成功", "¥32.50")))
    }

    @Test
    fun `清洗按账单管理截断`() {
        val cleaned = PaymentPageRules.cleanLines(
            listOf("示例电子商户", "-4.99", "支付时间", "账单管理", "已解锁贴纸，去兑换好礼", "账单分类")
        )
        assertEquals(listOf("示例电子商户", "-4.99", "支付时间"), cleaned)
    }

    @Test
    fun `清洗去重去空保持顺序`() {
        val cleaned = PaymentPageRules.cleanLines(listOf("支付成功", "", "¥32.50", "支付成功", "  "))
        assertEquals(listOf("支付成功", "¥32.50"), cleaned)
    }
}