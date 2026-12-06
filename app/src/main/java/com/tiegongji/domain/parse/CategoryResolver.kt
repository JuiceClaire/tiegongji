package com.tiegongji.domain.parse

/**
 * 分类解析，优先级：
 * 1. 用户纠错词典（source=USER）
 * 2. 规则学习词典（source=RULE）
 * 3. 关键词词典（最长匹配）
 * 4. 都没有 -> null（不猜）
 */
class CategoryResolver(
    private val rules: RuleSet,
    private val lookup: MerchantCategoryLookup,
) {

    data class Result(val category: String, val userConfirmed: Boolean)

    fun resolve(merchant: String?, normalizedText: String): Result? {
        if (!merchant.isNullOrBlank()) {
            val key = MerchantKey.normalize(merchant)
            if (key.isNotEmpty()) {
                lookup.lookup(key)?.let { hit ->
                    return Result(hit.category, hit.userConfirmed)
                }
            }
        }

        // 关键词最长匹配：优先匹配更长的关键词，避免"美团"抢走"美团优选"
        var best: String? = null
        var bestLen = 0
        for ((category, keywords) in rules.categoryKeywords) {
            for (keyword in keywords) {
                if (keyword.length > bestLen && normalizedText.contains(keyword)) {
                    // 用户词典里已经确认过商户时不会走到这里
                    best = category
                    bestLen = keyword.length
                }
            }
        }
        return best?.let { Result(it, false) }
    }
}
