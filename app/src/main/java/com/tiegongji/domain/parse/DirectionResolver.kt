package com.tiegongji.domain.parse

import com.tiegongji.domain.model.Direction

/**
 * 收支方向：
 * 1. 场景规则直接给定（最可靠）
 * 2. 关键词投票
 * 3. 退款词兜底为收入
 * 4. 仍无法判断 -> null（调用方打低置信度）
 */
class DirectionResolver(private val rules: RuleSet) {

    data class Result(val direction: Direction?, val reason: String)

    fun resolve(scene: SceneRule?, text: String): Result {
        if (scene != null) {
            return Result(scene.direction, "scene:${scene.id}")
        }

        var expense = 0
        var income = 0
        for (word in rules.expenseWords) {
            var idx = text.indexOf(word)
            while (idx >= 0) {
                expense++
                idx = text.indexOf(word, idx + word.length)
            }
        }
        for (word in rules.incomeWords) {
            var idx = text.indexOf(word)
            while (idx >= 0) {
                income++
                idx = text.indexOf(word, idx + word.length)
            }
        }

        val hasRefund = rules.refundWords.any { text.contains(it) }

        return when {
            expense > income -> Result(Direction.EXPENSE, "words:expense($expense>$income)")
            income > expense -> Result(Direction.INCOME, "words:income($income>$expense)")
            hasRefund -> Result(Direction.INCOME, "refund")
            else -> Result(null, "unknown")
        }
    }
}
