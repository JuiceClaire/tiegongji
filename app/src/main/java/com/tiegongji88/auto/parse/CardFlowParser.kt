package com.tiegongji88.auto.parse

import com.tiegongji88.data.model.TxnKind

/**
 * 微信「支付消息」卡片流解析器（用户真实场景：一屏多张支付卡片）。
 *
 * 卡片结构（取自真实截图 OCR 行，research/ocr_out/01、03）：
 *   示例生活超市1        ← 商户（锚上方第 2 行）
 *   12月12日下午4:01     ← 时间（锚上方第 1 行，缺年用当前年兜底）
 *   付款成功             ← 卡片锚
 *   ￥21.32              ← 金额（锚下方第一个 ¥/￥ 行）
 *   查看详情>
 *   付款方式 / 抵扣金额 / 本次奖励 / 服务推荐 / +10积分… ← 噪音区
 *   （下一张卡的商户行）
 *
 * 一屏拆多单：每个「付款成功」锚出一单。没有锚（服务消息页，如示例医保审核提醒）
 * 一单都不出——这是负样本闸门。
 */
object CardFlowParser {

    /**
     * 卡片流置信底线：比通用 0.78 低。微信支付卡片的大字金额/店名行
     * 置信度常在 0.75~0.80（真机 ￥5.49=0.777、示例零食量贩=0.75），
     * 用 0.78 硬门槛会丢金额/店名。形态校验（¥金额行/时间行/锚行）兜住质量。
     */
    private const val FEED_MIN_SCORE = 0.6f

    /** 卡片锚：整行就是「付款成功/支付成功」（详情页里它跟在「当前状态」后面，不会误当锚）。 */
    private fun isCardAnchor(line: OcrLine): Boolean {
        val t = line.text.replace(" ", "")
        return t == "付款成功" || t == "支付成功"
    }

    /** 时间行形态：「12月12日下午4:01」「12月10日16:51」「星期二晚上8:32」「昨天晚上7:14」。 */
    private val FEED_TIME = Regex(
        """^(?:(\d{1,2})月(\d{1,2})日|星期[一二三四五六日天]|昨天|今天|前天)(?:凌晨|早上|上午|中午|下午|晚上)?\s*\d{1,2}:\d{2}$"""
    )

    /** 货币金额行：整行 ¥/￥+数字（卡片大字金额）。 */
    private val CURRENCY_LINE = Regex("""^[¥￥]\s*[0-9][0-9,]*\.?[0-9]{0,2}$""")

    /** 卡片下方噪音区关键词：金额搜索遇到这些行就停，防止把下一张卡/运营位金额算进来。 */
    private val NOISE_ZONE = listOf(
        "抵扣金额", "本次奖励", "服务推荐", "支付...", "支付…", "积分", "去领取", "去看看",
        "限时领", "查看此银行卡余额", "本月支出", "统计支出", "大额消费", "自动扣款",
        "花呗付款", "分期付款", "联系收款方", "付款方式",
    )

    /** 页面特征：有「支付消息」标题且至少一个卡片锚。 */
    fun looksLikeFeed(lines: List<OcrLine>): Boolean {
        val hasTitle = lines.any { it.text.replace(" ", "") == "支付消息" }
        return hasTitle && lines.any { isCardAnchor(it) }
    }

