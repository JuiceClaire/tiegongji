package com.tiegongji88.autobook.runtime

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.text.TextUtils
import android.view.accessibility.AccessibilityManager
import com.tiegongji88.autobook.service.PaymentAutoBookService

/** 自动记账需要的两个系统权限：无障碍服务 + 悬浮窗（其它权限一概不要）。 */
object AutoBookPermissions {

    /**
     * 是否已开启本 App 的无障碍服务。
     *
     * 主判据读 Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES（兼容各家 ROM）；
     * 再用 AccessibilityManager 的已启用列表兜底（个别 ROM 只更新后者）。
     */
    fun isAccessibilityEnabled(context: Context): Boolean {
        val expected = ComponentName(context, PaymentAutoBookService::class.java)
        val raw = runCatching {
            Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
        }.getOrNull()
        if (!raw.isNullOrBlank()) {
            val splitter = TextUtils.SimpleStringSplitter(':')
            splitter.setString(raw)
            while (splitter.hasNext()) {
                val component = ComponentName.unflattenFromString(splitter.next())
                if (component != null &&
                    component.packageName == expected.packageName &&
                    component.className == expected.className
                ) return true
            }
        }
        val manager = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager ?: return false
        return runCatching {
            manager.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK).any { info ->
                val si = info.resolveInfo?.serviceInfo ?: return@any false
                si.packageName == expected.packageName && si.name == expected.className
            }
        }.getOrDefault(false)
    }

    fun canDrawOverlays(context: Context): Boolean = Settings.canDrawOverlays(context)

    fun accessibilitySettingsIntent(): Intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)

    fun overlaySettingsIntent(context: Context): Intent = Intent(
        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
        Uri.parse("package:${context.packageName}"),
    )

    /** 电池/后台限制设置（小米等国产系统容易杀后台，提示用户去关限制）。 */
    fun appDetailsIntent(context: Context): Intent = Intent(
        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
        Uri.parse("package:${context.packageName}"),
    )
}