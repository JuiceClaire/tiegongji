package com.tiegongji88.auto.parse

import com.tiegongji88.data.model.TxnKind

/**
 * 新解析管线（截图/读屏共用）的一条结果草稿。
 *
 * 与旧的 ScreenshotParser.Result 的区别：
 * - 带解析出的日期（dateIso，"yyyy-MM-dd"）；null 表示页面上没有可信日期，上层用截图时间兜底
 * - 金额没认出来时为 null（offerDraft 允许 0 金额入库，用户补填后才能确认）
 * - needsReview=true 时确认页会提示重点核对
 *
 * 金额单位一律「分」（Long），Double 只在拾账移植的后处理层内部出现，
 * 出层时用 Math.round(x*100) 转分，避免浮点误差进账本。
 */
data class ParsedDraft(
    val kind: TxnKind,
    val amountCents: Long?,
    val merchant: String,
    /** 交易日期（yyyy-MM-dd）；null = 页面无日期，上层兜底。 */
    val dateIso: String?,
    val suggestedCategoryName: String?,
    val needsReview: Boolean,
    /** 这条草稿来自截图的哪一块（原始行文本，供 rawText 折叠展示与排查）。 */
    val sourceLines: List<String> = emptyList(),
)

/** 元 → 分（四舍五入到分）。null 透传。 */
internal fun yuanToCents(yuan: Double?): Long? =
    yuan?.let { Math.round(it * 100.0) }