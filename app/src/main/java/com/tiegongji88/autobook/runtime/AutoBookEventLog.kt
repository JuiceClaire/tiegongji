package com.tiegongji88.autobook.runtime

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 自动记账的环形事件日志（最多 120 条，只存内存）。
 *
 * 只记录排障需要的安全元数据：时间、包名、忽略原因或命中场景、指纹前 8 位、解析方式、耗时。
 * 不记录页面原文、金额、商户——那些属于账单隐私。Debug 页会展示这个列表（AC-22）。
 */
object AutoBookEventLog {

    const val CAPACITY = 120

    data class Entry(
        val ts: Long,
        val packageName: String,
        val outcome: String,
        val scene: String = "",
        val fingerprintPrefix: String = "",
        val parseMode: String = "",
        val elapsedMs: Long = 0L,
    )

    private val lock = Any()
    private val buffer = ArrayDeque<Entry>(CAPACITY)

    fun add(
        packageName: String,
        outcome: String,
        scene: String = "",
        fingerprintPrefix: String = "",
        parseMode: String = "",
        elapsedMs: Long = 0L,
    ) {
        val entry = Entry(
            ts = System.currentTimeMillis(),
            packageName = packageName.take(48),
            outcome = outcome.take(48),
            scene = scene.take(24),
            fingerprintPrefix = fingerprintPrefix.take(8),
            parseMode = parseMode.take(12),
            elapsedMs = elapsedMs,
        )
        synchronized(lock) {
            if (buffer.size >= CAPACITY) buffer.removeFirst()
            buffer.addLast(entry)
        }
    }

    fun snapshot(): List<Entry> = synchronized(lock) { buffer.toList() }

    fun clear() {
        synchronized(lock) { buffer.clear() }
    }

    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.CHINA)

    fun format(entry: Entry): String {
        val time = timeFormat.format(Date(entry.ts))
        val tail = buildString {
            if (entry.scene.isNotBlank()) append(" | ").append(entry.scene)
            if (entry.fingerprintPrefix.isNotBlank()) append(" | fp=").append(entry.fingerprintPrefix)
            if (entry.parseMode.isNotBlank()) append(" | ").append(entry.parseMode)
            if (entry.elapsedMs > 0) append(" | ").append(entry.elapsedMs).append("ms")
        }
        return "$time ${entry.packageName} → ${entry.outcome}$tail"
    }
}