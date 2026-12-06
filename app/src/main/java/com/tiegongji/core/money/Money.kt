package com.tiegongji.core.money

import java.math.BigDecimal
import java.math.RoundingMode

/**
 * 金额工具。全项目金额一律用 Long（分）表示，支出为负，收入为正。
 * 绝不用 Double/Float 参与运算。
 */
object Money {

    /** "1,234.56" / "23.5" / "¥23" / "23元" -> 分；无法解析返回 null */
    fun parseToCents(raw: String): Long? {
        val cleaned = raw.trim()
            .replace(",", "")
            .replace("，", "")
            .replace("¥", "")
            .replace("￥", "")
            .replace("元", "")
            .trim()
        if (cleaned.isEmpty()) return null
        val bd = try {
            BigDecimal(cleaned)
        } catch (_: NumberFormatException) {
            return null
        }
        if (bd.signum() < 0) return null
        if (bd.scale() > 2) return null
        return try {
            bd.movePointRight(2).setScale(0, RoundingMode.UNNECESSARY).longValueExact()
        } catch (_: ArithmeticException) {
            null
        }
    }

    /** 23.5 -> "¥23.50" */
    fun format(cents: Long): String {
        val abs = if (cents == Long.MIN_VALUE) Long.MAX_VALUE else kotlin.math.abs(cents)
        val sign = if (cents < 0) "-" else ""
        return "$sign¥${formatPlain(abs)}"
    }

    /** 2350 -> "23.50"（带千分位） */
    fun formatPlain(cents: Long): String {
        val abs = if (cents == Long.MIN_VALUE) Long.MAX_VALUE else kotlin.math.abs(cents)
        val intPart = abs / 100
        val frac = abs % 100
        val grouped = intPart.toString().reversed().chunked(3).joinToString(",").reversed()
        return "$grouped.${frac.toString().padStart(2, '0')}"
    }

    /** 输入过程用：把用户键入的数字串（可含小数点）转为展示文本 */
    fun formatInput(text: String): String = text.ifEmpty { "0" }

    fun parseInputToCents(input: String): Long? {
        if (input.isBlank()) return null
        val normalized = input.trim('.')
        if (normalized.isEmpty()) return null
        return parseToCents(normalized)
    }
}
