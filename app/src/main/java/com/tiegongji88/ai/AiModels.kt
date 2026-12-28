package com.tiegongji88.ai

import com.tiegongji88.data.model.TxnKind

/**
 * OCR 引擎交给 AI 语义解析层的一行原文。
 *
 * id 是模型引用证据的唯一句柄；坐标保留下来只用于构建稳定的阅读顺序，
 * 不用关键词或版式规则替模型决定字段。
 */
data class AiOcrLine(
    val id: Int,
    val text: String,
    val score: Float,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
)

/** 提供给模型的分类候选；同名分类可能同时存在于收入和支出，必须按 kind 区分。 */
data class AiCategoryOption(
    val name: String,
    val kind: TxnKind,
)

/** 一个滑动窗口交给 LLM 后得到的订单草稿 + 它命中的全局锚点/金额行。 */
data class WindowExtraction(
    val draft: ParsedDraft,
    val anchorLineId: Int,
    val amountLineId: Int?,
)

/** 顶层 JSON 无法解析时才抛这个异常；单笔订单里的普通字段错误一律降级成待核对草稿。 */
class AiParseException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * AI 语义解析后的草稿。
 *
 * merchant 是页面展示给用户的店名，merchantLegal 是页面明确写出的收款方全称/商户全称。
 * 两个字段分开保存，避免把展示名、官方全称和分类猜测混成一个不可追溯的字符串。
 */
data class ParsedDraft(
    val kind: TxnKind,
    val amountCents: Long?,
    val merchant: String,
    val merchantLegal: String = "",
    val dateIso: String?,
    val suggestedCategoryName: String?,
    val needsReview: Boolean,
    val sourceLines: List<String> = emptyList(),
    val payAppLabel: String? = null,
    val confidence: String = "low",
    val reviewReasons: List<String> = emptyList(),
)
