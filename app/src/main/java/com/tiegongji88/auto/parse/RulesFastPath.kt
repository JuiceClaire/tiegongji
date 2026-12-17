// 移植自拾账（Photo Ledger）engine 模块 RulesFastPath.kt，MIT License，
// Copyright (c) 2026 p-nickzhang-q。改动：包名；去掉 LLM 降级与 suspend 商户钩子
// （本项目此阶段不接模型）——拿不准不再返回 null 丢弃，而是出「金额待填/需核对」草稿。
// 详见工程根 THIRD_PARTY_NOTICES.md。
package com.tiegongji88.auto.parse

import com.tiegongji88.data.model.TxnKind

/**
 * 规则快路径：确定性提取直接出草稿，不接模型。
 *
 * 上游条件（全部满足才「有把握」）：
 * 1. 金额：候选非空，且（top1 为实付强锚 score ≥ [STRONG_ANCHOR]）或（唯一候选）；
 *    多候选时 top1-top2 分差 ≥ [CLEAR_MARGIN]（防「付款金额15.5/实付款28」双标签页选错）
 * 2. 日期：锚定候选 ≤1 个（唯一取值；0 个为合法空——上层用截图时间兜底）
 * 3. 类别：品牌字典命中（无命中类别留空，不影响出草稿）
 *
 * 与上游的区别：拿不准时不降级 LLM，而是 amountCents=null（待填）+ needsReview=true，
 * 草稿照样入库让用户补——「宁可让用户填，也不静默丢一笔」。
 * 方向：本路径只处理支出形态（负号/¥金额），收入由卡片流/列表页解析器判定。
 */
object RulesFastPath {

    /** 实付强锚分值：货币符号(+40) + 实付类关键词(+30)。 */
    private const val STRONG_ANCHOR = 70

    /** 多候选时 top1-top2 的最小分差（低于此视为打架，金额待填）。 */
    private const val CLEAR_MARGIN = 20

    /** 品牌字典 → 类别（种子同源，一次构建）。 */
    private val categoryAliases: List<MerchantAlias> =
        DEFAULT_MERCHANT_MEMORY.map { MerchantAlias(alias = it.key, canonical = it.key, category = it.value) }

    /** 商户别名表（供卡片流/详情页解析器复用同一字典）。 */
    fun merchantAliases(): List<MerchantAlias> = categoryAliases

    /**
     * 纯规则出草稿。block 内金额拿得准就填金额；拿不准金额置 null + needsReview。
     * [merchantOverride]：页面结构已明确认出商户时传入（比字典匹配更可信）。
     */
    fun tryBuild(
        block: List<OcrLine>,
        contextYear: Int?,
        kind: TxnKind = TxnKind.EXPENSE,
        merchantOverride: String? = null,
        dateOverride: String? = null,
    ): ParsedDraft {
        val material = OcrPostProcessor.buildStructuredMaterial(block, contextYear)
        val candidates = material.amountCandidates
        val top = candidates.firstOrNull()
        val strong = top != null && (top.score >= STRONG_ANCHOR || candidates.size == 1)
        val clear = top != null && (candidates.size == 1 || top.score - candidates[1].score >= CLEAR_MARGIN)
        val confidentAmount = top != null && strong && clear

        val dateOnly = (material.normalizedDates.map { it.take(10) } + listOfNotNull(dateOverride)).distinct()
        val date = dateOnly.singleOrNull()

        val hit = MerchantMatcher.matchDetail(block.map { it.text }, categoryAliases)
        val merchant = merchantOverride ?: hit?.canonical ?: ""
        val category = hit?.category

        // 交叉验证：金额不在候选集/日期多值打架 → 需核对
        val review = !confidentAmount || dateOnly.size > 1 ||
            (top != null && OcrPostProcessor.needsReview(
                Draft(amountPaid = top.value, datePaid = date ?: "", category = category ?: ""),
                material,
                dateOnly,
            ))

        return ParsedDraft(
            kind = kind,
            amountCents = if (confidentAmount) yuanToCents(top!!.value) else null,
            merchant = merchant,
            dateIso = date,
            suggestedCategoryName = category,
            needsReview = review,
            sourceLines = block.map { it.text },
        )
    }
}