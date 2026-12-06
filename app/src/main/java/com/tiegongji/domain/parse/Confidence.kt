package com.tiegongji.domain.parse

import com.tiegongji.domain.model.Direction

/**
 * 置信度（技术方案 6.3）：
 * 金额 0.35 / 方向 0.20 / 场景 0.20 / 商户 0.10 / 分类 0.15
 * 扣分：金额歧义 -0.20 / 文本截断 -0.15
 */
object Confidence {

    const val DRAFT_THRESHOLD = 0.60
    const val AUTO_POST_THRESHOLD = 0.85

    fun score(
        hasAmount: Boolean,
        ambiguousAmount: Boolean,
        direction: Direction?,
        scene: SceneRule?,
        merchant: String?,
        category: CategoryResolver.Result?,
        truncated: Boolean,
    ): Double {
        var score = 0.0
        if (hasAmount) score += 0.35
        if (direction != null) score += 0.20
        if (scene != null) score += 0.20
        if (!merchant.isNullOrBlank()) score += 0.10
        if (category != null) score += 0.15
        if (ambiguousAmount) score -= 0.20
        if (truncated) score -= 0.15
        return score.coerceIn(0.0, 1.0)
    }
}
