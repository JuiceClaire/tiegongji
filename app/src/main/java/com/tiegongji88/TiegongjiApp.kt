package com.tiegongji88

import android.app.Application
import com.tiegongji88.autobook.runtime.AutoBookRuntime
import com.tiegongji88.data.LedgerRepository
import com.tiegongji88.data.db.AppDatabase
import com.tiegongji88.diagnostics.DiagLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class TiegongjiApp : Application() {

    lateinit var repository: LedgerRepository
        private set

    /** 无障碍自动记账的运行时（纯本地、无网络）。 */
    lateinit var autoBook: AutoBookRuntime
        private set

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        // 诊断文件放在私有目录；只记脱敏元数据，首行日志也便于确认日志模块已初始化。
        DiagLog.init(this)
        DiagLog.log("app", "on_create", mapOf("versionCode" to BuildConfig.VERSION_CODE))
        val db = AppDatabase.get(this)
        repository = LedgerRepository(db)
        autoBook = AutoBookRuntime(this, repository, db)
        // 建库回调里的预置分类是异步的，这里兜一次底，保证首次进界面就有分类可选；
        // 老库再补一次自动记账要用的「转账 / 红包(支出) / 收款」内置分类（幂等）。
        appScope.launch {
            AppDatabase.seedCategories(db.categoryDao())
            runCatching {
                // 老版本遗留的重复内置分类先修掉，再补自动记账要用的「转账 / 红包(支出) / 收款」。
                AppDatabase.repairDuplicateBuiltInCategories(db)
                AppDatabase.ensureAutoBookCategories(db.categoryDao())
            }
        }
    }
}