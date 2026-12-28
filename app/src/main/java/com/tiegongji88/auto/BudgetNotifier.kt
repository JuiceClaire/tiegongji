package com.tiegongji88.auto

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.tiegongji88.MainActivity
import com.tiegongji88.R
import com.tiegongji88.core.Money

/**
 * 只负责预算提醒通知。
 * 自动读屏/通知抓草稿的旧逻辑已移除，预算提醒是现在唯一的主动通知。
 */
object BudgetNotifier {
    private const val CHANNEL_ID = "budget_warning"
    private const val NOTIFY_BASE_ID = 2000

    private fun ensureChannel(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.budget_channel_name),
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply { description = context.getString(R.string.budget_channel_desc) }
        )
    }

    fun notifyBudgetWarning(context: Context, warning: com.tiegongji88.data.LedgerRepository.BudgetWarning) {
        ensureChannel(context)
        val intent = Intent(context, MainActivity::class.java).apply {
            action = MainActivity.ACTION_OPEN_BUDGET
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pending = PendingIntent.getActivity(
            context,
            NOTIFY_BASE_ID + warning.budgetId.toInt(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val scope = warning.categoryName ?: "本月总预算"
        val title = if (warning.reached100) "$scope 已花完" else "$scope 快见底了"
        val pct = (warning.spentCents * 100 / warning.limitCents).toInt()
        val body = "已花 ${Money.display(warning.spentCents)} / 预算 ${Money.display(warning.limitCents)}" +
            "（$pct%）。点一下看看预算。"
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notify)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(pending)
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(NOTIFY_BASE_ID + warning.budgetId.toInt(), notification)
        } catch (_: SecurityException) {
            // 没给通知权限：预算页里照样能看到进度条
        }
    }
}
