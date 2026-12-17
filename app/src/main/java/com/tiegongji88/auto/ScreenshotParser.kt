package com.tiegongji88.auto

import com.tiegongji88.data.model.PayApp
import com.tiegongji88.data.model.TxnKind

/**
 * 截图文字 → 账单。
 *
 * 截图和读屏的区别：截图里常有 App 名字（"微信支付""支付宝"），
 * 可以据此判断来源；而且截图可能是账单详情页而不是支付成功页，
 * 所以这里不套用页面规则，直接对文字做解析。
 */
object ScreenshotParser {

    /** 从截图文字里认出是哪个 App 的账单。 */
    fun detectApp(text: String): PayApp = when {
        text.contains("微信支付") || text.contains("微信转账") || text.contains("零钱") -> PayApp.WECHAT
        // 微信支付消息卡片流：没有「微信支付」字样，靠卡片结构认
        text.contains("支付消息") ||
            (text.contains("付款成功") && (text.contains("抵扣金额") || text.contains("本次奖励"))) -> PayApp.WECHAT
        text.contains("支付宝") || text.contains("余额宝") || text.contains("花呗") -> PayApp.ALIPAY
        // 支付宝账单详情页：标题+交易成功/订单金额组合
        text.contains("账单详情") && (text.contains("订单金额") || text.contains("收款方全称")) -> PayApp.ALIPAY
        text.contains("美团外卖") -> PayApp.MEITUAN_TAKEOUT
        text.contains("美团") -> PayApp.MEITUAN
        text.contains("抖音极速版") -> PayApp.DOUYIN_LITE
        text.contains("抖音") -> PayApp.DOUYIN
        else -> PayApp.UNKNOWN
    }

    data class Result(
        val kind: TxnKind,
        val amountCents: Long?,
        val merchant: String,
        val payApp: PayApp,
        val suggestedCategoryName: String?,
        val confident: Boolean,
    )

    /**
     * 解析截图文字。返回 null 表示"这张图看不出是账单"。
     * 金额认不出也返回结果（标记不确定），让用户填——比什么都不给好。
     */
    fun parse(lines: List<String>): Result? {
        if (lines.isEmpty()) return null
        val text = lines.joinToString("\n")
        if (text.isBlank()) return null

        // 截图常是账单详情页，没有"支付成功"字样，所以用宽松判断
        val kind = BillParser.detectKindLenient(text) ?: return null
        val amount = BillParser.extractAmount(text)
        val merchant = BillParser.extractMerchant(text)
        val app = detectApp(text)
        val category = BillParser.guessCategory(text, kind)
        // 只有强信号（明确的支付/收款动作）才算有把握；详情页兜底出来的要用户核对
        val strongKind = BillParser.detectKind(text)

        return Result(
            kind = kind,
            amountCents = amount,
            merchant = merchant,
            payApp = app,
            suggestedCategoryName = category,
            confident = amount != null && amount > 0 && strongKind != null,
        )
    }
}