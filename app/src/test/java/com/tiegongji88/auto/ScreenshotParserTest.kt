package com.tiegongji88.auto

import com.tiegongji88.data.model.PayApp
import com.tiegongji88.data.model.TxnKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenshotParserTest {

    @Test
    fun `微信支付截图`() {
        val lines = listOf("微信支付", "支付成功", "¥32.50", "商户全称 测试餐厅", "支付时间 2026-12-13 12:30")
        val r = ScreenshotParser.parse(lines)
        requireNotNull(r)
        assertEquals(TxnKind.EXPENSE, r.kind)
        assertEquals(3250L, r.amountCents)
        assertEquals("测试餐厅", r.merchant)
        assertEquals(PayApp.WECHAT, r.payApp)
        assertEquals("餐饮", r.suggestedCategoryName)
        assertTrue(r.confident)
    }

    @Test
    fun `支付宝账单详情截图`() {
        val lines = listOf("支付宝", "账单详情", "金额 ¥18.00", "收款方 便利店", "创建时间 2026-12-13")
        val r = ScreenshotParser.parse(lines)
        requireNotNull(r)
        assertEquals(1800L, r.amountCents)
        assertEquals(PayApp.ALIPAY, r.payApp)
        assertEquals("便利店", r.merchant)
    }

    @Test
    fun `美团外卖截图`() {
        val lines = listOf("美团外卖", "订单详情", "实付 ¥28.50", "支付成功")
        val r = ScreenshotParser.parse(lines)
        requireNotNull(r)
        assertEquals(2850L, r.amountCents)
        assertEquals(PayApp.MEITUAN_TAKEOUT, r.payApp)
    }

    @Test
    fun `抖音消费详情截图`() {
        val lines = listOf("抖音", "消费详情", "实付 ¥99.00", "订单号 123456")
        val r = ScreenshotParser.parse(lines)
        requireNotNull(r)
        assertEquals(9900L, r.amountCents)
        assertEquals(PayApp.DOUYIN, r.payApp)
        assertEquals("购物", r.suggestedCategoryName)
    }

    @Test
    fun `抖音极速版认得出来`() {
        val lines = listOf("抖音极速版", "账单详情", "实付 ¥19.90")
        val r = ScreenshotParser.parse(lines)
        requireNotNull(r)
        assertEquals(PayApp.DOUYIN_LITE, r.payApp)
    }

    @Test
    fun `收款截图是收入`() {
        val lines = listOf("微信支付", "收款到账", "¥100.00", "付款方 张三")
        val r = ScreenshotParser.parse(lines)
        requireNotNull(r)
        assertEquals(TxnKind.INCOME, r.kind)
        assertEquals(10000L, r.amountCents)
    }

    @Test
    fun `退款截图是收入`() {
        val lines = listOf("支付宝", "退款详情", "退款金额 ¥25.90", "退款到账")
        val r = ScreenshotParser.parse(lines)
        requireNotNull(r)
        assertEquals(TxnKind.INCOME, r.kind)
        assertEquals("退款", r.suggestedCategoryName)
    }

    @Test
    fun `转账截图不被收款方误导`() {
        val lines = listOf("支付宝", "转账成功", "¥200.00", "收款方 王五")
        val r = ScreenshotParser.parse(lines)
        requireNotNull(r)
        assertEquals(TxnKind.EXPENSE, r.kind)
        assertEquals(20000L, r.amountCents)
    }

    @Test
    fun `认不出App也能解析金额`() {
        val lines = listOf("某银行", "消费", "¥50.00")
        val r = ScreenshotParser.parse(lines)
        requireNotNull(r)
        assertEquals(5000L, r.amountCents)
        assertEquals(PayApp.UNKNOWN, r.payApp)
    }

    @Test
    fun `没金额时标记不确定`() {
        val lines = listOf("微信支付", "支付成功", "查看详情")
        val r = ScreenshotParser.parse(lines)
        requireNotNull(r)
        assertNull(r.amountCents)
        assertFalse(r.confident)
    }

    @Test
    fun `风景照返回null`() {
        assertNull(ScreenshotParser.parse(listOf("蓝天白云", "山水")))
    }

    @Test
    fun `空列表返回null`() {
        assertNull(ScreenshotParser.parse(emptyList()))
    }

    @Test
    fun `全空白返回null`() {
        assertNull(ScreenshotParser.parse(listOf("", "  ", "\n")))
    }

    @Test
    fun `聊天截图不当账单`() {
        assertNull(ScreenshotParser.parse(listOf("微信", "张三", "在吗", "吃了吗")))
    }

    @Test
    fun `千分位金额截图`() {
        val lines = listOf("支付宝", "转账成功", "¥1,234.56")
        val r = ScreenshotParser.parse(lines)
        requireNotNull(r)
        assertEquals(123456L, r.amountCents)
    }

    @Test
    fun `打车截图归交通`() {
        val lines = listOf("微信支付", "支付成功", "¥23.00", "商户全称 滴滴出行")
        val r = ScreenshotParser.parse(lines)
        requireNotNull(r)
        assertEquals("交通", r.suggestedCategoryName)
    }
}