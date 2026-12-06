package com.tiegongji.domain.parse

/**
 * 商户 -> 分类 的本地词典（用户纠错 + 规则学习）。
 * 由数据层实现，解析层只依赖这个接口，保证 JVM 可测。
 */
interface MerchantCategoryLookup {
    fun lookup(merchant: String): MerchantCategoryHit?
}

data class MerchantCategoryHit(
    val category: String,
    val userConfirmed: Boolean,
)
