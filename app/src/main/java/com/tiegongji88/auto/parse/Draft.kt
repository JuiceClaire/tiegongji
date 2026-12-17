// 移植自拾账（Photo Ledger）engine 模块 Draft.kt，MIT License，Copyright (c) 2026 p-nickzhang-q。
// 改动：包名；去掉 kotlinx.serialization 注解（本项目不引序列化库，纯数据类）。
// 详见工程根 THIRD_PARTY_NOTICES.md。
package com.tiegongji88.auto.parse

/** 日期口径来源（付款时间优先，退下单时间）。 */
enum class DateSource {
    /** 截图上明示的付款时间（首选口径）。 */
    PAYMENT_TIME,

    /** 截图上缺失付款时间，退用下单时间。 */
    ORDER_TIME,
}

/**
 * 提取结果（待确认状态，确认后才入账）。
 * 金额口径 = 实付款（商品总价、运费、优惠不参与统计）。
 * merchant 可由本地商户记忆回填或详情页后补；LLM 相关字段本阶段不接。
 */
data class Draft(
    /** 商家名：可为空，确认页可编辑补填。 */
    val merchant: String = "",
    /** 实付款金额（非商品总价），单位元。 */
    val amountPaid: Double,
    /** 币种，默认 CNY。 */
    val currency: String = "CNY",
    /** 日期，取付款时间优先退下单时间，只到天（YYYY-MM-DD）；无日期为空串。 */
    val datePaid: String,
    /** 日期口径：默认按付款时间。 */
    val dateSource: DateSource = DateSource.PAYMENT_TIME,
    /** 订单状态文本（默认空；手工/编辑界面可填）。 */
    val orderStatus: String = "",
    /** 类别建议（从用户类别列表中选）。 */
    val category: String,
    /** 后置交叉验证失败（金额不在候选集 / 日期与候选清单冲突），确认页提示重点核对。 */
    val needsReview: Boolean = false,
    /** 具体内容（商品/服务名列表），本阶段端侧不产出，默认空串。 */
    val content: String = "",
)

/** 提取输出无法解析为合法 Draft 时抛出。 */
class ExtractionParseException(message: String, cause: Throwable? = null) : Exception(message, cause)