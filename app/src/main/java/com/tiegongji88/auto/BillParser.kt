package com.tiegongji88.auto

import com.tiegongji88.core.Money
import com.tiegongji88.data.model.PayApp
import com.tiegongji88.data.model.TxnKind
import java.security.MessageDigest

/** 从一段文字里解析出来的账单线索。金额没认出来时为 null，交给用户或云端补。 */
data class ParsedBill(
    val kind: TxnKind,
    val amountCents: Long?,
    val merchant: String,
    val note: String,
    val payApp: PayApp,
    val suggestedCategoryName: String?,
    val confident: Boolean,
)

/**
 * 本地解析规则。设计原则：
 * - 宁可说"没认出来"，也不猜一个错金额（confident=false 时界面会提示核对）
 * - 只认支付/收款这类明确场景，导航词和广告词一律不当账单
 * - 规则按 App 分开，一个 App 改版不影响其它三个
 */
object BillParser {

    /** 这些词出现在标题里说明不是账单通知，直接丢。 */
    private val noiseTitles = listOf(
        "验证码", "登录", "安全", "更新", "升级", "活动", "优惠", "领取", "抽奖",
        "邀请", "好友", "消息", "评论", "点赞", "关注", "直播", "视频", "推荐",
    )

    /** 支出信号词。 */
    private val expenseSignals = listOf(
        "支付成功", "付款成功", "已支付", "支付￥", "支付¥", "消费", "扣款",
        "转出", "转账成功", "发红包", "已付款", "购买成功", "下单成功", "还款成功", "充值成功",
        "实付", "实际支付", "付款金额", "支付金额",
    )

    /**
     * 弱支出信号：账单/订单详情页常只有这些词，没有"支付成功"。
     * 只在截图解析里用作兜底，且会标记"不确定"让用户核对方向——
     * 通知通道不用它，免得把普通订单推送当成账单。
     */
    private val weakExpenseSignals = listOf(
        "账单详情", "消费详情", "交易详情", "订单详情", "支付详情", "交易成功",
    )

    /**
     * 收入信号词。注意不能放裸的"收款"——"收款方 王五"是标签，
     * 表示我付钱给王五，方向恰好相反。这里只放明确表示钱进来的说法。
     */
    private val incomeSignals = listOf(
        "收款到账", "已收钱", "收钱成功", "收款成功", "收到红包", "收红包",
        "转入", "退款", "到账", "已存入零钱", "收益",
    )

    /** 判断方向前先把这些标签词抹掉，免得"收款方/付款方"误导方向判断。 */
    private val labelWords = listOf(
        "收款方", "付款方", "收款人", "付款人", "收款账户", "付款账户", "收款方式", "付款方式", "支付方式",
    )

    /** 从文字里抓金额：优先带货币符号的，其次"金额/实付"后面的数字。 */
    private val amountPatterns = listOf(
        Regex("""[¥￥]\s*([0-9][0-9,]*\.?[0-9]{0,2})"""),
        Regex("""(?:金额|实付|实付款|支付金额|付款金额|收款金额|转账金额|消费金额)[:：\s]*([0-9][0-9,]*\.?[0-9]{0,2})"""),
        Regex("""(?:支付|付款|收款|消费|转出|转入)\s*([0-9][0-9,]*\.[0-9]{2})\s*元?"""),
        Regex("""([0-9][0-9,]*\.[0-9]{2})\s*元"""),
    )

    /** 商家/对方的名字：这些标签后面跟的就是。 */
    private val merchantPatterns = listOf(
        Regex("""(?:商户全称|商户名称|收款方|付款方|收款人|对方|商家|门店)[:：\s]*([^\n\r,，。;；]{1,30})"""),
        Regex("""(?:向|给)\s*([^\n\r,，。;；]{1,20}?)\s*(?:付款|转账|支付)"""),
        Regex("""([^\n\r,，。;；]{1,20}?)\s*(?:的红包)"""),
    )

    fun extractAmount(text: String): Long? {
        for (pattern in amountPatterns) {
            val match = pattern.find(text) ?: continue
            val cents = Money.parseYuanToCents(match.groupValues[1]) ?: continue
            if (cents > 0) return cents
        }
        return null
    }

    fun extractMerchant(text: String): String {
        for (pattern in merchantPatterns) {
            val match = pattern.find(text) ?: continue
            val name = match.groupValues[1].trim()
                .trimEnd(':', '：', '-', '·')
                .trim()
            if (name.isNotBlank() && name.length <= 30 && !name.all { it.isDigit() }) return name
        }
        return ""
    }

    /**
     * 判断收支方向。先抹掉标签词（"收款方"不是"收款"），
     * 再看动作词。收入信号优先——"收款到账"里也有"到账"，别重复判。
     */
    fun detectKind(text: String): TxnKind? = detectKindInternal(text, allowWeak = false)

    /**
     * 截图专用：允许用弱信号兜底。账单详情页常没有"支付成功"字样，
     * 只有"账单详情"+"金额"，这时按支出处理但上层要标记不确定。
     */
    fun detectKindLenient(text: String): TxnKind? = detectKindInternal(text, allowWeak = true)

