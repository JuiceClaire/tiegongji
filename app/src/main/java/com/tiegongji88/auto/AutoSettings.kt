package com.tiegongji88.auto

import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import androidx.core.content.edit

/**
 * 自动记账的开关和授权状态。
 *
 * 两道锁：系统授权（用户在设置里开）+ App 内开关（默认关）。
 * 两道都开了才工作——学 Momi 的做法，没开就什么都不做。
 */
object AutoSettings {

    private const val PREFS = "auto_settings"
    private const val KEY_NOTIFICATION_CHANNEL = "notification_channel_enabled"
    private const val KEY_ACCESSIBILITY_CHANNEL = "accessibility_channel_enabled"

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    // ---------- App 内开关 ----------

    fun notificationChannelEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_NOTIFICATION_CHANNEL, false)

    fun setNotificationChannelEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit { putBoolean(KEY_NOTIFICATION_CHANNEL, enabled) }
    }

    fun accessibilityChannelEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_ACCESSIBILITY_CHANNEL, false)

    fun setAccessibilityChannelEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit { putBoolean(KEY_ACCESSIBILITY_CHANNEL, enabled) }
    }

    // ---------- 系统授权 ----------

    /** 通知使用权是否已授予（系统设置里那个开关）。 */
    fun notificationAccessGranted(context: Context): Boolean {
        val enabled = Settings.Secure.getString(
            context.contentResolver,
            "enabled_notification_listeners",
        ) ?: return false
        val target = ComponentName(context, PaymentNotificationListener::class.java)
        return enabled.split(':').any { entry ->
            ComponentName.unflattenFromString(entry) == target
        }
    }

    /** 无障碍服务是否已开启。 */
    fun accessibilityGranted(context: Context): Boolean {
        val enabled = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
        ) ?: return false
        val target = ComponentName(context, PaymentAccessibilityService::class.java)
        return enabled.split(':').any { entry ->
            ComponentName.unflattenFromString(entry)?.equals(target) == true
        }
    }
}