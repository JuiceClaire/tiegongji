package com.tiegongji88.autobook

import com.tiegongji88.autobook.core.SceneClassifier
import com.tiegongji88.autobook.core.TextSanitizer
import com.tiegongji88.autobook.model.SceneType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** AC-06：7 个正向 fixture 场景识别正确；3 个负向 fixture 不命中。 */
class SceneClassifierTest {

    private fun sceneOf(fixture: String, pkg: String): SceneType? {
        val text = TextSanitizer.sanitize(fixturePage(fixture, pkg).nodes)
        return SceneClassifier.classify(pkg, text)
    }

    @Test
    fun `微信转出场景`() { assertEquals(SceneType.WECHAT_TRANSFER_OUT, sceneOf("wechat_transfer_out.txt", WECHAT_PKG)) }

    @Test
    fun `微信收款场景`() { assertEquals(SceneType.WECHAT_RECEIVE, sceneOf("wechat_receive.txt", WECHAT_PKG)) }

    @Test
    fun `微信发红包场景`() { assertEquals(SceneType.WECHAT_RED_PACKET_SEND, sceneOf("wechat_red_packet_send.txt", WECHAT_PKG)) }

    @Test
    fun `微信收红包场景`() { assertEquals(SceneType.WECHAT_RED_PACKET_RECEIVE, sceneOf("wechat_red_packet_receive.txt", WECHAT_PKG)) }

    @Test
    fun `支付宝发红包场景`() { assertEquals(SceneType.ALIPAY_RED_PACKET_SEND, sceneOf("alipay_red_packet_send.txt", ALIPAY_PKG)) }

    @Test
    fun `支付宝收红包场景`() { assertEquals(SceneType.ALIPAY_RED_PACKET_RECEIVE, sceneOf("alipay_red_packet_receive.txt", ALIPAY_PKG)) }

    @Test
    fun `支付宝收款场景`() { assertEquals(SceneType.ALIPAY_RECEIVE, sceneOf("alipay_receive.txt", ALIPAY_PKG)) }

    @Test
    fun `聊天页不命中任何场景`() { assertNull(sceneOf("negative_chat.txt", WECHAT_PKG)) }

    @Test
    fun `待收款页不命中任何场景`() { assertNull(sceneOf("negative_pending.txt", WECHAT_PKG)) }

    @Test
    fun `支付失败页不命中任何场景`() { assertNull(sceneOf("negative_failed.txt", WECHAT_PKG)) }

    @Test
    fun `包名与平台不符返回null`() {
        // 微信转出文本出现在支付宝包名下：平台过滤生效，不应误判为微信场景
        assertNull(sceneOf("wechat_transfer_out.txt", ALIPAY_PKG))
        // 纯支付宝特征（收钱码/已存入余额）出现在微信包名下也不应命中
        val alipayOnly = TextSanitizer.sanitize(linesToNodes(listOf("收钱码收款", "已存入余额", "¥10.00")))
        assertNull(SceneClassifier.classify(WECHAT_PKG, alipayOnly))
    }

    @Test
    fun `红包场景优先于普通收款场景`() {
        // 同时含「红包」「已领取」和「收款成功」，按优先级应收红包场景
        val text = TextSanitizer.sanitize(linesToNodes(listOf("收款成功", "红包已领取", "¥8.88")))
        assertEquals(SceneType.WECHAT_RED_PACKET_RECEIVE, SceneClassifier.classify(WECHAT_PKG, text))
    }

    @Test
    fun `支付宝付款场景 v0_7_2 扩展`() {
        assertEquals(SceneType.ALIPAY_PAY, sceneOf("alipay_pay.txt", ALIPAY_PKG))
    }

    @Test
    fun `微信付款场景 v0_7_2 扩展`() {
        assertEquals(SceneType.WECHAT_PAY, sceneOf("wechat_pay.txt", WECHAT_PKG))
    }

    @Test
    fun `支付宝账单详情页不误触付款场景`() {
        // 翻旧账单时（当前状态/交易单号 在屏幕上）不能被当成新的付款
        val text = TextSanitizer.sanitize(
            linesToNodes(listOf("扫二维码付款-给某人", "-12.00", "当前状态", "支付成功", "交易单号", "123456"))
        )
        assertNull(SceneClassifier.classify(ALIPAY_PKG, text))
    }

    @Test
    fun `真实支付宝支付成功结果页原文命中支付宝付款`() {
        // 2026-12-28 22:01 真机支付宝支付成功页的真实文本结构（已脱敏）
        assertEquals(SceneType.ALIPAY_PAY, sceneOf("alipay_pay_result.txt", ALIPAY_PKG))
    }

    @Test
    fun `已支付消息预览不再命中转账或付款场景`() {
        // v0.7.4：去掉「已支付」关键词后，微信支付消息预览不会再被当成本次付款
        val text = TextSanitizer.sanitize(linesToNodes(listOf("微信支付", "[3条] 已支付¥22.00", "服务号")))
        assertNull(SceneClassifier.classify(WECHAT_PKG, text))
    }

    @Test
    fun `微信支付完成H5页命中微信付款`() {
        assertEquals(SceneType.WECHAT_PAY, sceneOf("wechat_pay_h5.txt", WECHAT_PKG))
    }
}