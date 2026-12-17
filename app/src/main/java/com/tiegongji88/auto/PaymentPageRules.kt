package com.tiegongji88.auto

import com.tiegongji88.data.model.PayApp

/** 屏幕上抓到的一页内容。 */
data class PageContext(
    val packageName: String,
    val windowClass: String?,
    /** 按屏幕顺序收集的文字，已去重去导航词。 */
    val lines: List<String>,
) {
    val size: Int get() = lines.size
    private val joined: String by lazy { lines.joinToString("\n") }

    fun contains(text: String): Boolean = joined.contains(text)
    fun containsAny(vararg texts: String): Boolean = texts.any { joined.contains(it) }
    fun exact(text: String): Boolean = lines.any { it == text }
    fun exactAny(vararg texts: String): Boolean = texts.any { t -> lines.any { it == t } }
    fun last(): String? = lines.lastOrNull()
    fun hasAmount(): Boolean = joined.contains("¥") || joined.contains("￥")
}

/** 命中的页面规则。 */
data class PageRule(val id: String, val label: String)

/**
 * 支付页识别规则。
 *
 * 思路参考开源项目 fen（Apache-2.0）：先按包名过滤，再排除列表/入口页，
 * 最后按「页面类名 + 关键文字」判断是不是支付成功页。
 * 规则是我们自己实现的，按四个目标 App 裁剪。
 */
object PaymentPageRules {

    /**
     * 纯导航/装饰词（对齐 Momi 的黑名单口径）。这些词不参与指纹计算
     * （同一页反复刷新时它们可能变），但**保留在 lines 里**——
     * 因为"完成""返回商户"正是判断支付成功页的证据。
     */
    private val navigationWords = setOf(
        "返回", "关闭", "更多", "完成", "取消", "确定", "知道了", "查看详情",
        "微信", "支付宝", "美团", "抖音", "首页", "我的", "搜索", "设置",
        "客服", "帮助", "反馈", "分享", "刷新", "加载中", "请稍候",
        "返回商户", "返回商家", "去领取", "去看看", "限时领", "去兑换",
    )

    /** 导航词判定（读屏清洗/微信空白页检测用）。 */
    fun isNavigationWord(text: String): Boolean = text.trim() in navigationWords

    fun isWatched(packageName: String?): Boolean {
        if (packageName.isNullOrBlank()) return false
        return packageName in PayApp.watchedPackages || packageName.startsWith("com.ss.android.ugc")
    }

    /**
     * 清洗抓到的文字（对齐 Momi）：去空、去重、去超长、按「账单管理」截断
     * （支付宝详情页从这行起全是运营位），保持原顺序。
     * 导航词保留——它们是判断页面的证据，只在算指纹时排除。
     */
    fun cleanLines(raw: List<String>): List<String> {
        val seen = LinkedHashSet<String>()
        for (line in raw) {
            val t = line.trim()
            if (t.isEmpty()) continue
            if (t.length > 120) continue
            // 「账单管理」起是运营区（贴纸/兑换/推荐），后面的文字对账单零价值
            if (t == "账单管理") break
            seen.add(t)
        }
        return seen.toList()
    }

    /** 算指纹用的内容：剔掉导航词，避免同一页因按钮文案变化被判成两笔。 */
    fun contentForFingerprint(lines: List<String>): List<String> =
        lines.filter { it.trim() !in navigationWords }

    /**
     * 微信空白页检测：内容全空或只剩导航词 → 微信限制了读屏（真实场景：
     * 支付页对无障碍返回空节点）。上层据此发提示通知引导用户改用截图。
     */
    fun isBlankOrNavigationOnly(lines: List<String>): Boolean =
        contentForFingerprint(lines).all { it.isBlank() }

    // ---------- 微信页面类名（支付/红包/零钱通相关） ----------

    private val wechatPaymentClasses = setOf(
        "com.tencent.mm.plugin.remittance.ui.RemittanceUI",
        "com.tencent.mm.plugin.remittance.ui.RemittanceBusiUI",
        "com.tencent.mm.plugin.remittance.ui.RemittanceDetailUI",
        "com.tencent.mm.plugin.wallet_index.ui.OrderHandlerUI",
        "com.tencent.mm.plugin.wallet_index.ui.WalletBrandUI",
        "com.tencent.mm.plugin.offline.ui.WalletOfflineCoinPurseUI",
        "com.tencent.mm.plugin.wallet.balance.ui.WalletBalanceResultUI",
    )

    private val wechatRedPacketClasses = setOf(
        "com.tencent.mm.plugin.luckymoney.ui.LuckyMoneyReceiveUI",
        "com.tencent.mm.plugin.luckymoney.ui.LuckyMoneyNewReceiveUI",
        "com.tencent.mm.plugin.luckymoney.ui.LuckyMoneyDetailUI",
        "com.tencent.mm.plugin.luckymoney.ui.LuckyMoneyBusiDetailUI",
    )

