package com.tiegongji88.autobook.parse

import com.tiegongji88.autobook.model.BillDraft
import com.tiegongji88.autobook.model.ParseMode
import com.tiegongji88.autobook.model.ParseRequest
import com.tiegongji88.autobook.model.ParseResult
import com.tiegongji88.autobook.model.SceneType
import com.tiegongji88.core.Money

/**
 * 本地兜底解析（文档 6.6）：正则抽金额 + 按场景映射方向/分类。
 * 原则：宁可返回空列表让用户手填，也不猜一个错金额；提取不到商户就留空，不瞎编。
 */
class LocalHeuristicParser : BillParser {

    override suspend fun parse(request: ParseRequest): ParseResult {
        val text = request.text
        val candidates = extractAmountCandidates(text)
        // 优先取「关键词/货币符号附近」的金额；该组为空才退而求其次取全文裸金额
        val preferred = candidates.filter { it.priority }
        val pool = if (preferred.isNotEmpty()) preferred else candidates

        val valid = pool.mapNotNull { c -> safeCents(c.yuanText)?.let { c to it } }
        // 多个候选无法区分时取最大（支付成功页上最大的那笔通常就是本次交易金额）
        val chosen = valid.maxByOrNull { it.second } ?: return ParseResult(emptyList(), ParseMode.LOCAL)

        val merchant = extractMerchant(text)
        val accountHint = extractAccountHint(text)
        val category = defaultCategory(request.scene)

        // 置信度：关键词/货币符号命中 + 有商户 + 有「成功」字样，夹在 0.5~0.9 之间
        var confidence = 0.5
        if (chosen.first.priority) confidence += 0.15
        if (merchant.isNotEmpty()) confidence += 0.1
        if (text.contains("成功")) confidence += 0.05
        confidence = confidence.coerceIn(0.5, 0.9)

        val draft = BillDraft(
            amountCents = chosen.second,
            kind = request.scene.direction,
            categoryName = category,
            merchant = merchant,
            accountHint = accountHint,
            occurredAt = request.capturedAt,
            note = "",
            confidence = confidence,
            parseMode = ParseMode.LOCAL,
            sourceText = if (text.length > 300) text.substring(0, 300) else text,
        )
        return ParseResult(listOf(draft), ParseMode.LOCAL)
    }

    private data class AmountCandidate(val yuanText: String, val priority: Boolean)

    /**
     * 三组正则：关键词金额（实付/支付/…）、货币符号金额（¥/￥）、裸小数金额。
     * 裸金额要求带小数且前面不是数字/逗号/小数点/负号——排除负号是为了
     * 不把「-5.00」里的「5.00」误抽成正数。
     */
    private val keywordAmountRegex = Regex("(实付|应付|付款|支付|转账|收款|金额|余额)\\s*[:：]?\\s*([0-9][0-9,]*(?:\\.\\d{1,2})?)")
    private val currencyAmountRegex = Regex("[¥￥]\\s*([0-9][0-9,]*(?:\\.\\d{1,2})?)")
    private val bareAmountRegex = Regex("(?<![0-9.,\\-])([0-9][0-9,]*\\.\\d{1,2})(?![0-9])")

    private fun extractAmountCandidates(text: String): List<AmountCandidate> {
        val out = mutableListOf<AmountCandidate>()
        keywordAmountRegex.findAll(text).forEach { out += AmountCandidate(it.groupValues[2], priority = true) }
        currencyAmountRegex.findAll(text).forEach { out += AmountCandidate(it.groupValues[1], priority = true) }
        bareAmountRegex.findAll(text).forEach { out += AmountCandidate(it.groupValues[1], priority = false) }
        return out
    }

    /** Money.parseYuanToCents 认不出返回 null；这里再兜住任何异常并过滤非法值。 */
    private fun safeCents(yuanText: String): Long? = try {
        val cents = Money.parseYuanToCents(yuanText)
        if (cents != null && cents > 0 && cents <= MAX_CENTS) cents else null
    } catch (_: Exception) {
        null
    }

    private val merchantRegex = Regex(
        "^\\s*(收款方名称|收款方|收款人|付款方|商户名称|商户全称|商户|商家|转账给|转给|付款给|商品说明|商品)\\s*[:：]?\\s*(\\S.*)$"
    )
    private fun extractMerchant(text: String): String {
        for (line in text.lines()) {
            val m = merchantRegex.matchEntire(line) ?: continue
            val value = m.groupValues[2].trim()
            if (value.isNotEmpty()) return value
        }
        return ""
    }

    private val accountHintRegex = Regex("^\\s*(支付方式|付款方式)\\s*[:：]?\\s*(\\S.*)$")
    private fun extractAccountHint(text: String): String {
        for (line in text.lines()) {
            val m = accountHintRegex.matchEntire(line) ?: continue
            val value = m.groupValues[2].trim()
            if (value.isNotEmpty()) return value
        }
        return ""
    }

    /** 方向由场景决定（scene.direction），分类只给保守默认值，留给用户改。 */
    private fun defaultCategory(scene: SceneType): String = when (scene) {
        SceneType.WECHAT_TRANSFER_OUT -> "转账"
        SceneType.WECHAT_RECEIVE, SceneType.ALIPAY_RECEIVE -> "收款"
        SceneType.WECHAT_RED_PACKET_SEND,
        SceneType.WECHAT_RED_PACKET_RECEIVE,
        SceneType.ALIPAY_RED_PACKET_SEND,
        SceneType.ALIPAY_RED_PACKET_RECEIVE,
        -> "红包"
        // 消费/付款：保守给「其他」，让用户在确认窗里自己选准确分类
        SceneType.ALIPAY_PAY, SceneType.WECHAT_PAY -> "其他"
    }

    companion object {
        /** 上限 1e9 元 = 1e11 分。超出视为脏数据丢弃。 */
        private const val MAX_CENTS = 100_000_000_000L
    }
}