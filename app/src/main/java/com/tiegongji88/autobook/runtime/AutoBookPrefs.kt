package com.tiegongji88.autobook.runtime

import android.content.Context
import android.content.SharedPreferences

/**
 * 自动记账的用户可见设置：总开关 + 首次说明页确认。
 *
 * 默认关闭：装好 App 不会主动读屏。必须用户在设置页亲手打开总开关、
 * 并在系统设置里开启无障碍服务之后才会工作；随时可以再关掉。
 */
class AutoBookPrefs(private val prefs: SharedPreferences) {

    var enabled: Boolean
        get() = prefs.getBoolean(KEY_ENABLED, false)
        set(value) {
            prefs.edit().putBoolean(KEY_ENABLED, value).apply()
        }

    /** 是否已经看过“会读取支付页面文字”的说明页并同意。 */
    var onboardingAccepted: Boolean
        get() = prefs.getBoolean(KEY_ONBOARDING, false)
        set(value) {
            prefs.edit().putBoolean(KEY_ONBOARDING, value).apply()
        }

    /**
     * v0.7.5「无需弹窗自动记账入账」开关（默认 false）。
     * false = 弹窗确认模式：识别成功 → 悬浮窗 → 用户点「确认入账」才写账本；
     * true  = 自动入账模式：识别成功 → 不弹窗 → 直接按解析结果（金额/分类/商户/时间）写入账本。
     */
    var autoConfirm: Boolean
        get() = prefs.getBoolean(KEY_AUTO_CONFIRM, false)
        set(value) {
            prefs.edit().putBoolean(KEY_AUTO_CONFIRM, value).apply()
        }

    companion object {
        private const val FILE = "autobook"
        private const val KEY_ENABLED = "enabled"
        private const val KEY_ONBOARDING = "onboarding_accepted"
        private const val KEY_AUTO_CONFIRM = "auto_confirm"

        fun get(context: Context): AutoBookPrefs =
            AutoBookPrefs(context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE))
    }
}