package com.tiegongji88.data.db

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.tiegongji88.data.model.TxnKind
import kotlinx.coroutines.flow.Flow

/** 分类汇总的一行（SQL 直接算，不把全月账单拉到内存里再算）。 */
data class CategorySum(
    val categoryId: Long,
    val totalCents: Long,
    val count: Int,
)

@Dao
interface TxnDao {

    @Insert
    suspend fun insert(txn: TxnEntity): Long

    @Update
    suspend fun update(txn: TxnEntity)

    @Delete
    suspend fun delete(txn: TxnEntity)

    @Query("SELECT * FROM txn WHERE id = :id")
    suspend fun byId(id: Long): TxnEntity?

    @Query("SELECT * FROM txn WHERE draftId = :draftId LIMIT 1")
    suspend fun byDraftId(draftId: Long): TxnEntity?

    /** 修复重复内置分类时用：把旧分类下的账目迁到保留的那个分类。 */
    @Query("UPDATE txn SET categoryId = :to WHERE categoryId = :from")
    suspend fun reassignCategory(from: Long, to: Long)

    @Query("SELECT * FROM txn WHERE occurredAt >= :start AND occurredAt < :endExclusive ORDER BY occurredAt DESC, id DESC")
    fun observeRange(start: Long, endExclusive: Long): Flow<List<TxnEntity>>

    @Query("SELECT * FROM txn ORDER BY occurredAt DESC, id DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<TxnEntity>>

    @Query("SELECT COALESCE(SUM(amountCents), 0) FROM txn WHERE kind = :kind AND occurredAt >= :start AND occurredAt < :endExclusive")
    fun observeTotal(kind: TxnKind, start: Long, endExclusive: Long): Flow<Long>

    @Query("SELECT COALESCE(SUM(amountCents), 0) FROM txn WHERE kind = :kind AND occurredAt >= :start AND occurredAt < :endExclusive")
    suspend fun total(kind: TxnKind, start: Long, endExclusive: Long): Long

    @Query(
        """
        SELECT categoryId, COALESCE(SUM(amountCents), 0) AS totalCents, COUNT(*) AS count
        FROM txn
        WHERE kind = :kind AND occurredAt >= :start AND occurredAt < :endExclusive
        GROUP BY categoryId
        ORDER BY totalCents DESC
        """
    )
    fun observeCategorySums(kind: TxnKind, start: Long, endExclusive: Long): Flow<List<CategorySum>>

    @Query(
        """
        SELECT COALESCE(SUM(amountCents), 0) FROM txn
        WHERE kind = :kind AND categoryId = :categoryId
          AND occurredAt >= :start AND occurredAt < :endExclusive
        """
    )
    suspend fun categoryTotal(kind: TxnKind, categoryId: Long, start: Long, endExclusive: Long): Long

    /** 入账前查指纹，防止同一笔支付被记两次。 */
    @Query("SELECT EXISTS(SELECT 1 FROM txn WHERE fingerprint = :fingerprint)")
    suspend fun fingerprintExists(fingerprint: String): Boolean

    /** 软去重（v0.7.4）：最近窗口内是否已有一笔同金额同方向的账（页面文字变了指纹也变，靠它兜底）。 */
    @Query("SELECT EXISTS(SELECT 1 FROM txn WHERE amountCents = :amountCents AND kind = :kind AND createdAt >= :since)")
    suspend fun existsRecentSameAmount(amountCents: Long, kind: TxnKind, since: Long): Boolean

    @Query("SELECT COUNT(*) FROM txn")
    suspend fun count(): Int

    @Query("SELECT * FROM txn ORDER BY occurredAt ASC, id ASC")
    suspend fun all(): List<TxnEntity>
}

@Dao
interface DraftDao {

    /** 指纹撞了就忽略——同一个支付页面反复触发事件时不会堆一堆草稿。 */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(draft: DraftEntity): Long

    @Update
    suspend fun update(draft: DraftEntity)

