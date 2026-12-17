package com.tiegongji88.auto.parse

import com.tiegongji88.data.model.TxnKind

/**
 * 截图解析总入口：OCR 行 → 多单草稿。
 *
 * 路由顺序（按用户真实场景优先级）：
 * 1. 微信「支付消息」卡片流 → CardFlowParser（一屏多单）
 * 2. 微信账单列表页 → BillLayoutParser.parseList（一屏多单，±金额定方向）
 * 3. 账单详情页（大字金额）→ BillLayoutParser.parseDetail
 * 4. 其它支付成功/收银台/外卖订单页 → 拾账后处理（噪音剔除+区块拆分+规则快路径）
 * 5. 都不是 → 空列表（服务消息/风景照不出单）
 */
object ScreenshotPipeline {

    fun parse(lines: List<OcrLine>, contextYear: Int): List<ParsedDraft> {
        if (lines.isEmpty()) return emptyList()

        // 1) 微信支付消息卡片流：用原始行判定（卡片金额行置信度常低于 0.78，
        //    CardFlowParser 内部有自己的底线+形态校验）
        if (CardFlowParser.looksLikeFeed(lines)) {
            val drafts = CardFlowParser.parse(lines, contextYear)
            if (drafts.isNotEmpty()) return drafts
        }

        val kept = lines.filter { it.score >= OcrPostProcessor.MIN_LINE_SCORE }
        if (kept.isEmpty()) return emptyList()

        // 2) 账单列表页
        if (BillLayoutParser.looksLikeList(kept)) {
            val drafts = BillLayoutParser.parseList(kept, contextYear)
            if (drafts.isNotEmpty()) return drafts
        }

        // 3) 账单详情页：带符号两位小数金额行 + 详情页标题特征。
        //    详情页里带符号独立金额行只有头部实付金额（订单金额/优惠无符号或带标签），
        //    「大字」筛选交给 parseDetail 的相对行高逻辑。
        val hasSignedAmount = kept.any { l ->
            Regex("""^[+-][0-9][0-9,]*\.[0-9]{2}$""").matches(l.text.trim())
        }
        if (hasSignedAmount && BillLayoutParser.looksLikeDetail(kept)) {
            BillLayoutParser.parseDetail(kept, contextYear)?.let { return listOf(it) }
        }

        // 4) 通用兜底：拾账后处理 + 规则快路径（拿不准出待填草稿，不静默丢）
        return genericParse(kept, contextYear)
    }

    /** 通用路径：噪音剔除 → 实付锚拆块 → 每块规则快路径。 */
    internal fun genericParse(kept: List<OcrLine>, contextYear: Int): List<ParsedDraft> {
        val trimmed = OcrPostProcessor.trimNoiseTail(kept)
        if (trimmed.isEmpty()) return emptyList()
        val text = trimmed.joinToString("\n") { it.text }

        // 收入信号（收款到账/已收钱/红包入账）：整页按收入出一单
        val income = listOf("收款到账", "已收钱", "收钱成功", "收款成功", "已存入零钱").any { it in text }
        // 支出/收入的明确动作词都没有 → 不是账单页（聊天/服务消息/风景照）
        val expense = listOf(
            "支付成功", "付款成功", "已支付", "实付", "付款金额", "支付金额", "转账成功",
            "账单详情", "交易详情", "订单详情", "消费详情", "交易成功", "扣款",
        ).any { it in text }
        if (!income && !expense) return emptyList()

        val blocks = OcrPostProcessor.splitOrderBlocks(trimmed)
        val kind = if (income && !expense) TxnKind.INCOME else TxnKind.EXPENSE
        return blocks.mapNotNull { block ->
            val draft = RulesFastPath.tryBuild(block, contextYear, kind = kind)
            // 连金额候选都没有且块里没有账单动作词 → 这块不是账单（导航残留等）
            val blockText = block.joinToString("\n") { it.text }
            val hasSignal = listOf("¥", "￥", "实付", "付款", "支付", "收款").any { it in blockText }
            if (draft.amountCents == null && !hasSignal) null else draft
        }
    }
}