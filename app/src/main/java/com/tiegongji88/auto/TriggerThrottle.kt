package com.tiegongji88.auto

/**
 * 事件节流：同一个支付页会连续触发几十个无障碍事件，
 * 不能每个都去解析落库。这里做两层冷却。
 */
class TriggerThrottle(
    private val eventCooldownMs: Long = 2_000L,
    private val pageCooldownMs: Long = 3_000L,
) {
    private var lastEventKey: String? = null
    private var lastEventAt = 0L
    private var lastPageKey: String? = null
    private var lastPageAt = 0L

    /** 返回 true 表示"这次值得处理"。 */
    fun shouldHandle(pageKey: String, eventType: Int, now: Long): Boolean {
        val eventKey = "$eventType|$pageKey"
        if (eventKey == lastEventKey && now - lastEventAt < eventCooldownMs) return false
        if (pageKey == lastPageKey && now - lastPageAt < pageCooldownMs) return false
        lastEventKey = eventKey
        lastEventAt = now
        lastPageKey = pageKey
        lastPageAt = now
        return true
    }

    fun reset() {
        lastEventKey = null
        lastPageKey = null
        lastEventAt = 0
        lastPageAt = 0
    }

    companion object {
        fun pageKey(page: PageContext): String {
            // 用剔掉导航词的内容算 key：同一支付页按钮文案抖动不该被当成新页面
            val content = PaymentPageRules.contentForFingerprint(page.lines)
            val contentHash = content.joinToString("\u0001").hashCode()
            return "${page.packageName}|${page.windowClass.orEmpty()}|$contentHash"
        }
    }
}