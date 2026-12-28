package com.tiegongji88.autobook.service

/**
 * 事件防抖（默认 350ms，同一个包在窗口内只放行第一次）。
 * 无障碍的 WINDOW_CONTENT_CHANGED 会连发很多次，不防抖会白跑很多次快照。
 */
class EventDebouncer(private val minIntervalMs: Long = 350L) {

    private val lastAtByPackage = HashMap<String, Long>()

    fun shouldProcess(packageName: String, now: Long): Boolean {
        val last = lastAtByPackage[packageName]
        if (last != null && now - last < minIntervalMs) return false
        lastAtByPackage[packageName] = now
        return true
    }

    fun reset() = lastAtByPackage.clear()
}