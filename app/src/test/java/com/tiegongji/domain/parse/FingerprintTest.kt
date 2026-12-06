package com.tiegongji.domain.parse

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class FingerprintTest {

    @Test
    fun stableForSameInput() {
        val a = Fingerprint.of("com.tencent.mm", "微信支付\n支付成功\n¥23.50", -2350, 1_770_000_000_000L)
        val b = Fingerprint.of("com.tencent.mm", "微信支付\n支付成功\n¥23.50", -2350, 1_770_000_000_500L)
        assertEquals("同一分钟桶内应稳定", a, b)
        assertEquals(16, a.length)
    }

    @Test
    fun changesAcrossMinuteBucket() {
        val a = Fingerprint.of("com.tencent.mm", "微信支付\n支付成功\n¥23.50", -2350, 1_770_000_000_000L)
        val b = Fingerprint.of("com.tencent.mm", "微信支付\n支付成功\n¥23.50", -2350, 1_770_000_061_000L)
        assertNotEquals(a, b)
    }

    @Test
    fun changesWithAmountOrPackage() {
        val base = Fingerprint.of("com.tencent.mm", "支付成功", -2350, 1_770_000_000_000L)
        assertNotEquals(base, Fingerprint.of("com.tencent.mm", "支付成功", -2351, 1_770_000_000_000L))
        assertNotEquals(base, Fingerprint.of("com.eg.android.AlipayGphone", "支付成功", -2350, 1_770_000_000_000L))
    }
}
