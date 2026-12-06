package com.tiegongji.domain.parse

/**
 * 商户提取：
 * 1. 规则文件里的模板正则（"向 X 付款" / "商户：X" / "在 X 消费"）
 * 2. 兜底：已知场景（微信/支付宝通知）里挑一行"最像商户名"的文本
 *
 * 兜底是启发式的，只在场景已识别时启用；宁可给个候选让用户改，也不要让账单没有名字。
 */
class MerchantExtractor(private val rules: RuleSet) {

    fun extract(normalizedText: String, allowFallback: Boolean): String? {
        templateMatch(normalizedText)?.let { return it }
        if (!allowFallback) return null
        return fallbackLine(normalizedText)
    }

    private fun templateMatch(text: String): String? {
        for (template in rules.merchantTemplates) {
            val match = template.find(text) ?: continue
            val raw = match.groupValues.getOrNull(1)?.trim().orEmpty()
            if (raw.isEmpty()) continue
            val cleaned = clean(raw)
            if (cleaned.isNotEmpty()) return cleaned
        }
        return null
    }

    private fun fallbackLine(text: String): String? =
        text.lines()
            .map { it.trim() }
            .filter { line -> line.length in 2..30 }
            .filter { line -> line.none { it.isDigit() || it == '¥' } }
            .filter { line -> JUNK.none { line.contains(it) } }
            .filter { line -> line.count { it.isLetter() } >= 2 }
            .maxByOrNull { it.length }
            ?.let(::clean)
            ?.takeIf { it.isNotEmpty() }

    private fun clean(raw: String): String = raw
        .trim()
        .trim('，', ',', '。', '.', ':', '：', '「', '」', '"')
        .replace(Regex("\\s{2,}"), " ")
        .take(40)

    companion object {
        /** 通知里常见的非商户文本 */
        private val JUNK = listOf(
            "支付", "付款", "收款", "成功", "失败", "余额", "零钱", "到账", "存入", "入账",
            "微信", "支付宝", "红包", "转账", "消费", "退款", "退回", "交易提醒", "提醒",
            "通知", "您", "尾号", "人民币", "储蓄卡", "信用卡", "借记卡", "银行卡", "银行卡",
            "金额", "可用", "优惠", "立减", "积分", "总计", "免密", "已", "元", "温馨提示",
        )
    }
}
