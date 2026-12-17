package com.tiegongji88.data.export

import com.tiegongji88.data.db.BudgetEntity
import com.tiegongji88.data.db.CategoryEntity
import com.tiegongji88.data.db.TxnEntity

/**
 * 导入合并策略。原则：**绝不覆盖你已有的账**。
 *
 * - 分类按「名字 + 收支方向」配对，已有就复用旧 id，不新建重复分类
 * - 账目按指纹去重；没指纹的按「日期+金额+分类+备注」判重
 * - 预算按「月份+分类」覆盖（预算是设置，不是账目，覆盖合理）
 */
object BackupMerger {

    data class Plan(
        val newCategories: List<CategoryEntity>,
        /** 已把 categoryId 映射到本机 id 的账目 */
        val newTxns: List<TxnEntity>,
        val budgets: List<BudgetEntity>,
        val skippedTxns: Int,
        val reusedCategories: Int,
    ) {
        val summary: String
            get() = buildString {
                append("新增 ${newTxns.size} 笔")
                if (skippedTxns > 0) append("，跳过 $skippedTxns 笔重复")
                if (newCategories.isNotEmpty()) append("，新建 ${newCategories.size} 个分类")
                if (budgets.isNotEmpty()) append("，恢复 ${budgets.size} 条预算")
            }
    }

    fun plan(
        backup: BackupCodec.Backup,
        existingCategories: List<CategoryEntity>,
        existingTxns: List<TxnEntity>,
    ): Plan {
        // 分类映射：备份 id → 本机 id
        val localByKey = existingCategories.associateBy { it.name to it.kind }
        val idMap = mutableMapOf<Long, Long>()
        val newCategories = mutableListOf<CategoryEntity>()
        var reused = 0
        var nextOrder = existingCategories.size

        backup.categories.forEach { cat ->
            val local = localByKey[cat.name to cat.kind]
            if (local != null) {
                idMap[cat.id] = local.id
                reused++
            } else {
                // 新建时 id 交给数据库自增，这里先用负数占位，落库后再回填映射
                val placeholderId = -(newCategories.size + 1L)
                newCategories.add(cat.copy(id = 0, sortOrder = nextOrder++, builtIn = false))
                idMap[cat.id] = placeholderId
            }
        }

        // 已有账目的判重集合
        val existingFingerprints = existingTxns.mapNotNull { it.fingerprint }.toHashSet()
        val existingKeys = existingTxns.map { txnKey(it) }.toHashSet()

        val newTxns = mutableListOf<TxnEntity>()
        var skipped = 0
        backup.txns.forEach { txn ->
            val mappedCategory = idMap[txn.categoryId]
            if (mappedCategory == null) {
                // 备份里的分类在本机找不到（文件被改过），跳过而不是瞎归类
                skipped++
                return@forEach
            }
            val candidate = txn.copy(id = 0, categoryId = mappedCategory)
            val fp = candidate.fingerprint
            if (fp != null && fp in existingFingerprints) {
                skipped++
                return@forEach
            }
            val key = txnKey(candidate)
            if (key in existingKeys) {
                skipped++
                return@forEach
            }
            existingKeys.add(key)
            fp?.let { existingFingerprints.add(it) }
            newTxns.add(candidate)
        }

        // 预算的分类 id 也要映射
        val budgets = backup.budgets.mapNotNull { b ->
            val mapped = b.categoryId?.let { idMap[it] }
            if (b.categoryId != null && mapped == null) null
            else b.copy(id = 0, categoryId = mapped)
        }

        return Plan(newCategories, newTxns, budgets, skipped, reused)
    }

    /** 没指纹时的判重键：同一天、同金额、同分类、同备注视为同一笔。 */
    private fun txnKey(txn: TxnEntity): String {
        val day = com.tiegongji88.core.Dates.fromEpochMillis(txn.occurredAt)
        return "$day|${txn.kind}|${txn.amountCents}|${txn.categoryId}|${txn.note.trim()}|${txn.merchant.trim()}"
    }
}