    private val alipayPaymentClasses = setOf(
        "com.alipay.android.msp.ui.views.MspContainerActivity",
        "com.alipay.android.msp.ui.views.MspUniRenderActivity",
    )

    /** 列表页/入口页要排除——那些页面上也有金额，但不是"刚付了一笔"。 */
    fun isListOrEntryPage(page: PageContext): Boolean {
        val pkg = page.packageName
        return when {
            pkg == PayApp.WECHAT.packageName ->
                (page.exact("浮窗") && page.exact("搜索")) ||
                    (page.exact("全部明细") && page.exact("零钱通明细")) ||
                    (page.exact("零钱明细") && page.exact("全部明细"))

            pkg == PayApp.ALIPAY.packageName ->
                (page.exact("扫一扫") && page.exact("收付款")) ||
                    (page.exact("发红包") && page.exact("向TA转账"))

            pkg == PayApp.MEITUAN.packageName || pkg == PayApp.MEITUAN_TAKEOUT.packageName ->
                page.exact("交易记录") && page.exact("筛选") &&
                    (page.exact("选择月份") || page.exact("全部账单") || page.exact("收支统计"))

            pkg.startsWith("com.ss.android.ugc") ->
                page.exact("交易记录") && page.exact("筛选") &&
                    (page.exact("选择月份") || page.contains("支出¥") || page.contains("收入¥"))

            else -> false
        }
    }

    /** 命中哪条规则；null 表示这页不是账单页。 */
    fun match(page: PageContext): PageRule? {
        if (!isWatched(page.packageName)) return null
        if (isListOrEntryPage(page)) return null
        if (page.size < 2) return null

        val pkg = page.packageName
        val cls = page.windowClass.orEmpty()

        return when {
            pkg == PayApp.WECHAT.packageName -> when {
                cls in wechatRedPacketClasses ||
                    (page.contains("的红包") &&
                        page.containsAny("已存入零钱", "个红包共", "未领取的红包")) ->
                    PageRule("wechat_red_packet", "微信红包")

                page.contains("收款详情") && !page.contains("群收款") ->
                    PageRule("wechat_receipt", "微信收款")

                cls in wechatPaymentClasses ->
                    PageRule("wechat_payment", "微信支付")

                page.contains("支付成功") &&
                    page.containsAny("完成", "返回商家") &&
                    !page.containsAny("单号", "浮窗", "查看账单详情") ->
                    PageRule("wechat_payment", "微信支付")

                page.containsAny("支付方式", "付款方式") &&
                    page.containsAny("使用密码", "使用指纹", "更改") ->
                    PageRule("wechat_payment", "微信支付")

                else -> null
            }

            pkg == PayApp.ALIPAY.packageName -> when {
                page.contains("转账成功") -> PageRule("alipay_transfer", "支付宝转账")

                page.containsAny("账单详情", "余额明细详情") ||
                    (page.contains("收款详情") && page.contains("当前状态")) ||
                    (page.contains("收支详情") && page.contains("流水号")) ->
                    PageRule("alipay_bill", "支付宝账单")

                cls in alipayPaymentClasses &&
                    (page.containsAny("支付", "付款", "交易", "账单", "收银") || page.hasAmount()) ->
                    PageRule("alipay_payment", "支付宝支付")

                page.contains("支付成功") &&
                    page.containsAny("交易方式", "付款方式") &&
                    page.contains("完成") ->
                    PageRule("alipay_payment", "支付宝支付")

                else -> null
            }

            pkg == PayApp.MEITUAN.packageName || pkg == PayApp.MEITUAN_TAKEOUT.packageName -> when {
                page.exactAny("账单详情", "交易详情") -> PageRule("meituan_bill", "美团账单")

                (page.exact("支付成功") || page.contains("支付成功 ¥") || page.contains("交易成功 ¥")) &&
                    !page.exact("订单跟踪") ->
                    PageRule("meituan_payment", "美团支付")

                page.exact("支付方式") && page.exact("交易成功") && page.exact("单号") ->
                    PageRule("meituan_payment", "美团支付")

                else -> null
            }

            pkg.startsWith("com.ss.android.ugc") -> when {
                page.exactAny("消费详情", "账单详情", "赔付详情") ||
                    (page.exact("还款详情") && page.exact("抖音月付")) ||
                    (page.exact("退款详情") && page.exact("退款时间")) ->
                    PageRule("douyin_bill", "抖音账单")

                page.size >= 3 && page.hasAmount() &&
                    page.exactAny("支付成功", "购买成功") &&
                    page.exactAny("完成", "返回商户", "返回") ->
                    PageRule("douyin_payment", "抖音支付")

                else -> null
            }

            else -> null
        }
    }
}