    private fun detectKindInternal(text: String, allowWeak: Boolean): TxnKind? {
        var cleaned = text
        labelWords.forEach { cleaned = cleaned.replace(it, "") }

        val hasIncome = incomeSignals.any { cleaned.contains(it) }
        val hasExpense = expenseSignals.any { cleaned.contains(it) }
        return when {
            hasIncome && !hasExpense -> TxnKind.INCOME
            hasExpense && !hasIncome -> TxnKind.EXPENSE
            // 两者都有：看谁先出现，通常标题里的更准
            hasIncome && hasExpense -> {
                val firstIncome = incomeSignals.mapNotNull { s -> cleaned.indexOf(s).takeIf { it >= 0 } }.minOrNull() ?: Int.MAX_VALUE
                val firstExpense = expenseSignals.mapNotNull { s -> cleaned.indexOf(s).takeIf { it >= 0 } }.minOrNull() ?: Int.MAX_VALUE
                if (firstIncome <= firstExpense) TxnKind.INCOME else TxnKind.EXPENSE
            }
            // 强信号都没有：截图场景下用弱信号兜底（详情页）
            allowWeak && weakExpenseSignals.any { cleaned.contains(it) } -> TxnKind.EXPENSE
            else -> null
        }
    }

    /** 关键词猜分类。猜不中返回 null，让用户自己选。 */
    fun guessCategory(text: String, kind: TxnKind): String? {
        if (kind == TxnKind.INCOME) {
            return when {
                text.contains("退款") -> "退款"
                text.contains("红包") -> "红包"
                text.contains("工资") || text.contains("薪") -> "工资"
                text.contains("收益") || text.contains("理财") || text.contains("利息") -> "理财"
                text.contains("奖金") -> "奖金"
                else -> null
            }
        }
        return when {
            text.containsAny("美团", "外卖", "饿了么", "餐", "饭", "美食", "咖啡", "奶茶", "小吃", "火锅") -> "餐饮"
            text.containsAny("滴滴", "打车", "出行", "地铁", "公交", "加油", "停车", "高铁", "火车", "机票", "单车") -> "交通"
            text.containsAny("抖音", "淘宝", "京东", "拼多多", "天猫", "商城", "购物", "超市", "便利店") -> "购物"
            text.containsAny("话费", "流量", "移动", "联通", "电信", "宽带") -> "通讯"
            text.containsAny("房租", "物业", "水费", "电费", "燃气", "租金") -> "住房"
            text.containsAny("医院", "药", "诊所", "体检", "挂号") -> "医疗"
            text.containsAny("电影", "游戏", "会员", "视频", "音乐", "娱乐", "KTV") -> "娱乐"
            text.containsAny("学费", "书", "课程", "培训", "教育") -> "学习"
            text.containsAny("红包", "转账", "礼金", "随礼") -> "人情"
            else -> null
        }
    }

    private fun String.containsAny(vararg words: String): Boolean = words.any { contains(it) }

    /**
     * 解析一条通知。title + text 合起来看——微信常把金额放在 text，商家放在 title。
     * 返回 null 表示"这不是账单通知"，直接忽略。
     */
    fun parseNotification(packageName: String, title: String?, body: String?): ParsedBill? {
        val payApp = PayApp.fromPackage(packageName)
        if (payApp == PayApp.UNKNOWN) return null

        val combined = listOfNotNull(title?.trim(), body?.trim())
            .filter { it.isNotBlank() }
            .joinToString("\n")
        if (combined.isBlank()) return null

        // 标题里的噪音词直接排除（验证码、活动推送之类）
        val titleText = title.orEmpty()
        if (noiseTitles.any { titleText.contains(it) }) return null

        val kind = detectKind(combined) ?: return null
        val amount = extractAmount(combined)
        val merchant = extractMerchant(combined)
        val category = guessCategory(combined, kind)

        return ParsedBill(
            kind = kind,
            amountCents = amount,
            merchant = merchant,
            note = "",
            payApp = payApp,
            suggestedCategoryName = category,
            // 金额和方向都有才算有把握；缺金额就让用户核对
            confident = amount != null && amount > 0,
        )
    }

    /**
     * 防重复指纹。同一笔支付的通知可能重复推送，或者读屏和通知两条通道都抓到，
     * 靠这个指纹保证只记一次。
     *
     * 用「App + 方向 + 金额 + 商家 + 5分钟时间桶」——
     * 时间桶让同一笔的重复事件落在同一格，又不会把隔了很久的两笔相同金额误合并。
     */
    fun fingerprint(
        payApp: PayApp,
        kind: TxnKind,
        amountCents: Long?,
        merchant: String,
        timestampMillis: Long,
        bucketMillis: Long = 30 * 60 * 1000L,
    ): String {
        val bucket = timestampMillis / bucketMillis
        val raw = "${payApp.packageName}|${kind.name}|${amountCents ?: -1}|${merchant.trim()}|$bucket"
        return sha256(raw).take(32)
    }

    /**
     * 内容指纹（读屏通道）：SHA-256(来源|清洗后全文)。
     * 同一页面反复触发事件 → 同指纹只出一次草稿；配合服务里的 30 分钟 TTL 记忆，
     * 过了 TTL 的同内容页面允许再次提醒（用户可能删过草稿想重记）。
     */
    fun pageFingerprint(packageName: String, cleanedText: String): String =
        sha256("$packageName|$cleanedText")

    /** 内容指纹（截图多单）：来源（图片哈希+序号）+ 账单要素，不含时间——同图重导天然去重。 */
    fun contentFingerprint(
        source: String,
        kind: TxnKind,
        amountCents: Long?,
        merchant: String,
        dateIso: String,
    ): String = sha256("$source|${kind.name}|${amountCents ?: -1}|${merchant.trim()}|$dateIso")

    /** 图片字节 SHA-256（截图导入队列去重：同哈希跳过）。 */
    fun imageContentHash(bytes: ByteArray): String = sha256(bytes)

    private fun sha256(input: String): String = sha256(input.toByteArray(Charsets.UTF_8))

    private fun sha256(input: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input)
        return digest.joinToString("") { "%02x".format(it) }
    }
}