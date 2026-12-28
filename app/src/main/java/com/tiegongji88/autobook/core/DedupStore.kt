package com.tiegongji88.autobook.core

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 去重存储（文档 6.5）。语义：
 * - markPrepared 之后 ttlMs 内 isDuplicate=true（同一页面不重复弹窗骚扰用户）；
 * - markFailed 之后 failCooldownMs 内 isDuplicate=true（解析失败短暂冷却，避免疯狂重试）。
 * 持久化实现（Room dedup_records）由集成层提供，这里只定义契约 + 内存实现（单测用）。
 */
interface DedupStore {
    suspend fun isDuplicate(fingerprint: String, now: Long): Boolean
    suspend fun markPrepared(fingerprint: String, now: Long)
    suspend fun markFailed(fingerprint: String, now: Long)
}

/**
 * 内存实现：记录 fingerprint → 过期时刻。Mutex 保证协程安全；
 * 读写时顺手清理过期记录，避免长期运行内存缓慢增长。
 */
class InMemoryDedupStore(
    private val ttlMs: Long = 600_000L,
    private val failCooldownMs: Long = 30_000L,
) : DedupStore {

    private val mutex = Mutex()
    private val expiryByFingerprint = HashMap<String, Long>()

    override suspend fun isDuplicate(fingerprint: String, now: Long): Boolean = mutex.withLock {
        val expiry = expiryByFingerprint[fingerprint] ?: return false
        if (expiry <= now) {
            expiryByFingerprint.remove(fingerprint)
            false
        } else {
            true
        }
    }

    override suspend fun markPrepared(fingerprint: String, now: Long) = mutex.withLock {
        cleanupExpired(now)
        expiryByFingerprint[fingerprint] = now + ttlMs
    }

    override suspend fun markFailed(fingerprint: String, now: Long) = mutex.withLock {
        cleanupExpired(now)
        // 取较大过期时间：失败冷却不应把更早的 prepared TTL 提前抹掉
        val candidate = now + failCooldownMs
        val current = expiryByFingerprint[fingerprint] ?: 0L
        expiryByFingerprint[fingerprint] = maxOf(current, candidate)
    }

    private fun cleanupExpired(now: Long) {
        val it = expiryByFingerprint.entries.iterator()
        while (it.hasNext()) {
            if (it.next().value <= now) it.remove()
        }
    }
}