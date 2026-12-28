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

    @Query("SELECT * FROM draft ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<DraftEntity>>

    @Query("SELECT COUNT(*) FROM draft")
    fun observeCount(): Flow<Int>

    @Query("SELECT EXISTS(SELECT 1 FROM draft WHERE fingerprint = :fingerprint)")
    suspend fun fingerprintExists(fingerprint: String): Boolean

    @Query("SELECT * FROM draft WHERE fingerprint = :fingerprint LIMIT 1")
    suspend fun byFingerprint(fingerprint: String): DraftEntity?

    @Query("SELECT COUNT(*) FROM draft")
    suspend fun count(): Int

    /** 用户明确点“清空待确认”时才会调用；不会删除已入账的 txn。 */
    @Query("DELETE FROM draft")
    suspend fun deleteAll()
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
}