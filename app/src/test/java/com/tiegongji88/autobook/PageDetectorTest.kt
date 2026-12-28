package com.tiegongji88.autobook

import com.tiegongji88.autobook.core.PageDetector
import com.tiegongji88.autobook.core.TextSanitizer
import com.tiegongji88.autobook.model.PageSnapshot
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** AC-07：支付成功页通过；聊天页、待支付页、支付失败页拒绝；包名不匹配拒绝。 */
class PageDetectorTest {

    private val detector = PageDetector()

    private fun pageOf(pkg: String, lines: List<String>, windowClass: String? = null) =
        PageSnapshot(pkg, windowClass, linesToNodes(lines), 1L)

    @Test
    fun `微信转账成功页判定为支付页`() {
        val page = fixturePage("wechat_transfer_out.txt", WECHAT_PKG)
        assertTrue(detector.isPaymentPage(page, TextSanitizer.sanitize(page.nodes)))
    }

    @Test
    fun `微信收款到账页判定为支付页`() {
        val page = fixturePage("wechat_receive.txt", WECHAT_PKG)
        assertTrue(detector.isPaymentPage(page, TextSanitizer.sanitize(page.nodes)))
    }

    @Test
    fun `支付宝收款成功页判定为支付页`() {
        val page = fixturePage("alipay_receive.txt", ALIPAY_PKG)
        assertTrue(detector.isPaymentPage(page, TextSanitizer.sanitize(page.nodes)))
    }

    @Test
    fun `聊天页不判定为支付页`() {
        val page = fixturePage("negative_chat.txt", WECHAT_PKG)
        assertFalse(detector.isPaymentPage(page, TextSanitizer.sanitize(page.nodes)))
    }

    @Test
    fun `待收款页被否定信号一票否决`() {
        val page = fixturePage("negative_pending.txt", WECHAT_PKG)
        assertFalse(detector.isPaymentPage(page, TextSanitizer.sanitize(page.nodes)))
    }

    @Test
    fun `支付失败页被否定信号一票否决`() {
        val page = fixturePage("negative_failed.txt", WECHAT_PKG)
        assertFalse(detector.isPaymentPage(page, TextSanitizer.sanitize(page.nodes)))
    }

    @Test
    fun `包名不在白名单一律拒绝`() {
        val page = pageOf("com.android.settings", listOf("转账成功", "¥25.80"))
        assertFalse(detector.isPaymentPage(page, TextSanitizer.sanitize(page.nodes)))
    }

    @Test
    fun `弱信号加金额正则凑满两个才通过`() {
        // 「转账」1 个弱信号 + 金额正则 1 个 = 2 → 通过
        val page = pageOf(WECHAT_PKG, listOf("发起转账", "¥25.80", "确认"))
        assertTrue(detector.isPaymentPage(page, TextSanitizer.sanitize(page.nodes)))
    }

    @Test
    fun `仅一个弱信号不通过`() {
        val page = pageOf(WECHAT_PKG, listOf("发起转账", "备注随便写点"))
        assertFalse(detector.isPaymentPage(page, TextSanitizer.sanitize(page.nodes)))
    }

    @Test
    fun `windowClass 命中支付类窗口名可补一个弱信号`() {
        // 词面只有「收款」1 个弱信号 + windowClass 含 pay 加权 1 个 = 2 → 通过
        val page = pageOf(ALIPAY_PKG, listOf("收款", "备注"), windowClass = "com.eg.android.AlipayGphone.PayResultActivity")
        assertTrue(detector.isPaymentPage(page, TextSanitizer.sanitize(page.nodes)))
    }
}