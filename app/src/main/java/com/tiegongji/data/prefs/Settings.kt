package com.tiegongji.data.prefs

import android.content.Context
import android.content.SharedPreferences

/** 极简设置：SharedPreferences 足够，不引 DataStore。 */
class Settings(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences("tj_settings", Context.MODE_PRIVATE)

    var autoPostEnabled: Boolean
        get() = prefs.getBoolean(KEY_AUTO_POST, false)
        set(value) = prefs.edit().putBoolean(KEY_AUTO_POST, value).apply()

    var draftNotificationEnabled: Boolean
        get() = prefs.getBoolean(KEY_DRAFT_NOTIFY, true)
        set(value) = prefs.edit().putBoolean(KEY_DRAFT_NOTIFY, value).apply()

    var dailyReviewEnabled: Boolean
        get() = prefs.getBoolean(KEY_DAILY_REVIEW, true)
        set(value) = prefs.edit().putBoolean(KEY_DAILY_REVIEW, value).apply()

    var dailyReviewHour: Int
        get() = prefs.getInt(KEY_REVIEW_HOUR, 21)
        set(value) = prefs.edit().putInt(KEY_REVIEW_HOUR, value).apply()

    /** 通知白名单（包名）。默认微信 + 支付宝 */
    var notificationWhitelist: Set<String>
        get() = prefs.getStringSet(KEY_WHITELIST, DEFAULT_WHITELIST) ?: DEFAULT_WHITELIST
        set(value) = prefs.edit().putStringSet(KEY_WHITELIST, value).apply()

    var lastBackupAt: Long
        get() = prefs.getLong(KEY_LAST_BACKUP, 0L)
        set(value) = prefs.edit().putLong(KEY_LAST_BACKUP, value).apply()

    var lastExportAt: Long
        get() = prefs.getLong(KEY_LAST_EXPORT, 0L)
        set(value) = prefs.edit().putLong(KEY_LAST_EXPORT, value).apply()

    companion object {
        private const val KEY_AUTO_POST = "auto_post_enabled"
        private const val KEY_DRAFT_NOTIFY = "draft_notification_enabled"
        private const val KEY_DAILY_REVIEW = "daily_review_enabled"
        private const val KEY_REVIEW_HOUR = "daily_review_hour"
        private const val KEY_WHITELIST = "notification_whitelist"
        private const val KEY_LAST_BACKUP = "last_backup_at"
        private const val KEY_LAST_EXPORT = "last_export_at"

        const val PKG_WECHAT = "com.tencent.mm"
        const val PKG_ALIPAY = "com.eg.android.AlipayGphone"

        val DEFAULT_WHITELIST: Set<String> = setOf(PKG_WECHAT, PKG_ALIPAY)
    }
}
