package com.tiegongji88.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.tiegongji88.data.model.DefaultCategories
import com.tiegongji88.data.model.TxnKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

@Database(
    entities = [
        TxnEntity::class,
        DraftEntity::class,
        CategoryEntity::class,
        BudgetEntity::class,
        DedupRecordEntity::class,
    ],
    version = 3,
    exportSchema = true,
)
@TypeConverters(Converters::class)
abstract class AppDatabase : RoomDatabase() {

    abstract fun txnDao(): TxnDao
    abstract fun draftDao(): DraftDao
    abstract fun categoryDao(): CategoryDao
    abstract fun budgetDao(): BudgetDao
    abstract fun dedupDao(): DedupDao

    companion object {
        private const val NAME = "tiegongji88.db"

        /** v1→v2：新增官方商户全称，纯增量迁移，不破坏老账本。 */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE txn ADD COLUMN merchantLegal TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE draft ADD COLUMN merchantLegal TEXT NOT NULL DEFAULT ''")
            }
        }

        /**
         * v2→v3：无障碍自动记账回归。
         *
         * - draft 增加 scene / parseMode / accountHint / confidence / status（旧草稿默认 PENDING）；
         * - txn 增加 draftId 并建唯一索引：同一张草稿只能落一笔账（点两下确认也只会有一条）；
         * - 新增 dedup_records 表做指纹 TTL 去重；
         * - 全部是增量变更，不删不改已有账单与草稿。
         */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE draft ADD COLUMN scene TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE draft ADD COLUMN parseMode TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE draft ADD COLUMN accountHint TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE draft ADD COLUMN confidence REAL NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE draft ADD COLUMN status TEXT NOT NULL DEFAULT 'PENDING'")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_draft_status ON draft(status)")
                db.execSQL("ALTER TABLE txn ADD COLUMN draftId INTEGER")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_txn_draftId ON txn(draftId)")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS dedup_records (" +
                        "fingerprint TEXT NOT NULL, " +
                        "firstSeenAt INTEGER NOT NULL, " +
                        "lastSeenAt INTEGER NOT NULL, " +
                        "expiresAt INTEGER NOT NULL, " +
                        "kind TEXT NOT NULL, " +
                        "PRIMARY KEY(fingerprint))"
                )
            }
        }

        @Volatile private var instance: AppDatabase? = null

        fun get(context: Context): AppDatabase =
            instance ?: synchronized(this) {
                instance ?: build(context.applicationContext).also { instance = it }
            }

        private fun build(context: Context): AppDatabase =
            Room.databaseBuilder(context, AppDatabase::class.java, NAME)
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
                .addCallback(object : Callback() {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        // 第一次建库时把预置分类塞进去
                        CoroutineScope(Dispatchers.IO).launch {
                            seedCategories(get(context).categoryDao())
                        }
                    }
                })
                .build()

        /**
         * 串行化首次建库的预置分类。
         * 建库回调与 App 启动会**并发**调用这里（v0.6.0 及之前没有锁），两边都看到 count==0，
         * 结果把 18 个内置分类插了两份（真机数据库实测 id 1~18 和 19~36 重复）。
         */
        private val seedMutex = Mutex()

        suspend fun seedCategories(dao: CategoryDao) {
            seedMutex.withLock {
                if (dao.count() > 0) return
                val rows = buildList {
                    DefaultCategories.expense.forEachIndexed { i, (name, icon) ->
                        add(CategoryEntity(name = name, kind = TxnKind.EXPENSE, iconName = icon, sortOrder = i, builtIn = true))
                    }
                    DefaultCategories.income.forEachIndexed { i, (name, icon) ->
                        add(CategoryEntity(name = name, kind = TxnKind.INCOME, iconName = icon, sortOrder = i, builtIn = true))
                    }
                }
                dao.insertAll(rows)
            }
        }

        /**
         * 修复旧版本遗留的「同名同方向内置分类重复两份」：只保留 id 最小的那条，
         * 把它名下的账目/草稿/预算迁过去，再删掉重复分类。只处理 builtIn 分类，用户自建分类不碰。
         */
        suspend fun repairDuplicateBuiltInCategories(db: AppDatabase) {
            val categories = db.categoryDao().all()
            val duplicated = categories.filter { it.builtIn }
                .groupBy { it.name to it.kind }
                .values
                .filter { it.size > 1 }
            if (duplicated.isEmpty()) return
            duplicated.forEach { group ->
                val keep = group.minBy { it.id }
                group.filter { it.id != keep.id }.forEach { dup ->
                    db.txnDao().reassignCategory(dup.id, keep.id)
                    db.draftDao().reassignCategory(dup.id, keep.id)
                    db.budgetDao().deleteConflictingBudgets(dup.id, keep.id)
                    db.budgetDao().reassignCategory(dup.id, keep.id)
                    db.categoryDao().deleteBuiltInById(dup.id)
                }
            }
        }

        /**
         * 老用户（v0.6.0 及之前）的库里没有「转账 / 红包(支出) / 收款」这三个内置分类，
         * 自动记账的场景映射会找不到分类。这里按名字幂等补齐，只增不改。
         */
        suspend fun ensureAutoBookCategories(dao: CategoryDao) {
            val wanted = listOf(
                CategoryEntity(name = "转账", kind = TxnKind.EXPENSE, iconName = "payments", sortOrder = 12, builtIn = true),
                CategoryEntity(name = "红包", kind = TxnKind.EXPENSE, iconName = "redeem", sortOrder = 13, builtIn = true),
                CategoryEntity(name = "收款", kind = TxnKind.INCOME, iconName = "payments", sortOrder = 6, builtIn = true),
            )
            wanted.forEach { cat ->
                if (dao.byName(cat.name, cat.kind) == null) dao.insert(cat)
            }
        }
    }
}