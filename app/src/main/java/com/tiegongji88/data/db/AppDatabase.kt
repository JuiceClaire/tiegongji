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

@Database(
    entities = [
        TxnEntity::class,
        DraftEntity::class,
        CategoryEntity::class,
        BudgetEntity::class,
    ],
    version = 2,
    exportSchema = true,
)
@TypeConverters(Converters::class)
abstract class AppDatabase : RoomDatabase() {

    abstract fun txnDao(): TxnDao
    abstract fun draftDao(): DraftDao
    abstract fun categoryDao(): CategoryDao
    abstract fun budgetDao(): BudgetDao

    companion object {
        private const val NAME = "tiegongji88.db"

        /** v1→v2：新增官方商户全称，纯增量迁移，不破坏老账本。 */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE txn ADD COLUMN merchantLegal TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE draft ADD COLUMN merchantLegal TEXT NOT NULL DEFAULT ''")
            }
        }

        @Volatile private var instance: AppDatabase? = null

        fun get(context: Context): AppDatabase =
            instance ?: synchronized(this) {
                instance ?: build(context.applicationContext).also { instance = it }
            }

        private fun build(context: Context): AppDatabase =
            Room.databaseBuilder(context, AppDatabase::class.java, NAME)
                .addMigrations(MIGRATION_1_2)
                .addCallback(object : Callback() {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        // 第一次建库时把预置分类塞进去
                        CoroutineScope(Dispatchers.IO).launch {
                            seedCategories(get(context).categoryDao())
                        }
                    }
                })
                .build()

        suspend fun seedCategories(dao: CategoryDao) {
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
}