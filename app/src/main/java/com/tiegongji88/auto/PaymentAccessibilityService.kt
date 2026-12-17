package com.tiegongji88.auto

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.tiegongji88.TiegongjiApp
import com.tiegongji88.data.db.DraftEntity
import com.tiegongji88.data.model.PayApp
import com.tiegongji88.data.model.TxnKind
import com.tiegongji88.data.model.TxnSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * 无障碍读屏通道：只读微信/支付宝/美团/抖音的支付成功页文字。
 *
 * 明确不做的事：
 * - 不模拟任何点击、滑动、手势（没有 performAction / dispatchGesture 调用）
 * - 不看名单外的任何 App
 * - App 内开关没开就立刻返回，什么都不做
 * - 抓到的文字只在本机解析，不上传
 *
 * 去重：SHA-256(来源|清洗后全文) 指纹 + 30 分钟 TTL（PageSeenMemory），
 * DraftEntity.fingerprint 唯一索引兜底。
 */
class PaymentAccessibilityService : AccessibilityService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val throttle = TriggerThrottle()
    private val pageMemory = PageSeenMemory()

    /** 微信空白页提示每次会话只发一次（服务连上算一次会话）。 */
    private var wechatBlankHintShown = false

    override fun onServiceConnected() {
        super.onServiceConnected()
        serviceInfo = AccessibilityServiceInfo().apply {
            eventTypes = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED or
                AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
            feedbackType = AccessibilityServiceInfo.FEEDBACK_GENERIC
            notificationTimeout = 100
            flags = AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS or
                AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or
                AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS or
                AccessibilityServiceInfo.FLAG_REQUEST_ENHANCED_WEB_ACCESSIBILITY
            // 只盯这四个 App（抖音系两个包），别的一概不看
            packageNames = PayApp.watchedPackages.toTypedArray()
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        if (!AutoSettings.accessibilityChannelEnabled(this)) return

        val pkg = event.packageName?.toString() ?: return
        if (!PaymentPageRules.isWatched(pkg)) return

        val root = rootInActiveWindow ?: return
        val lines = collectText(root)
        val cleaned = PaymentPageRules.cleanLines(lines)

        // 微信空白页检测：全空或仅导航词 → 微信限制了读屏，提示改用截图（不静默）
        if (pkg == PayApp.WECHAT.packageName && PaymentPageRules.isBlankOrNavigationOnly(cleaned)) {
            if (!wechatBlankHintShown) {
                wechatBlankHintShown = true
                DraftNotifier.notifyWechatBlocked(this)
            }
            return
        }

        val page = PageContext(
            packageName = pkg,
            windowClass = event.className?.toString(),
            lines = cleaned,
        )

        val rule = PaymentPageRules.match(page) ?: return
        val now = System.currentTimeMillis()
        if (!throttle.shouldHandle(TriggerThrottle.pageKey(page), event.eventType, now)) return

        // 内容指纹 + 30 分钟 TTL：同页反复刷新只处理一次
        val content = PaymentPageRules.contentForFingerprint(page.lines).joinToString("\n")
        val fingerprint = BillParser.pageFingerprint(pkg, content)
        if (!pageMemory.markIfFresh(fingerprint, now)) return

        handlePage(page, rule, fingerprint, now)
    }

    /** 深度优先收集屏幕上的文字。只读 text 和 contentDescription，不做任何操作。 */
    private fun collectText(root: AccessibilityNodeInfo): List<String> {
        val out = mutableListOf<String>()
        val stack = ArrayDeque<AccessibilityNodeInfo>()
        stack.addLast(root)
        var visited = 0
        while (stack.isNotEmpty() && visited < MAX_NODES) {
            val node = stack.removeLast()
            visited++
            node.text?.toString()?.let { if (it.isNotBlank()) out.add(it) }
            node.contentDescription?.toString()?.let { if (it.isNotBlank()) out.add(it) }
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { stack.addLast(it) }
            }
        }
        return out
    }

    private fun handlePage(page: PageContext, rule: PageRule, fingerprint: String, now: Long) {
        val text = page.lines.joinToString("\n")
        val payApp = PayApp.fromPackage(page.packageName)

        // 页面文字比通知更完整，用同一套解析器
        val kind = BillParser.detectKind(text) ?: inferKindFromRule(rule) ?: return
        val amount = BillParser.extractAmount(text)
        val merchant = BillParser.extractMerchant(text)
        val categoryName = BillParser.guessCategory(text + " " + payApp.label, kind)

        val repo = (application as TiegongjiApp).repository
        scope.launch {
            val categoryId = categoryName?.let { name ->
                repo.categories().firstOrNull { it.name == name && it.kind == kind }?.id
            }
            val draft = DraftEntity(
                kind = kind,
                amountCents = amount ?: 0L,
                suggestedCategoryId = categoryId,
                merchant = merchant,
                note = "",
                source = TxnSource.ACCESSIBILITY,
                payApp = payApp.label,
                occurredAt = now,
                createdAt = now,
                fingerprint = fingerprint,
                rawText = text.take(800),
                needsCloudHelp = amount == null,
            )
            if (repo.offerDraft(draft)) {
                val saved = repo.draftByFingerprint(fingerprint) ?: draft
                DraftNotifier.notifyDraft(
                    this@PaymentAccessibilityService,
                    saved,
                    repo.draftCount(),
                )
            }
        }
    }

    /** 文字里没有明确方向词时，用规则名兜底（红包/收款是收入，其它是支出）。 */
    private fun inferKindFromRule(rule: PageRule): TxnKind? = when {
        rule.id.contains("receipt") -> TxnKind.INCOME
        rule.id == "wechat_red_packet" -> TxnKind.INCOME
        rule.id.contains("bill") -> null // 账单详情页方向不明，交给文字判断
        else -> TxnKind.EXPENSE
    }

    override fun onInterrupt() {
        throttle.reset()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        /** 一屏最多遍历这么多节点，防止极端页面卡住。 */
        private const val MAX_NODES = 800
    }
}