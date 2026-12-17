package com.tiegongji88.auto

/**
 * 读屏指纹记忆：SHA-256(来源|清洗后全文) + 30 分钟 TTL。
 *
 * 替代旧的「5 分钟时间桶」方案：同一支付页反复触发无障碍事件时，
 * 内容指纹相同 → TTL 内只处理一次；过了 TTL 的同内容页面允许再次出草稿
 * （用户可能删过草稿想重记）。DraftEntity.fingerprint 唯一索引仍是最后一道闸。
 */
class PageSeenMemory(private val ttlMillis: Long = 30 * 60 * 1000L) {

    private val seen = LinkedHashMap<String, Long>()

    /** 返回 true 表示「这个指纹值得处理」（首次见或已过 TTL），并记下时间。 */
    fun markIfFresh(fingerprint: String, now: Long): Boolean {
        // 顺手清掉过期条目，防长期运行堆积
        val it = seen.entries.iterator()
        while (it.hasNext()) {
            if (now - it.next().value >= ttlMillis) it.remove()
        }
        val last = seen[fingerprint]
        if (last != null && now - last < ttlMillis) return false
        seen[fingerprint] = now
        return true
    }

    fun reset() = seen.clear()
}