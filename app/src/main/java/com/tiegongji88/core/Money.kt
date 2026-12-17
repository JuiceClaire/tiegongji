package com.tiegongji88.core

import java.math.BigDecimal
import java.math.RoundingMode

/**
 * 金额一律用「分」存成 Long，不用 Float/Double——小数运算会丢精度，
 * 记账 App 里 0.1 + 0.2 != 0.3 这种事不能出现。
 */
object Money {

    /**
     * 把用户输入或页面抓到的金额文本解析成分。
     * 支持："32.5"、"¥32.50"、"￥1,234.56"、"32"、"32.50元"、"-12.3"。
     * 认不出来返回 null（宁可让用户手填，也不猜一个错的金额）。
     */
    fun parseYuanToCents(raw: String?): Long? {
        if (raw.isNullOrBlank()) return null
        val cleaned = raw.trim()
            .replace("¥", "")
            .replace("￥", "")
            .replace("元", "")
            .replace(",", "")
            .replace(" ", "")
            .replace(" ", "")
        if (cleaned.isEmpty()) return null

        // 只接受「可选正负号 + 数字 + 可选小数点后最多两位」
        if (!Regex("""^[+-]?\d+(\.\d{1,2})?$""").matches(cleaned)) return null

        return try {
            BigDecimal(cleaned)
                .movePointRight(2)
                .setScale(0, RoundingMode.UNNECESSARY)
                .longValueExact()
        } catch (_: ArithmeticException) {
            null
        } catch (_: NumberFormatException) {
            null
        }
    }

    /** 分 → 显示用的元，固定两位小数，不带货币符号。 */
    fun formatCents(cents: Long): String {
        val negative = cents < 0
        val abs = if (negative) -cents else cents
        val yuan = abs / 100
        val fraction = abs % 100
        val sign = if (negative) "-" else ""
        return "$sign$yuan.${fraction.toString().padStart(2, '0')}"
    }

    /** 分 → 带 ¥ 的显示文本。 */
    fun display(cents: Long): String = "¥${formatCents(cents)}"
}