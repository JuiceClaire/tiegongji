package com.tiegongji88.auto.parse

import com.tiegongji88.data.model.TxnKind

/**
 * 账单详情页 / 账单列表页解析器（按行坐标做版面判断，不靠关键词瞎猜）。
 *
 * 详情页（research/ocr_out/02、04、07、08）：
 *   示例电子商户        ← 商户 = 大字金额上方最近的内容行
 *   -4.99           ← 大字负数金额 = 实付（-4.99 → 499 分支出）
 *   订单金额 5.00   ← 原价，绝不能当实付
 *   支付时间 2026-12-15 20:32:16  ← 日期
 *
 * 列表页（research/ocr_out/06）：每行 商户(左) + ±金额(右) + 日期(下一行)，
 * 一屏拆多单；+55.00 = 收入。页头「支出￥398.56/收入￥55.00」是汇总，不是账单。
 */
object BillLayoutParser {

    /** 独立带符号金额行：-4.99 / +50.00 / -100.00（列表页金额恒带符号）。 */
    private val SIGNED_AMOUNT = Regex("""^[+-][0-9][0-9,]*\.[0-9]{2}$""")

    /** 无符号两位小数行（微信详情页负号偶被 OCR 丢掉：「15.40」）。 */
    private val UNSIGNED_AMOUNT = Regex("""^[0-9][0-9,]*\.[0-9]{2}$""")

    /** 完整日期行（可带前缀标签）。 */
    private val DATE_LINE = Regex("""(?:支付时间|付款时间|交易时间|创建时间)?\s*(20\d{2}[-/年]\d{1,2}[-/月]\d{1,2}日?)""")

    /** 列表页日期行：12月12日15:40。 */
    private val LIST_DATE = Regex("""^\d{1,2}月\d{1,2}日\s*\d{1,2}:\d{2}$""")

    /** 详情页标题特征。 */
    fun looksLikeDetail(lines: List<OcrLine>): Boolean =
        lines.any {
            val t = it.text.replace(" ", "")
            t == "账单详情" || t == "交易详情" || t == "账单" || t == "当前状态"
        }

    /**
     * 「大字」判定用相对行高：金额行高 ≥ 1.4×全页中位行高。
     * 不用绝对像素——App 里截图会缩到最长边 1600，绝对阈值在不同分辨率下会漂。
     */
    internal fun bigAmountMinHeight(lines: List<OcrLine>): Float {
        val heights = lines.map { it.bottom - it.top }.filter { it > 0f }.sorted()
        if (heights.isEmpty()) return 50f
        val median = heights[heights.size / 2]
        return maxOf(24f, median * 1.4f)
    }

    /** 列表页标题特征：有「筛选交易/查找交易/收支统计」工具条 + 月份汇总行。 */
    fun looksLikeList(lines: List<OcrLine>): Boolean {
        val tool = lines.count {
            val t = it.text.replace(" ", "")
            t.startsWith("筛选交易") || t.startsWith("查找交易") || t.startsWith("收支统计")
        }
        val summary = lines.any { it.text.contains("支出￥") || it.text.contains("支出¥") }
        return tool >= 2 && summary
    }

    // ---------- 详情页 ----------

    /**
     * 大字金额 = 行高最大的金额形态行。找它上方最近的内容行当商户，
     * 「支付时间/付款时间」行（同行右侧或下一行）取日期。
     */
    fun parseDetail(lines: List<OcrLine>, contextYear: Int): ParsedDraft? {
        val kept = lines.filter { it.score >= OcrPostProcessor.MIN_LINE_SCORE }
        if (kept.isEmpty()) return null
        val bigMin = bigAmountMinHeight(kept)

        // 候选金额行：负号形态优先；正号是收入；无符号两位小数且行高够大也算（负号被 OCR 丢）
        data class Cand(val line: OcrLine, val cents: Long, val kind: TxnKind, val height: Float)
        val cands = kept.mapNotNull { l ->
            val t = l.text.trim()
            val h = l.bottom - l.top
            when {
                SIGNED_AMOUNT.matches(t) -> {
                    val v = yuanToCents(OcrPostProcessor.normalizeAmount(t)) ?: return@mapNotNull null
                    Cand(l, kotlin.math.abs(v), if (t.startsWith("+")) TxnKind.INCOME else TxnKind.EXPENSE, h)
                }
                UNSIGNED_AMOUNT.matches(t) && h >= bigMin -> {
                    val v = yuanToCents(OcrPostProcessor.normalizeAmount(t)) ?: return@mapNotNull null
                    // 无符号大字金额按支出处理但标记需核对（负号可能丢了）
                    Cand(l, v, TxnKind.EXPENSE, h)
                }
                else -> null
            }
        }
        // 行高最大者 = 页面头部大字实付金额；同高取靠上的
        val big = cands.maxWithOrNull(compareBy({ it.height }, { -it.line.top })) ?: return null
        val unsigned = !SIGNED_AMOUNT.matches(big.line.text.trim())

        // 商户：大字金额上方最近的内容行（跳过状态栏/标题/导航）
        val above = kept
            .filter { it.bottom <= big.line.top + 4f }
            .sortedWith(compareByDescending<OcrLine> { it.top }.thenBy { it.left })
        var merchant = ""
        for (l in above) {
            val t = OcrPostProcessor.cleanLineText(l.text)
            if (t.isEmpty() || isDetailChrome(t)) continue
            merchant = t
            break
        }

        // 日期：优先「支付时间/付款时间」标签行（值在同行或右侧/下一行），退整页第一个完整日期
        val dateIso = findLabeledDate(kept, contextYear)
            ?: kept.firstNotNullOfOrNull { l ->
                DATE_LINE.find(l.text)?.let { OcrPostProcessor.normalizeDate(it.groupValues[1], contextYear)?.take(10) }
            }

        val category = MerchantMatcher.matchDetail(
            listOfNotNull(merchant.takeIf { it.isNotEmpty() }) + kept.map { it.text },
            RulesFastPath.merchantAliases(),
        )?.category ?: CardFlowParser.guessCategoryFromMerchant(merchant)

        return ParsedDraft(
            kind = big.kind,
            amountCents = big.cents,
            merchant = merchant,
            dateIso = dateIso,
            suggestedCategoryName = category,
            needsReview = unsigned || dateIso == null,
            sourceLines = kept.filter {
                it.top >= big.line.top - 160f && it.top <= big.line.top + 600f
            }.map { it.text },
        )
    }

