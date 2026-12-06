package com.tiegongji.data.repo

import com.tiegongji.core.time.TjClock
import com.tiegongji.data.db.CategoryDao
import com.tiegongji.data.db.MerchantDictDao
import com.tiegongji.data.db.TxnDao
import com.tiegongji.data.io.BackupJson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class RestoreSummary(val inserted: Int, val skipped: Int, val categoriesAdded: Int)

/** JSON 备份恢复：分类补种、词典合并、账单去重插入 */
class RestoreRepository(
    private val txnDao: TxnDao,
    private val categoryDao: CategoryDao,
    private val dictDao: MerchantDictDao,
    private val clock: TjClock,
) {
    suspend fun restore(json: String): RestoreSummary = withContext(Dispatchers.IO) {
        val parsed = BackupJson.parse(json)
        val now = clock.nowMillis()

        var categoriesAdded = 0
        for (category in parsed.categories) {
            if (!categoryDao.exists(category.name)) {
                if (categoryDao.add(category.name, category.kind, category.sort)) categoriesAdded++
            }
        }

        for ((merchant, category) in parsed.merchantDict) {
            dictDao.upsert(merchant, category, user = false, now = now)
        }

        var inserted = 0
        var skipped = 0
        for (txn in parsed.txns) {
            val id = txnDao.insert(txn)
            if (id == -1L) skipped++ else inserted++
        }

        RestoreSummary(inserted, skipped, categoriesAdded)
    }
}
