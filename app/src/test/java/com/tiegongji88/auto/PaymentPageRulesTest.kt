package com.tiegongji88.auto

import com.tiegongji88.data.model.PayApp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PaymentPageRulesTest {

    private fun page(
        pkg: String,
        lines: List<String>,
        cls: String? = null,
    ) = PageContext(pkg, cls, PaymentPageRules.cleanLines(lines))

    private val wechat = PayApp.WECHAT.packageName
    private val alipay = PayApp.ALIPAY.packageName
    private val meituan = PayApp.MEITUAN.packageName
    private val douyin = PayApp.DOUYIN.packageName

    // ---------- 该认出来的 ----------

    @Test
    fun `微信支付成功页`() {
        val p = page(wechat, listOf("支付成功", "¥32.50", "商户全称 测试餐厅", "完成"))
        assertNotNull(PaymentPageRules.match(p))
    }

    @Test
    fun `微信支付按类名认`() {
        val p = page(
            wechat,
            listOf("¥12.00", "付款方式 零钱"),
            cls = "com.tencent.mm.plugin.remittance.ui.RemittanceUI",
        )
        assertNotNull(PaymentPageRules.match(p))
    }

    @Test
    fun `微信红包页`() {
        val p = page(wechat, listOf("张三的红包", "¥8.88", "已存入零钱"))
        val rule = PaymentPageRules.match(p)
        assertNotNull(rule)
        assertEquals("wechat_red_packet", rule!!.id)
    }

    @Test
    fun `微信收款详情`() {
        val p = page(wechat, listOf("收款详情", "¥100.00", "当前状态 已收钱"))
        val rule = PaymentPageRules.match(p)
        assertNotNull(rule)
        assertEquals("wechat_receipt", rule!!.id)
    }

    @Test
    fun `支付宝支付成功页`() {
        val p = page(alipay, listOf("支付成功", "¥18.00", "付款方式 余额宝", "完成"))
        assertNotNull(PaymentPageRules.match(p))
    }

    @Test
    fun `支付宝账单详情`() {
        val p = page(alipay, listOf("账单详情", "金额 ¥32.50", "收款方 测试餐厅"))
        assertNotNull(PaymentPageRules.match(p))
    }

    @Test
    fun `支付宝转账成功`() {
        val p = page(alipay, listOf("转账成功", "¥200.00", "收款方 王五"))
        assertNotNull(PaymentPageRules.match(p))
    }

    @Test
    fun `美团支付成功`() {
        val p = page(meituan, listOf("支付成功", "实付 ¥45.60", "查看订单"))
        assertNotNull(PaymentPageRules.match(p))
    }

    @Test
    fun `抖音购买成功`() {
        val p = page(douyin, listOf("购买成功", "¥99.00", "完成", "查看订单"))
        assertNotNull(PaymentPageRules.match(p))
    }

    @Test
    fun `抖音账单详情`() {
        val p = page(douyin, listOf("账单详情", "实付 ¥19.90", "订单号 123"))
        assertNotNull(PaymentPageRules.match(p))
    }

    // ---------- 该排除的 ----------

    @Test
    fun `微信首页不认`() {
        val p = page(wechat, listOf("浮窗", "搜索", "微信", "通讯录"))
        assertNull(PaymentPageRules.match(p))
    }

    @Test
    fun `微信零钱明细列表不认`() {
        val p = page(wechat, listOf("全部明细", "零钱通明细", "¥100.00", "¥50.00"))
        assertNull(PaymentPageRules.match(p))
    }

    @Test
    fun `支付宝首页不认`() {
        val p = page(alipay, listOf("扫一扫", "收付款", "出行", "卡包"))
        assertNull(PaymentPageRules.match(p))
    }

    @Test
    fun `美团交易记录列表不认`() {
        val p = page(meituan, listOf("交易记录", "筛选", "选择月份", "¥45.60", "¥28.00"))
        assertNull(PaymentPageRules.match(p))
    }

    @Test
    fun `抖音交易记录列表不认`() {
        val p = page(douyin, listOf("交易记录", "筛选", "支出¥99.00", "支出¥19.90"))
        assertNull(PaymentPageRules.match(p))
    }

    @Test
    fun `名单外App不认`() {
        val p = page("com.taobao.taobao", listOf("支付成功", "¥99.00", "完成"))
        assertNull(PaymentPageRules.match(p))
    }

    @Test
    fun `内容太少不认`() {
        val p = page(wechat, listOf("支付成功"))
        assertNull(PaymentPageRules.match(p))
    }

    @Test
    fun `微信群收款不当个人收款`() {
        val p = page(wechat, listOf("收款详情", "群收款", "¥100.00"))
        assertNull(PaymentPageRules.match(p))
    }

    // ---------- 文字清洗 ----------

    @Test
    fun `导航词保留在内容里但在指纹里排除`() {
        // "完成"是判断支付成功页的证据，必须留在 lines 里
        val cleaned = PaymentPageRules.cleanLines(listOf("返回", "支付成功", "完成", "¥32.50", "更多"))
        assertEquals(listOf("返回", "支付成功", "完成", "¥32.50", "更多"), cleaned)
        // 算指纹时才剔掉导航词
        assertEquals(
            listOf("支付成功", "¥32.50"),
            PaymentPageRules.contentForFingerprint(cleaned),
        )
    }

    @Test
    fun `去重保序`() {
        val cleaned = PaymentPageRules.cleanLines(listOf("¥32.50", "商户", "¥32.50", "餐厅"))
        assertEquals(listOf("¥32.50", "商户", "餐厅"), cleaned)
    }

    @Test
    fun `去掉空白`() {
        val cleaned = PaymentPageRules.cleanLines(listOf("", "  ", "支付成功", "\n"))
        assertEquals(listOf("支付成功"), cleaned)
    }

    @Test
    fun `超长文字丢掉`() {
        val long = "x".repeat(200)
        val cleaned = PaymentPageRules.cleanLines(listOf(long, "支付成功"))
        assertEquals(listOf("支付成功"), cleaned)
    }

    // ---------- 包名过滤 ----------

    @Test
    fun `四个App都在名单里`() {
        assertTrue(PaymentPageRules.isWatched(wechat))
        assertTrue(PaymentPageRules.isWatched(alipay))
        assertTrue(PaymentPageRules.isWatched(meituan))
        assertTrue(PaymentPageRules.isWatched(douyin))
        assertTrue(PaymentPageRules.isWatched(PayApp.MEITUAN_TAKEOUT.packageName))
        assertTrue(PaymentPageRules.isWatched(PayApp.DOUYIN_LITE.packageName))
    }

    @Test
    fun `别的App不在名单`() {
        assertFalse(PaymentPageRules.isWatched("com.taobao.taobao"))
        assertFalse(PaymentPageRules.isWatched("com.android.settings"))
        assertFalse(PaymentPageRules.isWatched(null))
        assertFalse(PaymentPageRules.isWatched(""))
    }

    // ---------- 端到端：页面文字 → 账单 ----------

    @Test
    fun `微信支付页能解析出金额和商家`() {
        val p = page(wechat, listOf("支付成功", "¥32.50", "商户全称 测试餐厅", "完成"))
        assertNotNull(PaymentPageRules.match(p))
        val text = p.lines.joinToString("\n")
        assertEquals(3250L, BillParser.extractAmount(text))
        assertEquals("测试餐厅", BillParser.extractMerchant(text))
    }

    @Test
    fun `美团支付页能解析出金额`() {
        val p = page(meituan, listOf("支付成功", "实付 ¥45.60", "查看订单"))
        assertNotNull(PaymentPageRules.match(p))
        assertEquals(4560L, BillParser.extractAmount(p.lines.joinToString("\n")))
    }
}