    /** 详情页页头/导航/状态栏文字，不是商户。 */
    private fun isDetailChrome(text: String): Boolean {
        val t = text.replace(" ", "")
        if (t in setOf("账单详情", "全部账单", "账单", "交易详情", "更多", "返回", "交易成功", "支付成功", "当前状态")) return true
        // 状态栏：时间|网速@ 形态（半夜12:031 43.6K/s @ Z）
        if (Regex("""\d{1,2}:\d{2}.*[KkMm]?/?s""").containsMatchIn(t)) return true
        if (t.contains("K/s") || t.contains("KB/s")) return true
        return false
    }

    /** 「支付时间」标签行 → 同一水平带右侧的值行，或下一行。 */
    private fun findLabeledDate(lines: List<OcrLine>, contextYear: Int): String? {
        val labels = listOf("支付时间", "付款时间", "交易时间", "创建时间")
        val ordered = lines.sortedWith(compareBy({ it.top }, { it.left }))
        for ((i, l) in ordered.withIndex()) {
            val t = l.text.replace(" ", "")
            if (labels.none { t == it || t.startsWith(it) }) continue
            // 标签行自身带值（「支付时间2026-…」）
            DATE_LINE.find(l.text)?.let { m ->
                OcrPostProcessor.normalizeDate(m.groupValues[1], contextYear)?.let { return it.take(10) }
            }
            // 同一水平带右侧
            val band = ordered.filter {
                it !== l && kotlin.math.abs(it.top - l.top) <= 24f && it.left > l.right - 8f
            }
            for (v in band) {
                OcrPostProcessor.normalizeDate(v.text, contextYear)?.let { return it.take(10) }
            }
            // 下一行
            ordered.getOrNull(i + 1)?.let { next ->
                OcrPostProcessor.normalizeDate(next.text, contextYear)?.let { return it.take(10) }
            }
        }
        return null
    }

    // ---------- 列表页 ----------

    /**
     * 每行账单：右侧带符号金额 + 同一水平带左侧商户 + 下方日期行。
     * 页头「支出￥398.56」等汇总行（¥ 形态、无符号独立金额）天然不匹配。
     */
    fun parseList(lines: List<OcrLine>, contextYear: Int): List<ParsedDraft> {
        val kept = lines
            .filter { it.score >= OcrPostProcessor.MIN_LINE_SCORE }
            .sortedWith(compareBy({ it.top }, { it.left }))
        if (kept.isEmpty()) return emptyList()

        val drafts = mutableListOf<ParsedDraft>()
        val amounts = kept.filter { SIGNED_AMOUNT.matches(it.text.trim()) }
        for ((idx, amt) in amounts.withIndex()) {
            val t = amt.text.trim()
            val cents = kotlin.math.abs(yuanToCents(OcrPostProcessor.normalizeAmount(t)) ?: continue)
            val kind = if (t.startsWith("+")) TxnKind.INCOME else TxnKind.EXPENSE

            // 商户：同一水平带（top 差 ≤ 半个行高）里最靠左的行（跳过左侧小图标文字）
            val band = kept.filter {
                it !== amt && kotlin.math.abs(it.top - amt.top) <= (amt.bottom - amt.top) * 0.6f &&
                    it.right < amt.left
            }.sortedBy { it.left }
            // 图标列文字（x < 200 的短词，如「示例影城」logo）跳过：取离金额最近的内容行
            val merchantLine = band.lastOrNull { (it.right - it.left) >= 60f } ?: band.lastOrNull()
            val merchant = merchantLine?.let { OcrPostProcessor.cleanLineText(it.text) }.orEmpty()

            // 日期：金额行下方、下一条金额行之前的「M月D日H:MM」行
            val nextTop = amounts.getOrNull(idx + 1)?.top ?: Float.POSITIVE_INFINITY
            val dateLine = kept.firstOrNull {
                it.top > amt.bottom - 4f && it.top < nextTop && LIST_DATE.matches(it.text.trim())
            }
            val dateIso = dateLine?.let { OcrPostProcessor.normalizeDate(it.text.trim(), contextYear)?.take(10) }

            val income = kind == TxnKind.INCOME
            val category = when {
                income && merchant.contains("红包") -> "红包"
                income && merchant.contains("退款") -> "退款"
                else -> MerchantMatcher.matchDetail(
                    listOf(merchant), RulesFastPath.merchantAliases(),
                )?.category ?: CardFlowParser.guessCategoryFromMerchant(merchant)
            }

            drafts.add(
                ParsedDraft(
                    kind = kind,
                    amountCents = cents,
                    merchant = merchant,
                    dateIso = dateIso,
                    suggestedCategoryName = category,
                    needsReview = dateIso == null,
                    sourceLines = listOfNotNull(merchantLine?.text, amt.text, dateLine?.text),
                )
            )
        }
        return drafts
    }
}