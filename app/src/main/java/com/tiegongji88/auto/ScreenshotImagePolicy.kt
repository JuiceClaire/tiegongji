package com.tiegongji88.auto

import java.util.Locale

/**
 * 截图解码尺寸策略（纯函数，方便单测）。
 *
 * 以前直接按 2 的幂 inSampleSize 解码：1080×2400 会被解成 540×1200，
 * 而解析/评测按 720×1600 设计，等于凭空丢掉 44% 的目标像素，小字 OCR 直接变糊。
 * 正确做法是：先用“不把图片缩到目标以下”的采样率解码，再精确缩放到最长边 1600。
 */
object ScreenshotImagePolicy {
    const val DEFAULT_MAX_SIDE = 1600

    data class Plan(
        val inSampleSize: Int,
        val targetWidth: Int,
        val targetHeight: Int,
        val needsScale: Boolean,
    )

    /** 相册截图文件名常带来源包名；只作为 payApp 标签提示，不参与金额/商户判断。 */
    fun payAppHintFromFileName(name: String?): String? {
        val n = name.orEmpty().lowercase(Locale.ROOT)
        if (n.isBlank()) return null
        return when {
            n.contains("com.tencent.mm") -> "微信"
            n.contains("com.eg.android.alipaygphone") -> "支付宝"
            n.contains("meituan.takeoutnew") -> "美团外卖"
            n.contains("com.sankuai.meituan") -> "美团"
            n.contains("ugc.aweme.lite") -> "抖音极速版"
            n.contains("com.ss.android.ugc") || n.contains("ugc.aweme") -> "抖音"
            else -> null
        }
    }

    fun plan(width: Int, height: Int, maxSide: Int = DEFAULT_MAX_SIDE): Plan? {
        if (width <= 0 || height <= 0 || maxSide <= 0) return null
        val longest = maxOf(width, height)
        if (longest <= maxSide) return Plan(1, width, height, needsScale = false)

        var sample = 1
        // 选最大的 2 的幂采样，但解码后的最长边仍不小于目标；避免 1080×2400 → 540×1200。
        while (longest / (sample * 2) >= maxSide) sample *= 2

        val scale = maxSide.toDouble() / longest
        val targetW = maxOf(1, Math.round(width * scale).toInt())
        val targetH = maxOf(1, Math.round(height * scale).toInt())
        return Plan(sample, targetW, targetH, needsScale = true)
    }
}