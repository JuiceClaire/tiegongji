package com.tiegongji88.autobook.runtime

import com.tiegongji88.autobook.core.DedupStore
import com.tiegongji88.data.db.DedupDao
import com.tiegongji88.data.db.DedupRecordEntity

/**
 * 持久化指纹去重（Room dedup_records 表，文档 6.5）。
 *
 * - markPrepared：成功准备弹窗后写入，ttlMs（默认 10 分钟）内同一指纹视为重复；
 * - markFailed：解析失败后写入 30 秒冷却，避免事件风暴里疯狂重试；
 * - 取较大到期时间：失败冷却不能把更早的 prepared TTL 提前抹掉。
 */
class RoomDedupStore(
    private val dao: DedupDao,
    private val ttlMs: Long = 600_000L,
    private val failCooldownMs: Long = 30_000L,
) : DedupStore {

    override suspend fun isDuplicate(fingerprint: String, now: Long): Boolean {
        val record = dao.byFingerprint(fingerprint) ?: return false
        if (record.expiresAt <= now) {
            // 过期记录顺手清掉，表不会无限长
            return false
        }
        return true
    }

    override suspend fun markPrepared(fingerprint: String, now: Long) {
        record(fingerprint, now, now + ttlMs, KIND_PREPARED)
    }

    override suspend fun markFailed(fingerprint: String, now: Long) {
        record(fingerprint, now, now + failCooldownMs, KIND_FAILED)
    }

    private suspend fun record(fingerprint: String, now: Long, expiresAt: Long, kind: String) {
        val existing = dao.byFingerprint(fingerprint)
        if (existing != null && existing.expiresAt >= expiresAt) return
        dao.upsert(
            DedupRecordEntity(
                fingerprint = fingerprint,
                firstSeenAt = existing?.firstSeenAt ?: now,
                lastSeenAt = now,
                expiresAt = expiresAt,
                kind = kind,
            )
        )
        // 顺手清理一部分过期记录（每次只删一小把，避免长事务）
        if ((now / 1000) % 8 == 0L) {
            runCatching { dao.purgeExpired(now) }
        }
    }

    companion object {
        const val KIND_PREPARED = "PREPARED"
        const val KIND_FAILED = "FAILED"
    }
}