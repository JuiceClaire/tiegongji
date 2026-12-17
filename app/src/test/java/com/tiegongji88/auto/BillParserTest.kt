package com.tiegongji88.auto

import com.tiegongji88.data.model.PayApp
import com.tiegongji88.data.model.TxnKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BillParserTest {

    private val wechat = PayApp.WECHAT.packageName
    private val alipay = PayApp.ALIPAY.packageName
    private val meituan = PayApp.MEITUAN.packageName
    private val douyin = PayApp.DOUYIN.packageName

    // ---------- 微信支付 ----------

    @Test
    fun `微信支付成功通知`() {
        val bill = BillParser.parseNotification(wechat, "微信支付", "支付成功 ¥32.50\n商户全称 测试餐厅")
        requireNotNull(bill)
        assertEquals(TxnKind.EXPENSE, bill.kind)
        assertEquals(3250L, bill.amountCents)
        assertEquals("测试餐厅", bill.merchant)
        assertEquals("餐饮", bill.suggestedCategoryName)
        assertTrue(bill.confident)
    }

    @Test
    fun `微信收款到账`() {
        val bill = BillParser.parseNotification(wechat, "微信收款助手", "收款到账 ¥100.00\n付款方 张三")
        requireNotNull(bill)
        assertEquals(TxnKind.INCOME, bill.kind)
        assertEquals(10000L, bill.amountCents)
    }

    @Test
    fun `微信转账转出`() {
        val bill = BillParser.parseNotification(wechat, "微信支付", "转出 ¥500.00 给李四")
        requireNotNull(bill)
        assertEquals(TxnKind.EXPENSE, bill.kind)
        assertEquals(50000L, bill.amountCents)
    }

    @Test
    fun `微信红包收入`() {
        val bill = BillParser.parseNotification(wechat, "微信红包", "收到红包 ¥8.88 已存入零钱")
        requireNotNull(bill)
        assertEquals(TxnKind.INCOME, bill.kind)
        assertEquals(888L, bill.amountCents)
        assertEquals("红包", bill.suggestedCategoryName)
    }

    // ---------- 支付宝 ----------

    @Test
    fun `支付宝消费通知`() {
        val bill = BillParser.parseNotification(alipay, "支付宝", "消费 ¥18.00\n收款方 便利店")
        requireNotNull(bill)
        assertEquals(TxnKind.EXPENSE, bill.kind)
        assertEquals(1800L, bill.amountCents)
        assertEquals("便利店", bill.merchant)
    }

    @Test
    fun `支付宝退款是收入`() {
        val bill = BillParser.parseNotification(alipay, "支付宝", "退款到账 ¥25.90")
        requireNotNull(bill)
        assertEquals(TxnKind.INCOME, bill.kind)
        assertEquals(2590L, bill.amountCents)
        assertEquals("退款", bill.suggestedCategoryName)
    }

    @Test
    fun `支付宝转账成功`() {
        val bill = BillParser.parseNotification(alipay, "支付宝", "转账成功 ¥200.00\n收款方 王五")
        requireNotNull(bill)
        assertEquals(TxnKind.EXPENSE, bill.kind)
        assertEquals(20000L, bill.amountCents)
    }

    // ---------- 美团 ----------

    @Test
    fun `美团支付成功`() {
        val bill = BillParser.parseNotification(meituan, "美团", "支付成功 ¥45.60\n实付 ¥45.60")
        requireNotNull(bill)
        assertEquals(TxnKind.EXPENSE, bill.kind)
        assertEquals(4560L, bill.amountCents)
        assertEquals("餐饮", bill.suggestedCategoryName)
    }

    @Test
    fun `美团外卖包名也认`() {
        val bill = BillParser.parseNotification(
            PayApp.MEITUAN_TAKEOUT.packageName, "美团外卖", "支付成功 ¥28.00"
        )
        requireNotNull(bill)
        assertEquals(2800L, bill.amountCents)
    }

    // ---------- 抖音 ----------

    @Test
    fun `抖音购买成功`() {
        val bill = BillParser.parseNotification(douyin, "抖音", "购买成功 ¥99.00")
        requireNotNull(bill)
        assertEquals(TxnKind.EXPENSE, bill.kind)
        assertEquals(9900L, bill.amountCents)
        assertEquals("购物", bill.suggestedCategoryName)
    }

    @Test
    fun `抖音极速版按前缀认`() {
        val bill = BillParser.parseNotification(
            PayApp.DOUYIN_LITE.packageName, "抖音极速版", "支付成功 ¥19.90"
        )
        requireNotNull(bill)
        assertEquals(1990L, bill.amountCents)
        assertEquals(PayApp.DOUYIN_LITE, bill.payApp)
    }

    // ---------- 该忽略的 ----------

    @Test
    fun `验证码通知忽略`() {
        assertNull(BillParser.parseNotification(wechat, "微信验证码", "您的验证码是 123456"))
    }

    @Test
    fun `活动推送忽略`() {
        assertNull(BillParser.parseNotification(alipay, "支付宝优惠活动", "领红包啦 最高 ¥88.00"))
    }

    @Test
    fun `聊天消息忽略`() {
        assertNull(BillParser.parseNotification(wechat, "张三", "在吗？"))
    }

    @Test
    fun `没有支付信号词忽略`() {
        assertNull(BillParser.parseNotification(wechat, "微信支付", "欢迎使用"))
    }

    @Test
    fun `不在名单的App忽略`() {
        assertNull(BillParser.parseNotification("com.taobao.taobao", "淘宝", "支付成功 ¥10.00"))
    }

    @Test
    fun `空内容忽略`() {
        assertNull(BillParser.parseNotification(wechat, null, null))
        assertNull(BillParser.parseNotification(wechat, "", "   "))
    }

    // ---------- 认不全时要诚实 ----------

    @Test
    fun `只有方向没金额时标记不确定`() {
        val bill = BillParser.parseNotification(wechat, "微信支付", "支付成功")
        requireNotNull(bill)
        assertEquals(TxnKind.EXPENSE, bill.kind)
        assertNull(bill.amountCents)
        assertFalse(bill.confident)
    }

    // ---------- 金额提取 ----------

    @Test
    fun `千分位金额`() {
        assertEquals(123456L, BillParser.extractAmount("支付 ¥1,234.56"))
    }

    @Test
    fun `元字结尾`() {
        assertEquals(3250L, BillParser.extractAmount("消费 32.50 元"))
    }

    @Test
    fun `金额标签`() {
        assertEquals(5000L, BillParser.extractAmount("实付：50.00"))
    }

    @Test
    fun `没有金额返回null`() {
        assertNull(BillParser.extractAmount("支付成功，查看详情"))
    }

    @Test
    fun `不把订单号当金额`() {
        // 订单号是长整数无小数点，不该被当成金额
        assertNull(BillParser.extractAmount("订单号 20261213000123456"))
    }

    // ---------- 指纹去重 ----------

    @Test
    fun `同一笔支付指纹相同`() {
        val now = 1_765_000_000_000L
        val a = BillParser.fingerprint(PayApp.WECHAT, TxnKind.EXPENSE, 3250, "测试餐厅", now)
        val b = BillParser.fingerprint(PayApp.WECHAT, TxnKind.EXPENSE, 3250, "测试餐厅", now + 1000)
        assertEquals(a, b)
    }

    @Test
    fun `金额不同指纹不同`() {
        val now = 1_765_000_000_000L
        val a = BillParser.fingerprint(PayApp.WECHAT, TxnKind.EXPENSE, 3250, "测试餐厅", now)
        val b = BillParser.fingerprint(PayApp.WECHAT, TxnKind.EXPENSE, 3251, "测试餐厅", now)
        assertNotEquals(a, b)
    }

    @Test
    fun `收支方向不同指纹不同`() {
        val now = 1_765_000_000_000L
        val a = BillParser.fingerprint(PayApp.WECHAT, TxnKind.EXPENSE, 3250, "张三", now)
        val b = BillParser.fingerprint(PayApp.WECHAT, TxnKind.INCOME, 3250, "张三", now)
        assertNotEquals(a, b)
    }

    @Test
    fun `不同App指纹不同`() {
        val now = 1_765_000_000_000L
        val a = BillParser.fingerprint(PayApp.WECHAT, TxnKind.EXPENSE, 3250, "店", now)
        val b = BillParser.fingerprint(PayApp.ALIPAY, TxnKind.EXPENSE, 3250, "店", now)
        assertNotEquals(a, b)
    }

    @Test
    fun `隔很久的同额交易指纹不同`() {
        // 时间桶从 5 分钟放宽到 30 分钟（读屏防重复更稳），跨桶仍要能区分
        val now = 1_765_000_000_000L
        val a = BillParser.fingerprint(PayApp.WECHAT, TxnKind.EXPENSE, 3250, "店", now)
        val b = BillParser.fingerprint(PayApp.WECHAT, TxnKind.EXPENSE, 3250, "店", now + 60 * 60 * 1000)
        assertNotEquals(a, b)
    }

    @Test
    fun `三十分钟桶内同笔指纹相同`() {
        val now = 1_765_000_000_000L
        val a = BillParser.fingerprint(PayApp.WECHAT, TxnKind.EXPENSE, 3250, "店", now)
        val b = BillParser.fingerprint(PayApp.WECHAT, TxnKind.EXPENSE, 3250, "店", now + 60 * 1000)
        assertEquals(a, b)
    }

    @Test
    fun `页面内容指纹稳定且随内容变化`() {
        val textA = listOf("支付成功", "¥32.50", "完成").joinToString("\n")
        val textB = listOf("支付成功", "¥32.51", "完成").joinToString("\n")
        val a = BillParser.pageFingerprint("com.tencent.mm", textA)
        val b = BillParser.pageFingerprint("com.tencent.mm", textA)
        val c = BillParser.pageFingerprint("com.tencent.mm", textB)
        assertEquals(a, b)
        assertNotEquals(a, c)
        assertEquals(64, a.length) // SHA-256 全长
    }

    // ---------- 分类猜测 ----------

    @Test
    fun `打车归交通`() {
        assertEquals("交通", BillParser.guessCategory("滴滴出行 支付成功", TxnKind.EXPENSE))
    }

    @Test
    fun `话费归通讯`() {
        assertEquals("通讯", BillParser.guessCategory("中国移动话费充值", TxnKind.EXPENSE))
    }

    @Test
    fun `猜不中返回null`() {
        assertNull(BillParser.guessCategory("某某公司 支付成功", TxnKind.EXPENSE))
    }
}