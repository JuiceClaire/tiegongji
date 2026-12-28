package com.tiegongji88.autobook

import com.tiegongji88.autobook.core.Fingerprint
import com.tiegongji88.autobook.core.TextSanitizer
import com.tiegongji88.autobook.model.SceneType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** AC-09：指纹稳定、随金额/场景变化、64 位小写 hex。 */
class FingerprintTest {

    @Test
    fun `同页面同场景指纹稳定`() {
        val page = fixturePage("wechat_transfer_out.txt", WECHAT_PKG)
        val text = TextSanitizer.sanitize(page.nodes)
        val a = Fingerprint.compute(WECHAT_PKG, SceneType.WECHAT_TRANSFER_OUT, text)
        val b = Fingerprint.compute(WECHAT_PKG, SceneType.WECHAT_TRANSFER_OUT, text)
        assertEquals(a, b)
    }

    @Test
    fun `金额变化指纹不同`() {
        val t1 = TextSanitizer.sanitize(linesToNodes(listOf("转账成功", "¥25.80")))
        val t2 = TextSanitizer.sanitize(linesToNodes(listOf("转账成功", "¥25.90")))
        assertNotEquals(
            Fingerprint.compute(WECHAT_PKG, SceneType.WECHAT_TRANSFER_OUT, t1),
            Fingerprint.compute(WECHAT_PKG, SceneType.WECHAT_TRANSFER_OUT, t2),
        )
    }

    @Test
    fun `场景变化指纹不同`() {
        val t = TextSanitizer.sanitize(linesToNodes(listOf("¥25.80", "转账")))
        assertNotEquals(
            Fingerprint.compute(WECHAT_PKG, SceneType.WECHAT_TRANSFER_OUT, t),
            Fingerprint.compute(WECHAT_PKG, SceneType.WECHAT_RECEIVE, t),
        )
    }

    @Test
    fun `指纹是64位小写hex`() {
        val fp = Fingerprint.compute(WECHAT_PKG, SceneType.WECHAT_RECEIVE, "收款成功 ¥100.00")
        assertEquals(64, fp.length)
        assertTrue(fp.matches(Regex("^[0-9a-f]{64}$")))
    }

    @Test
    fun `规范化去空白统一大小写与全角`() {
        val normalized = Fingerprint.normalizeForFingerprint("￥ 25．8 商ＡＢ 微信")
        // NFKC：全角数字/货币/字母转半角；空白全部去掉；拉丁转小写
        assertTrue(normalized.contains("25.8"))
        assertTrue(normalized.contains("商ab"))
        assertTrue(!normalized.contains(" "))
        assertEquals(normalized, Fingerprint.normalizeForFingerprint(normalized))
    }

    @Test
    fun `空白差异不影响指纹`() {
        val a = Fingerprint.compute(WECHAT_PKG, SceneType.ALIPAY_RECEIVE, "收款成功 ¥100.00")
        val b = Fingerprint.compute(WECHAT_PKG, SceneType.ALIPAY_RECEIVE, "收款成功¥100.00")
        assertEquals(a, b)
    }
}