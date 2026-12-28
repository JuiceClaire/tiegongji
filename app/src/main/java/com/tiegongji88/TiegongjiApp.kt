package com.tiegongji88

import android.app.Application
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

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        // 诊断文件放在私有目录；只记脱敏元数据，首行日志也便于确认日志模块已初始化。
        DiagLog.init(this)
        DiagLog.log("app", "on_create", mapOf("versionCode" to BuildConfig.VERSION_CODE))
        val db = AppDatabase.get(this)
        repository = LedgerRepository(db)
        // 建库回调里的预置分类是异步的，这里兜一次底，保证首次进界面就有分类可选
        appScope.launch { AppDatabase.seedCategories(db.categoryDao()) }
    }
}