    @Query("DELETE FROM draft WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("SELECT * FROM draft WHERE id = :id")
    suspend fun byId(id: Long): DraftEntity?

    /** 待确认列表只显示 PENDING；已确认/已取消/已过期的草稿留档但不再打扰用户。 */
    @Query("SELECT * FROM draft WHERE status = 'PENDING' ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<DraftEntity>>

    @Query("SELECT COUNT(*) FROM draft WHERE status = 'PENDING'")
    fun observeCount(): Flow<Int>

    @Query("SELECT EXISTS(SELECT 1 FROM draft WHERE fingerprint = :fingerprint)")
    suspend fun fingerprintExists(fingerprint: String): Boolean

    /** 软去重（v0.7.4）：同金额同方向是否还有一张 PENDING 草稿（同一笔付款别弹第二次）。 */
    @Query("SELECT EXISTS(SELECT 1 FROM draft WHERE amountCents = :amountCents AND kind = :kind AND status = 'PENDING' AND createdAt >= :since)")
    suspend fun existsPendingSameAmount(amountCents: Long, kind: TxnKind, since: Long): Boolean

    @Query("SELECT * FROM draft WHERE fingerprint = :fingerprint LIMIT 1")
    suspend fun byFingerprint(fingerprint: String): DraftEntity?

    @Query("SELECT COUNT(*) FROM draft WHERE status = 'PENDING'")
    suspend fun count(): Int

    @Query("SELECT COUNT(*) FROM draft")
    suspend fun countAll(): Int

    /** 用户点“清空待确认”：只把 PENDING 标成 DISMISSED，记录留档。 */
    @Query("UPDATE draft SET status = 'DISMISSED' WHERE status = 'PENDING'")
    suspend fun dismissAllPending(): Int

    @Query("UPDATE draft SET status = 'DISMISSED' WHERE id = :id AND status = 'PENDING'")
    suspend fun dismiss(id: Long): Int

    @Query("UPDATE draft SET status = 'EXPIRED' WHERE id IN (:ids) AND status = 'PENDING'")
    suspend fun expire(ids: List<Long>): Int

    /**
     * 确认入账的第一步：只能把 PENDING 改成 CONFIRMED。
     * 返回受影响行数；!=1 说明草稿已经被别的路径处理过，调用方必须中止、不再写账单。
     */
    @Query("UPDATE draft SET status = 'CONFIRMED' WHERE id = :id AND status = 'PENDING'")
    suspend fun markConfirmed(id: Long): Int

    @Query("SELECT * FROM draft WHERE status = 'PENDING' ORDER BY createdAt DESC")
    suspend fun pendingAll(): List<DraftEntity>

    /** 已结束（确认/取消/过期）的历史草稿只留最近一段时间，避免表无限膨胀。 */
    @Query("DELETE FROM draft WHERE status != 'PENDING' AND createdAt < :cutoff")
    suspend fun purgeFinished(cutoff: Long): Int

    @Query("UPDATE draft SET suggestedCategoryId = :to WHERE suggestedCategoryId = :from")
    suspend fun reassignCategory(from: Long, to: Long)
}

@Dao
interface CategoryDao {

    @Insert
    suspend fun insert(category: CategoryEntity): Long

    @Insert
    suspend fun insertAll(categories: List<CategoryEntity>)

    @Update
    suspend fun update(category: CategoryEntity)

    @Query("DELETE FROM category WHERE id = :id AND builtIn = 0")
    suspend fun deleteCustom(id: Long)

    @Query("SELECT * FROM category ORDER BY sortOrder ASC, id ASC")
    fun observeAll(): Flow<List<CategoryEntity>>

    @Query("SELECT * FROM category WHERE kind = :kind ORDER BY sortOrder ASC, id ASC")
    fun observeByKind(kind: TxnKind): Flow<List<CategoryEntity>>

    @Query("SELECT * FROM category ORDER BY sortOrder ASC, id ASC")
    suspend fun all(): List<CategoryEntity>

    @Query("SELECT COUNT(*) FROM category")
    suspend fun count(): Int

    @Query("SELECT * FROM category WHERE name = :name AND kind = :kind LIMIT 1")
    suspend fun byName(name: String, kind: TxnKind): CategoryEntity?

    @Query("SELECT * FROM category WHERE id = :id LIMIT 1")
    suspend fun byId(id: Long): CategoryEntity?

    @Query("DELETE FROM category WHERE id = :id AND builtIn = 1")
    suspend fun deleteBuiltInById(id: Long)
}

@Dao
interface BudgetDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(budget: BudgetEntity): Long

    @Query("DELETE FROM budget WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("SELECT * FROM budget WHERE monthKey = :monthKey")
    fun observeMonth(monthKey: String): Flow<List<BudgetEntity>>

    @Query("SELECT * FROM budget WHERE monthKey = :monthKey")
    suspend fun month(monthKey: String): List<BudgetEntity>

    @Query("SELECT * FROM budget WHERE monthKey = :monthKey AND categoryId IS NULL LIMIT 1")
    suspend fun monthTotal(monthKey: String): BudgetEntity?

    @Query("UPDATE budget SET warned80 = :warned80, warned100 = :warned100 WHERE id = :id")
    suspend fun updateWarnings(id: Long, warned80: Boolean, warned100: Boolean)

    /** 修复重复内置分类时用：同一月份两边都有预算就先删掉重复那份，再把剩下的改挂到保留分类。 */
    @Query("DELETE FROM budget WHERE categoryId = :dupId AND monthKey IN (SELECT monthKey FROM budget WHERE categoryId = :keepId)")
    suspend fun deleteConflictingBudgets(dupId: Long, keepId: Long)

    @Query("UPDATE budget SET categoryId = :keepId WHERE categoryId = :dupId")
    suspend fun reassignCategory(dupId: Long, keepId: Long)
}

/** 自动记账的持久化指纹去重（dedup_records 表）。 */
@Dao
interface DedupDao {

    @Query("SELECT * FROM dedup_records WHERE fingerprint = :fingerprint LIMIT 1")
    suspend fun byFingerprint(fingerprint: String): DedupRecordEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(record: DedupRecordEntity)

    @Query("DELETE FROM dedup_records WHERE expiresAt < :cutoff")
    suspend fun purgeExpired(cutoff: Long): Int
}