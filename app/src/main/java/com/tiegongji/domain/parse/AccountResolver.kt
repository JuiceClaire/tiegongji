package com.tiegongji.domain.parse

/** 账户识别：零钱 / 花呗 / 尾号等关键词，命中第一个即可 */
class AccountResolver(private val rules: RuleSet) {

    fun resolve(normalizedText: String): String? =
        rules.accountKeywords.entries.firstOrNull { (_, keywords) ->
            keywords.any { normalizedText.contains(it) }
        }?.key
}
