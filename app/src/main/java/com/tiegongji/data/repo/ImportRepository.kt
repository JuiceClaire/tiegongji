package com.tiegongji.data.repo

import com.tiegongji.capture.importbill.BillFormat
import com.tiegongji.capture.importbill.BillImporter
import com.tiegongji.capture.importbill.ImportFailure
import com.tiegongji.core.time.TjClock
import com.tiegongji.data.db.TxnDao
import com.tiegongji.domain.model.Scene
import com.tiegongji.domain.model.Source
import com.tiegongji.domain.model.Txn
import com.tiegongji.domain.model.TxnStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class ImportSummary(
    val format: BillFormat,
    val parsed: Int,
    val inserted: Int,
    val duplicates: Int,
    val skipped: Int,
    val failures: List<ImportFailure>,
)

/**
 * 账单导入落库：
 * 1. 跨源模糊去重（±60s 同金额）——避免"通知记过一笔，导入又来一笔"
 * 2. dedupe_key 唯一索引兜底同一文件重复导入
 */
class ImportRepository(
    private val txnDao: TxnDao,
    private val importer: BillImporter,
    private val clock: TjClock,
) {
    suspend fun import(bytes: ByteArray): ImportSummary = withContext(Dispatchers.IO) {
        val parsed = importer.parse(bytes)
        val now = clock.nowMillis()
        var inserted = 0
        var duplicates = 0

        for (row in parsed.rows) {
            if (txnDao.fuzzyDuplicate(row.amountCents, row.occurredAt, FUZZY_WINDOW_MS)) {
                duplicates++
                continue
            }
            val txn = Txn(
                id = 0,
                occurredAt = row.occurredAt,
                amountCents = row.amountCents,
                direction = row.direction,
                category = row.category,
                account = row.account,
                merchant = row.merchant,
                note = row.note,
                scene = Scene.IMPORT,
                source = Source.IMPORT,
                status = TxnStatus.POSTED,
                confidence = 1.0,
                fingerprint = null,
                dedupeKey = row.dedupeKey,
                rawEventId = null,
                createdAt = now,
                updatedAt = now,
            )
            val id = txnDao.insert(txn)
            if (id == -1L) duplicates++ else inserted++
        }

        ImportSummary(
            format = parsed.format,
            parsed = parsed.rows.size,
            inserted = inserted,
            duplicates = duplicates,
            skipped = parsed.skipped,
            failures = parsed.failures,
        )
    }

    companion object {
        private const val FUZZY_WINDOW_MS = 60_000L
    }
}
