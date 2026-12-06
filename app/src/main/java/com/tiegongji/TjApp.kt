package com.tiegongji

import android.app.Application

/**
 * 应用入口。
 *
 * 原则（见技术方案 10.2）：这里只做最轻的初始化，全部 by lazy；
 * 不碰数据库、不读 assets，保证冷启动不被拖慢。
 */
class TjApp : Application() {

    val container: AppContainer by lazy { AppContainer(this) }

    override fun onCreate() {
        super.onCreate()
        instance = this
    }

    companion object {
        lateinit var instance: TjApp
            private set
    }
}
