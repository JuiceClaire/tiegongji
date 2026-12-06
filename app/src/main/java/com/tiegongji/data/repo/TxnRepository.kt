package com.tiegongji.data.repo

import com.tiegongji.core.time.Time
import com.tiegongji.core.time.TjClock
import com.tiegongji.data.db.MerchantDictDao
import com.tiegongji.data.db.TxnDao
import com.tiegongji.domain.model.Direction
import com.tiegongji.domain.model.Scene
import com.tiegongji.domain.model.Source
import com.tiegongji.domain.model.Txn
import com.tiegongji.domain.model.TxnStatus
import com.tiegongji.domain.parse.MerchantKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.YearMonth

data class MonthSummary(val expense: Long, val income: Long) {
    /** 结余 = 收入 + 支出（支出为负） */
    val balance: Long get() = income + expense
}

data class CategorySlice(val category: String, val amount: Long)

/**
 * 账单仓库：UI 只和它打交道，所有数据库访问都切到 IO 线程。
 */
class TxnRepository(
    private val dao: TxnDao,
    private val dictDao: MerchantDictDao,
    private val clock: TjClock,
) {
    private val zone get() = clock.zone()

    suspend fun drafts(limit: Int = 200): List<Txn> = io { dao.drafts(limit) }

    suspend fun draftCount(): Int = io { dao.countByStatus(TxnStatus.DRAFT) }

    suspend fun byId(id: Long): Txn? = io { dao.byId(id) }

    suspend fun monthTxns(ym: YearMonth, limit: Int = 500): List<Txn> = io {
        dao.listMonth(
            Time.monthStart(ym, zone),
            Time.monthEndExclusive(ym, zone),
            TxnStatus.POSTED,
            limit,
            0,
        )
    }

    suspend fun monthSummary(ym: YearMonth): MonthSummary = io {
        val (expense, income) = dao.sumByDirection(
            Time.monthStart(ym, zone),
            Time.monthEndExclusive(ym, zone),
        )
        MonthSummary(expense = expense, income = income)
    }

    suspend fun categoryBreakdown(ym: YearMonth, direction: Direction): List<CategorySlice> = io {
        dao.sumByCategory(
            Time.monthStart(ym, zone),
            Time.monthEndExclusive(ym, zone),
            direction,
        ).map { (category, amount) -> CategorySlice(category, amount) }
    }

    suspend fun dailyPoints(ym: YearMonth): List<Pair<Long, Long>> = io {
        dao.dailyTotals(Time.monthStart(ym, zone), Time.monthEndExclusive(ym, zone))
    }

    suspend fun allForExport(): List<Txn> = io { dao.all() }

    suspend fun insertManual(
        amountCents: Long,
        direction: Direction,
        category: String?,
        account: String?,
        merchant: String?,
        note: String?,
        occurredAt: Long,
    ): Long = io {
        val now = clock.nowMillis()
        val signed = if (direction == Direction.INCOME) amountCents else -amountCents
        val txn = Txn(
            id = 0,
            occurredAt = occurredAt,
            amountCents = signed,
            direction = direction,
            category = category,
            account = account,
            merchant = merchant,
            note = note,
            scene = Scene.MANUAL,
            source = Source.MANUAL,
            status = TxnStatus.POSTED,
            confidence = 1.0,
            fingerprint = null,
            dedupeKey = null,
            rawEventId = null,
            createdAt = now,
            updatedAt = now,
        )
        dao.insert(txn)
    }

    /** 确认草稿入账；category 与草稿不同则记为"用户纠错"，写进商户词典 */
    suspend fun confirmDraft(id: Long, category: String? = null): Boolean = io {
        val txn = dao.byId(id) ?: return@io false
        val now = clock.nowMillis()
        val finalCategory = category ?: txn.category
        val changed = !category.isNullOrBlank() && category != txn.category
        if (changed) dao.updateCategory(id, category, now)
        if (changed && !txn.merchant.isNullOrBlank() && !category.isNullOrBlank()) {
            dictDao.upsert(MerchantKey.normalize(txn.merchant), category, user = true, now = now)
        }
        dao.updateStatus(id, TxnStatus.POSTED, now) > 0
    }

    suspend fun updateCategory(id: Long, category: String, learn: Boolean = true): Boolean = io {
        val txn = dao.byId(id) ?: return@io false
        val now = clock.nowMillis()
        dao.updateCategory(id, category, now)
        if (learn && !txn.merchant.isNullOrBlank()) {
            dictDao.upsert(MerchantKey.normalize(txn.merchant), category, user = true, now = now)
        }
        true
    }

    suspend fun ignoreDraft(id: Long): Boolean = io {
        dao.updateStatus(id, TxnStatus.DELETED, clock.nowMillis()) > 0
    }

    suspend fun deleteTxn(id: Long): Boolean = io {
        dao.updateStatus(id, TxnStatus.DELETED, clock.nowMillis()) > 0
    }

    /** 清空账单与商户词典（分类保留） */
    suspend fun clearAllData() = io {
        dao.deleteAll()
        dictDao.clear()
    }

    suspend fun confirmAllHighConfidence(threshold: Double = 0.85): Int = io {        var confirmed = 0
        val now = clock.nowMillis()
        for (txn in dao.drafts(limit = 500)) {
            if (txn.confidence >= threshold) {
                if (dao.updateStatus(txn.id, TxnStatus.POSTED, now) > 0) confirmed++
            }
        }
        confirmed
    }

    private suspend fun <T> io(block: () -> T): T = withContext(Dispatchers.IO) { block() }
}
