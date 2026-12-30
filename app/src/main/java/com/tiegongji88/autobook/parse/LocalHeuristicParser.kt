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
 *
 * v0.7.3（真机实拍支付宝支付结果页原文后修正）：
 * 支付宝「支付成功」结果页的文本长这样（原文已脱敏，仅结构）：
 *   支付成功¥1.00 / 支付成功 / 1.00 / 帆芯电子 / ¥1.00 / 付款方式 / 广发银行储蓄卡(1105) / 回首页
 * 所以：
 * - 商户名是**没有标签的独立一行**（"帆芯电子"），之前只认「收款方/商户 xxx」这种带标签的行；
 * - 「付款方式」曾被「付款方」前缀误命中，截出「式」这种垃圾商户名；
 * - 「付款方式」和它的值分两行，之前 accountHint 取不到；
 * - 分类：没有现成字段，用商户名/文本关键词猜一个（电子→购物），猜不到才回退「其他」。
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
        val category = chooseCategory(request.scene, merchant, text)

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

    // ---------- 商户 ----------

    /**
     * 带标签的商户行。标签后面必须是 冒号 / 空白 / 行尾，
     * 否则「付款方式」会被「付款方」前缀命中、截出「式」这种垃圾（v0.7.2 真机实测踩过的坑）。
     */
    private val merchantRegex = Regex(
        "^\\s*(收款方名称|收款方|收款人|付款方|商户名称|商户全称|商户|商家|转账给|转给|付款给|商品说明|商品)(?:\\s*[:：]\\s*|\\s+|$)(\\S.*)$"
    )

    /** 无标签商户候选行的黑名单关键词：带这些词的行一定不是商户名。 */
    private val merchantNoiseKeywords = listOf(
        "支付成功", "付款成功", "交易成功", "收款成功", "已支付", "已付款", "已收款", "成功",
        "支付方式", "付款方式", "扣款方式", "余额", "零钱", "银行", "储蓄卡", "信用卡", "花呗",
        "查看详情", "查看账单", "回首页", "完成", "返回", "联系收款方", "未读", "详情", "告诉",
        "服务推荐", "优惠", "立减", "抵扣", "红包", "积分", "手续费", "订单", "交易单号",
        "支付", "付款", "收款", "转账", "来自", "系统消息", "账单", "首页",
        // v0.7.4：微信会话列表/支付结果页里的“不是店名”的行
        "浮窗", "文件传输助手", "订阅号", "服务号", "公众号", "微信团队", "已登录平板",
        "折叠", "置顶", "实付", "应付", "下单", "时间", "单号", "编号", "流水", "广告",
    )

    /** 纯金额行：¥1.00 / -12.00 / 1,234.5元 → 不是商户名。 */
    private val amountOnlyRegex = Regex("^[-+]?\\s*[¥￥]?\\s*[0-9][0-9,]*(?:\\.\\d{1,2})?\\s*元?$")

    private fun extractMerchant(text: String): String {
        for (line in text.lines()) {
            val m = merchantRegex.matchEntire(line) ?: continue
            val value = m.groupValues[2].trim()
            if (value.isNotEmpty()) return value
        }
        // 没有带标签的商户行 → 从“裸行”里找（支付宝支付成功页就是这种：金额下面单独一行店名）
        return extractBareMerchant(text)
    }

    private fun extractBareMerchant(text: String): String {
        for (raw in text.lines()) {
            val line = raw.trim()
            if (line.length !in 2..24) continue
            // 以冒号结尾的是“标签行”（如「实付：」「商户名称：」），不是店名
            if (line.endsWith("：") || line.endsWith(":")) continue
            if (amountOnlyRegex.matches(line)) continue
            if (line.any { it == '¥' || it == '￥' }) continue
            if (merchantNoiseKeywords.any { line.contains(it) }) continue
            // 至少有一个汉字或字母，避免纯符号
            if (line.none { it.isLetter() }) continue
            // 带数字和括号的通常是卡号/单号（"储蓄卡(1105)"），跳过
            // 含数字的行一律不当商户名（"实付 12.5"、"储蓄卡(1105)"、"订单 99.99" 都不是店名）
            if (line.any { it.isDigit() }) continue
            return line
        }
        return ""
    }

    // ---------- 付款方式 ----------

    private val accountHintRegex = Regex("^\\s*(支付方式|付款方式|扣款方式)\\s*[:：]?\\s*(.*)$")

    private fun extractAccountHint(text: String): String {
        val lines = text.lines()
        for ((index, line) in lines.withIndex()) {
            val m = accountHintRegex.matchEntire(line) ?: continue
            val sameLine = m.groupValues[2].trim()
            if (sameLine.isNotEmpty()) return sameLine
            // 「付款方式」和它的值分两行（支付宝支付成功页）：取下一行
            val next = lines.getOrNull(index + 1)?.trim().orEmpty()
            if (next.isNotEmpty()) return next
        }
        return ""
    }

    // ---------- 分类 ----------

    /** 消费/付款场景按「商户名 + 文本」关键词猜一个常用分类；猜不到才回退场景默认（其他）。 */
    private val categoryKeywords: List<Pair<String, List<String>>> = listOf(
        "餐饮" to listOf(
            "餐", "饭", "面", "粉", "火锅", "烧烤", "串", "麻辣烫", "米线", "烤肉", "牛排", "披萨", "汉堡", "炸鸡",
            "小吃", "快餐", "咖啡", "奶茶", "茶饮", "饮品", "酒楼", "食堂", "外卖", "烘焙", "蛋糕", "面包",
            "甜品", "糖水", "凉茶", "点心", "茶楼", "酒家", "饭店", "美食", "早餐", "食府", "食店", "小馆",
            "菜馆", "大排档", "烧腊", "烧鹅", "烧鸭", "叉烧", "卤味", "粤菜", "粥", "水果", "零食", "茶餐厅",
        ),
        "交通" to listOf("加油", "石化", "石油", "停车", "公交", "地铁", "打车", "滴滴", "出行", "高速", "etc", "铁路", "12306", "机票", "航空", "车票", "洗车", "修车", "单车"),
        "购物" to listOf("电子", "数码", "手机", "电脑", "超市", "便利", "商场", "百货", "服装", "鞋", "商城", "淘宝", "京东", "拼多多", "旗舰店", "专卖", "批发", "商贸", "贸易", "电器", "家居", "眼镜"),
        "日用" to listOf("日用", "五金", "理发", "剪发", "干洗", "洗衣", "快递", "物流", "打印", "文具"),
        "住房" to listOf("房租", "物业", "水费", "电费", "燃气费", "租房", "水电"),
        "通讯" to listOf("移动", "联通", "电信", "话费", "宽带", "流量"),
        "娱乐" to listOf("电影", "影城", "ktv", "游戏", "视频", "音乐", "网吧", "密室", "剧本", "会员"),
        "医疗" to listOf("药", "医院", "诊所", "体检", "口腔", "牙科", "康复"),
        "学习" to listOf("教育", "培训", "书店", "课程", "学费", "考试", "报名", "驾校"),
        "宠物" to listOf("宠物", "猫粮", "狗粮"),
    )

    private fun guessCategory(input: String): String? {
        if (input.isBlank()) return null
        val lower = input.lowercase()
        for ((category, keywords) in categoryKeywords) {
            if (keywords.any { lower.contains(it) }) return category
        }
        return null
    }

    private fun chooseCategory(scene: SceneType, merchant: String, text: String): String {
        if (scene == SceneType.ALIPAY_PAY || scene == SceneType.WECHAT_PAY) {
            guessCategory(merchant)?.let { return it }
            guessCategory(text)?.let { return it }
        }
        return defaultCategory(scene)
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
        SceneType.ALIPAY_PAY, SceneType.WECHAT_PAY -> "其他"
    }

    companion object {
        /** 上限 1e9 元 = 1e11 分。超出视为脏数据丢弃。 */
        private const val MAX_CENTS = 100_000_000_000L
    }
}