    /**
     * 拆卡片。每张卡：商户=锚上方最近的非时间行（跳过时间行）；
     * 时间=锚上方最近的时间行（「星期X/昨天」相对日期解析不出 → dateIso=null 由上层兜底）；
     * 金额=锚下方第一个 ¥ 行（遇到下一张卡的锚/时间行或噪音区就停）。
     */
    fun parse(lines: List<OcrLine>, contextYear: Int): List<ParsedDraft> {
        // 卡片流不用 0.78 硬门槛：微信支付卡片的大字金额行置信度常在 0.78 上下
        // （真机 ￥4.99 = 0.777），滤掉会丢金额。改用「金额行形态 + 0.6 底线」，
        // 商户/时间行仍按 0.78 过滤（低分店名如「示例零食量贩」0.75 也保留——形态优先）。
        val ordered = lines
            .filter { it.score >= FEED_MIN_SCORE }
            .sortedWith(compareBy({ it.top }, { it.left }))
        if (ordered.isEmpty()) return emptyList()
        val anchors = ordered.indices.filter { isCardAnchor(ordered[it]) }
        if (anchors.isEmpty()) return emptyList()

        // 先扫每张卡的金额行（锚下方第一个 ¥ 行），供下一张卡定上边界
        val lastAmountTop = FloatArray(anchors.size)
        for ((k, ai) in anchors.withIndex()) {
            val nextAnchorTop = if (k + 1 < anchors.size) ordered[anchors[k + 1]].top else Float.POSITIVE_INFINITY
            var found = ordered[ai].top
            for (j in ai + 1 until ordered.size) {
                val l = ordered[j]
                if (l.top >= nextAnchorTop) break
                val t = l.text.trim()
                if (t.startsWith("查看详情")) continue
                if (FEED_TIME.matches(t)) break
                if (isNoise(t)) break
                if (CURRENCY_LINE.matches(t)) { found = l.top; break }
            }
            lastAmountTop[k] = found
        }

        val drafts = mutableListOf<ParsedDraft>()
        for ((k, ai) in anchors.withIndex()) {
            val anchor = ordered[ai]

            // ---- 商户 + 时间：锚上方、上一张卡金额行之后的行，从近往远找 ----
            // 边界用上一张卡的金额行（不是锚）：锚下方的运营位（红包待领取等）不属于本卡
            val searchFloor = if (k > 0) lastAmountTop[k - 1] else Float.NEGATIVE_INFINITY
            var merchant = ""
            var dateIso: String? = null
            var timeSeen = false
            for (j in ai - 1 downTo 0) {
                val l = ordered[j]
                if (l.top <= searchFloor) break
                val t = l.text.trim()
                if (FEED_TIME.matches(t)) {
                    if (!timeSeen) {
                        timeSeen = true
                        dateIso = OcrPostProcessor.normalizeDate(t, contextYear)?.take(10)
                    }
                    continue
                }
                if (t.isEmpty() || isNoise(t)) continue
                // 商户行：左侧对齐（卡片头像旁的店名），排除大字金额/按钮
                if (CURRENCY_LINE.matches(t)) continue
                merchant = OcrPostProcessor.cleanLineText(t)
                break
            }

            // ---- 金额：锚下方第一个 ¥ 行；遇到下一张卡的结构行或噪音区停止 ----
            val nextAnchorTop = if (k + 1 < anchors.size) ordered[anchors[k + 1]].top else Float.POSITIVE_INFINITY
            var amountCents: Long? = null
            for (j in ai + 1 until ordered.size) {
                val l = ordered[j]
                if (l.top >= nextAnchorTop) break
                val t = l.text.trim()
                if (t.startsWith("查看详情")) continue
                if (FEED_TIME.matches(t)) break // 下一张卡的时间行
                if (isNoise(t)) break
                if (CURRENCY_LINE.matches(t)) {
                    amountCents = yuanToCents(OcrPostProcessor.normalizeAmount(t))
                    break
                }
                // 商户形态行 = 下一张卡开始了（有些卡片没被截到锚）
                if (merchant.isNotEmpty() && t == merchant) break
            }

            val category = MerchantMatcher.matchDetail(
                listOfNotNull(merchant.takeIf { it.isNotEmpty() }),
                RulesFastPath.merchantAliases(),
            )?.category ?: guessCategoryFromMerchant(merchant)

            drafts.add(
                ParsedDraft(
                    kind = TxnKind.EXPENSE,
                    amountCents = amountCents,
                    merchant = merchant,
                    dateIso = dateIso,
                    suggestedCategoryName = category,
                    needsReview = amountCents == null,
                    sourceLines = ordered.subList(
                        maxOf(0, ai - 2),
                        minOf(ordered.size, ai + 3),
                    ).map { it.text },
                )
            )
        }
        return drafts
    }

    private fun isNoise(text: String): Boolean {
        val t = text.replace(" ", "")
        return NOISE_ZONE.any { it in t }
    }

    /** 字典没命中时按商户名里的通名词猜（超市/生鲜→购物等），猜不中留空让用户选。 */
    internal fun guessCategoryFromMerchant(merchant: String): String? = when {
        merchant.isEmpty() -> null
        merchant.contains("超市") || merchant.contains("生鲜") || merchant.contains("百货") ||
            merchant.contains("便利") -> "购物"
        merchant.contains("加油") || merchant.contains("速运") || merchant.contains("快递") ||
            merchant.contains("出行") || merchant.contains("打车") -> "交通"
        merchant.contains("影城") || merchant.contains("影院") || merchant.contains("电影") -> "娱乐"
        merchant.contains("餐") || merchant.contains("饭") || merchant.contains("小吃") ||
            merchant.contains("奶茶") || merchant.contains("咖啡") -> "餐饮"
        merchant.contains("药") || merchant.contains("医院") || merchant.contains("诊所") -> "医疗"
        else -> null
    }
}