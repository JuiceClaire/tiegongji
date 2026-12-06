package com.tiegongji

import android.content.Context
import com.tiegongji.core.time.SystemTjClock
import com.tiegongji.core.time.TjClock
import com.tiegongji.capture.importbill.BillImporter
import com.tiegongji.data.db.CategoryDao
import com.tiegongji.data.db.MerchantDictDao
import com.tiegongji.data.db.RawEventDao
import com.tiegongji.data.db.TjDb
import com.tiegongji.data.db.TxnDao
import com.tiegongji.data.notify.Notifier
import com.tiegongji.data.prefs.Settings
import com.tiegongji.data.repo.CaptureRepository
import com.tiegongji.data.repo.CategoryRepository
import com.tiegongji.data.repo.ImportRepository
import com.tiegongji.data.repo.RestoreRepository
import com.tiegongji.data.repo.TxnRepository
import com.tiegongji.data.rules.RulesLoader
import com.tiegongji.domain.parse.ParsePipeline

/**
 * 手写依赖容器（不用 Hilt/Koin，省体积和构建复杂度）。
 * 全部 lazy：Application 启动时不创建数据库、不读 assets。
 */
class AppContainer(context: Context) {

    private val appContext: Context = context.applicationContext

    val clock: TjClock = SystemTjClock

    val settings: Settings by lazy { Settings(appContext) }

    private val db: TjDb by lazy { TjDb(appContext) }

    val txnDao: TxnDao by lazy { TxnDao(db) }
    val categoryDao: CategoryDao by lazy { CategoryDao(db) }
    val rawEventDao: RawEventDao by lazy { RawEventDao(db) }
    val merchantDictDao: MerchantDictDao by lazy { MerchantDictDao(db) }

    val rulesLoader: RulesLoader by lazy { RulesLoader(appContext) }

    val parser: ParsePipeline by lazy { ParsePipeline(rulesLoader.rules(), merchantDictDao) }

    val txns: TxnRepository by lazy { TxnRepository(txnDao, merchantDictDao, clock) }
    val categories: CategoryRepository by lazy { CategoryRepository(categoryDao, merchantDictDao) }

    val capture: CaptureRepository by lazy {
        CaptureRepository(parser, txnDao, rawEventDao, settings, clock)
    }

    val billImporter: BillImporter by lazy { BillImporter(rulesLoader.rules()) }

    val importRepo: ImportRepository by lazy { ImportRepository(txnDao, billImporter, clock) }

    val restoreRepo: RestoreRepository by lazy {
        RestoreRepository(txnDao, categoryDao, merchantDictDao, clock)
    }

    val notifier: Notifier by lazy { Notifier(appContext) }
}
