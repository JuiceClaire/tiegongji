package com.tiegongji88.autobook

import com.tiegongji88.autobook.model.ParseMode
import com.tiegongji88.autobook.model.ParseRequest
import com.tiegongji88.autobook.model.Platform
import com.tiegongji88.autobook.model.SceneType
import com.tiegongji88.autobook.parse.LocalHeuristicParser
import com.tiegongji88.data.model.TxnKind
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** AC-13：本地启发式解析的金额抽取、方向推断、非法值丢弃。 */
class LocalHeuristicParserTest {

    private val parser = LocalHeuristicParser()

    private fun request(text: String, scene: SceneType, platform: Platform, capturedAt: Long = 1_760_000_000_000L) =
        ParseRequest("req-1", platform, scene, text, capturedAt, "test")

    private suspend fun parseOne(text: String, scene: SceneType, platform: Platform) =
        parser.parse(request(text, scene, platform)).drafts

    @Test
    fun `货币符号金额 25 80`() = runTest {
        val drafts = parseOne("转账成功\n¥25.80\n转账给 小王", SceneType.WECHAT_TRANSFER_OUT, Platform.WECHAT)
        assertEquals(1, drafts.size)
        assertEquals(2580L, drafts[0].amountCents)
        assertEquals(TxnKind.EXPENSE, drafts[0].kind)
        assertEquals("转账", drafts[0].categoryName)
        assertEquals("小王", drafts[0].merchant)
    }

    @Test
    fun `实付金额`() = runTest {
        val drafts = parseOne("支付成功\n实付 12.5", SceneType.WECHAT_TRANSFER_OUT, Platform.WECHAT)
        assertEquals(1250L, drafts[0].amountCents)
    }

    @Test
    fun `收款金额`() = runTest {
        val drafts = parseOne("收款成功\n收款 100.00\n收款方 星巴克", SceneType.WECHAT_RECEIVE, Platform.WECHAT)
        assertEquals(10000L, drafts[0].amountCents)
        assertEquals(TxnKind.INCOME, drafts[0].kind)
        assertEquals("收款", drafts[0].categoryName)
        assertEquals("星巴克", drafts[0].merchant)
    }

    @Test
    fun `全角货币符号也能识别`() = runTest {
        val drafts = parseOne("红包已发出\n￥88.00", SceneType.WECHAT_RED_PACKET_SEND, Platform.WECHAT)
        assertEquals(8800L, drafts[0].amountCents)
        assertEquals("红包", drafts[0].categoryName)
    }

    @Test
    fun `千分位逗号金额`() = runTest {
        val drafts = parseOne("收款成功\n￥1,234.56", SceneType.ALIPAY_RECEIVE, Platform.ALIPAY)
        assertEquals(123456L, drafts[0].amountCents)
        assertEquals(TxnKind.INCOME, drafts[0].kind)
    }

    @Test
    fun `发红包方向为支出收红包为收入`() = runTest {
        val send = parseOne("红包已发出\n¥8.00", SceneType.ALIPAY_RED_PACKET_SEND, Platform.ALIPAY)
        assertEquals(TxnKind.EXPENSE, send[0].kind)
        val receive = parseOne("红包已领取\n¥8.00", SceneType.ALIPAY_RED_PACKET_RECEIVE, Platform.ALIPAY)
        assertEquals(TxnKind.INCOME, receive[0].kind)
    }

    @Test
    fun `支付宝收款场景方向为收入`() = runTest {
        val drafts = parseOne("收款成功\n¥123.45\n已存入余额", SceneType.ALIPAY_RECEIVE, Platform.ALIPAY)
        assertEquals(12345L, drafts[0].amountCents)
        assertEquals(TxnKind.INCOME, drafts[0].kind)
    }

    @Test
    fun `关键词金额优先于无关裸金额`() = runTest {
        // 订单号里也有数字，但「实付」关键词组优先
        val drafts = parseOne("订单 99.99\n实付 12.5", SceneType.WECHAT_TRANSFER_OUT, Platform.WECHAT)
        assertEquals(1250L, drafts[0].amountCents)
    }

    @Test
    fun `多个同级候选取最大`() = runTest {
        val drafts = parseOne("¥3.00\n¥25.80", SceneType.WECHAT_TRANSFER_OUT, Platform.WECHAT)
        assertEquals(2580L, drafts[0].amountCents)
    }

    @Test
    fun `零元负数非数字超大金额全部丢弃`() = runTest {
        assertTrue(parseOne("转账成功\n¥0.00", SceneType.WECHAT_TRANSFER_OUT, Platform.WECHAT).isEmpty())
        assertTrue(parseOne("转账成功\n¥-5.00", SceneType.WECHAT_TRANSFER_OUT, Platform.WECHAT).isEmpty())
        assertTrue(parseOne("转账成功\n金额 abc", SceneType.WECHAT_TRANSFER_OUT, Platform.WECHAT).isEmpty())
        assertTrue(parseOne("转账成功\n¥2,000,000,000.00", SceneType.WECHAT_TRANSFER_OUT, Platform.WECHAT).isEmpty())
        assertTrue(parseOne("转账成功\n无任何金额", SceneType.WECHAT_TRANSFER_OUT, Platform.WECHAT).isEmpty())
    }

