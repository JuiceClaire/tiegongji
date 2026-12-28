package com.tiegongji88.auto

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenshotImagePolicyTest {
    @Test
    fun `1080x2400 不再被 inSampleSize 缩成 540x1200`() {
        val plan = ScreenshotImagePolicy.plan(1080, 2400)!!
        assertEquals(1, plan.inSampleSize)
        assertEquals(720, plan.targetWidth)
        assertEquals(1600, plan.targetHeight)
        assertTrue(plan.needsScale)
    }

    @Test
    fun `3200 长边先采样到 1600 再精确缩放`() {
        val plan = ScreenshotImagePolicy.plan(1440, 3200)!!
        assertEquals(2, plan.inSampleSize)
        assertEquals(720, plan.targetWidth)
        assertEquals(1600, plan.targetHeight)
        assertTrue(plan.needsScale)
    }

    @Test
    fun `小图保持原尺寸`() {
        val plan = ScreenshotImagePolicy.plan(1080, 1301)!!
        assertEquals(1, plan.inSampleSize)
        assertEquals(1080, plan.targetWidth)
        assertEquals(1301, plan.targetHeight)
        assertFalse(plan.needsScale)
    }

    @Test
    fun `非法尺寸返回 null`() {
        assertNull(ScreenshotImagePolicy.plan(0, 100))
        assertNull(ScreenshotImagePolicy.plan(100, -1))
    }

    @Test
    fun `截图文件名包名只作为 payApp 标签提示`() {
        assertEquals(
            "支付宝",
            ScreenshotImagePolicy.payAppHintFromFileName(
                "Screenshot_2026-12-17-00-04-49-946_com.eg.android.AlipayGphone.jpg",
            ),
        )
        assertEquals(
            "微信",
            ScreenshotImagePolicy.payAppHintFromFileName("Screenshot_x_com.tencent.mm.jpg"),
        )
        assertEquals(
            "美团外卖",
            ScreenshotImagePolicy.payAppHintFromFileName("x_com.sankuai.meituan.takeoutnew.jpg"),
        )
        assertEquals(
            "美团",
            ScreenshotImagePolicy.payAppHintFromFileName("x_com.sankuai.meituan.jpg"),
        )
        assertEquals(
            "抖音极速版",
            ScreenshotImagePolicy.payAppHintFromFileName("x_com.ss.android.ugc.aweme.lite.jpg"),
        )
        assertNull(ScreenshotImagePolicy.payAppHintFromFileName("IMG_0001.jpg"))
        assertNull(ScreenshotImagePolicy.payAppHintFromFileName(null))
    }

}