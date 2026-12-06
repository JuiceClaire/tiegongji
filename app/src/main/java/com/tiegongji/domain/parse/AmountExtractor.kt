package com.tiegongji.domain.parse

import com.tiegongji.core.money.Money

data class AmountCandidate(
    val cents: Long,
    val raw: String,
    val start: Int,
    val end: Int,
    val score: Int,
)

data class AmountResult(
    val cents: Long?,
    val raw: String?,
    val ambiguous: Boolean,
    val candidates: List<AmountCandidate>,
)

/**
 * 金额提取：
 * - 用规则文件里的正则找候选
 * - 前后 6 个字符内出现"付款/支付/收款…"加分；出现"余额/优惠/积分…"减分
 * - 取最高分；同分取最靠前（支付页主金额通常在前）
 * - 多个不同金额并列 -> ambiguous，交给用户确认
 */
class AmountExtractor(private val rules: RuleSet) {

    fun extract(text: String): AmountResult {
        val found = mutableListOf<AmountCandidate>()
        val seenKeys = mutableSetOf<String>()

        for (pattern in rules.amountPatterns) {
            for (m in pattern.findAll(text)) {
                val raw = m.groupValues.getOrNull(1).orEmpty()
                val cents = Money.parseToCents(raw) ?: continue
                val start = m.range.first
                val end = m.range.last + 1
                val dedupeKey = "$start:$cents"
                if (!seenKeys.add(dedupeKey)) continue

                val windowStart = (start - 6).coerceAtLeast(0)
                val windowEnd = (end + 6).coerceAtMost(text.length)
                val window = text.substring(windowStart, windowEnd)

                var score = 0
                if (rules.amountContextBoost.any { window.contains(it) }) score += 1
                if (rules.amountIgnoreNear.any { window.contains(it) }) score -= 2

                found += AmountCandidate(cents, raw, start, end, score)
            }
        }

        if (found.isEmpty()) return AmountResult(null, null, false, emptyList())

        val maxScore = found.maxOf { it.score }
        val top = found.filter { it.score == maxScore }
        val distinct = top.map { it.cents }.distinct()
        val ambiguous = distinct.size > 1
        val best = top.minByOrNull { it.start } ?: return AmountResult(null, null, false, found)

        return AmountResult(best.cents, best.raw, ambiguous, found)
    }
}