    @Test
    fun `提取不到商户时留空不瞎编`() = runTest {
        val drafts = parseOne("转账成功\n¥25.80", SceneType.WECHAT_TRANSFER_OUT, Platform.WECHAT)
        assertEquals("", drafts[0].merchant)
    }

    @Test
    fun `支付方式行提取为 accountHint`() = runTest {
        val drafts = parseOne("转账成功\n¥25.80\n支付方式 零钱", SceneType.WECHAT_TRANSFER_OUT, Platform.WECHAT)
        assertEquals("零钱", drafts[0].accountHint)
    }

    @Test
    fun `置信度夹在0 5到0 9之间且元数据正确`() = runTest {
        val drafts = parseOne("转账成功\n¥25.80\n转账给 小王", SceneType.WECHAT_TRANSFER_OUT, Platform.WECHAT)
        val d = drafts[0]
        assertTrue(d.confidence in 0.5..0.9)
        assertEquals(1_760_000_000_000L, d.occurredAt)
        assertEquals(ParseMode.LOCAL, d.parseMode)
        assertTrue(d.sourceText.length <= 300)
    }

    @Test
    fun `超长文本 sourceText 截断到300字`() = runTest {
        val longText = "转账成功\n¥25.80\n" + "很长的说明文字".repeat(100)
        val drafts = parseOne(longText, SceneType.WECHAT_TRANSFER_OUT, Platform.WECHAT)
        assertEquals(300, drafts[0].sourceText.length)
    }

    @Test
    fun `mode 恒为 LOCAL`() = runTest {
        val result = parser.parse(request("转账成功\n¥25.80", SceneType.WECHAT_TRANSFER_OUT, Platform.WECHAT))
        assertEquals(ParseMode.LOCAL, result.mode)
    }

    @Test
    fun `支付宝付款场景 支出 其他分类`() = runTest {
        val drafts = parseOne("支付成功\n¥0.01\n收款方 某商户\n付款方式 余额", SceneType.ALIPAY_PAY, Platform.ALIPAY)
        assertEquals(1, drafts.size)
        assertEquals(1L, drafts[0].amountCents)
        assertEquals(TxnKind.EXPENSE, drafts[0].kind)
        assertEquals("其他", drafts[0].categoryName)
        assertEquals("某商户", drafts[0].merchant)
    }

    @Test
    fun `真实支付宝支付结果页 商户 分类 付款方式`() = runTest {
        // 2026-12-28 22:01 真机原文：店名是无标签的独立一行；付款方式和值分两行
        val lines = loadFixture("alipay_pay_result.txt").split('\n').map { it.trim() }.filter { it.isNotEmpty() }
        val text = com.tiegongji88.autobook.core.TextSanitizer.sanitize(linesToNodes(lines))
        val drafts = parseOne(text, SceneType.ALIPAY_PAY, Platform.ALIPAY)
        assertEquals(1, drafts.size)
        assertEquals(100L, drafts[0].amountCents)
        assertEquals("帆芯电子", drafts[0].merchant)
        assertEquals("购物", drafts[0].categoryName)
        assertEquals("广发银行储蓄卡(1105)", drafts[0].accountHint)
        assertEquals(TxnKind.EXPENSE, drafts[0].kind)
    }

    @Test
    fun `付款方式不会再被误当商户名`() = runTest {
        val drafts = parseOne("支付成功\n¥1.00\n付款方式\n广发银行储蓄卡(1105)", SceneType.ALIPAY_PAY, Platform.ALIPAY)
        assertEquals("", drafts[0].merchant)
        assertEquals("广发银行储蓄卡(1105)", drafts[0].accountHint)
    }

    @Test
    fun `微信支付完成H5页 金额 商户 分类 付款方式`() = runTest {
        val lines = loadFixture("wechat_pay_h5.txt").split('\n').map { it.trim() }.filter { it.isNotEmpty() }
        val text = com.tiegongji88.autobook.core.TextSanitizer.sanitize(linesToNodes(lines))
        val drafts = parseOne(text, SceneType.WECHAT_PAY, Platform.WECHAT)
        assertEquals(1, drafts.size)
        assertEquals(2200L, drafts[0].amountCents)
        assertEquals("泗纶生记烧腊", drafts[0].merchant)
        assertEquals("餐饮", drafts[0].categoryName)
        // 「微信」是导航词（整行被 TextSanitizer 过滤掉），这里 accountHint 为空是预期
        assertEquals("", drafts[0].accountHint)
    }

    @Test
    fun `会话列表里的浮窗和已支付预览不会被当成商户`() = runTest {
        val drafts = parseOne("微信(7)\n微信支付\n[3条] 已支付¥22.00\n浮窗\n服务号", SceneType.WECHAT_PAY, Platform.WECHAT)
        assertEquals("", drafts[0].merchant)
    }
}