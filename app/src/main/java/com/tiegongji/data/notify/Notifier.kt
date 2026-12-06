package com.tiegongji.data.notify

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.tiegongji.MainActivity
import com.tiegongji.R

/**
 * 通知：不弹悬浮窗（对照 Momi 报告，省掉 SYSTEM_ALERT_WINDOW 权限）。
 * - "待确认"通知：点击进待确认页
 * - "已记账"通知：低频，不打扰
 */
class Notifier(private val context: Context) {

    fun ensureChannels() {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_DRAFTS, "待确认账单", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "有新的自动记账草稿等待你确认"
            },
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_POSTED, "已记账", NotificationManager.IMPORTANCE_LOW).apply {
                description = "自动入账结果"
            },
        )
    }

    fun canNotify(): Boolean = NotificationManagerCompat.from(context).areNotificationsEnabled()

    fun notifyDrafts(count: Int) {
        if (count <= 0) {
            cancelDrafts()
            return
        }
        if (!canNotify()) return
        val notification = NotificationCompat.Builder(context, CHANNEL_DRAFTS)
            .setSmallIcon(R.drawable.ic_notify)
            .setContentTitle("有 $count 笔待确认")
            .setContentText("查看并确认自动记账草稿")
            .setContentIntent(reviewIntent())
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .build()
        runCatching { NotificationManagerCompat.from(context).notify(ID_DRAFTS, notification) }
    }

    fun notifyPosted(amountText: String, merchant: String?) {
        if (!canNotify()) return
        val notification = NotificationCompat.Builder(context, CHANNEL_POSTED)
            .setSmallIcon(R.drawable.ic_notify)
            .setContentTitle("已记 $amountText")
            .setContentText(merchant ?: "自动入账")
            .setContentIntent(reviewIntent())
            .setAutoCancel(true)
            .build()
        runCatching { NotificationManagerCompat.from(context).notify(ID_POSTED, notification) }
    }

    fun cancelDrafts() {
        runCatching { NotificationManagerCompat.from(context).cancel(ID_DRAFTS) }
    }

    private fun reviewIntent(): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            putExtra(MainActivity.EXTRA_SCREEN, MainActivity.SCREEN_REVIEW)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            context,
            REQ_REVIEW,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    companion object {
        const val CHANNEL_DRAFTS = "drafts"
        const val CHANNEL_POSTED = "posted"
        private const val ID_DRAFTS = 1001
        private const val ID_POSTED = 1002
        private const val REQ_REVIEW = 2001
    }
}
