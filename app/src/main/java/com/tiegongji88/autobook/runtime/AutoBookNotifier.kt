package com.tiegongji88.autobook.runtime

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
 * 悬浮窗弹不出来时的兜底提醒（v0.7.5）。
 *
 * 背景：2026-12-31 03:39 / 15:31 两笔支付宝付款，草稿都识别出来了，但当时悬浮窗权限被系统/更新弄没了
 * （诊断：`prepared ALIPAY_PAY` 紧跟着 `overlay_permission_missing`）——用户完全没被通知到，只能自己开 App 看到。
 * 现在：没有悬浮窗权限或加窗失败 → 发一条普通通知「自动记账：待你确认（¥xx）」，点一下直达「待确认」页。
 * 仅用于兜底；正常路径仍然是悬浮窗。
 */
object AutoBookNotifier {
    private const val CHANNEL_ID = "autobook_pending"
    private const val NOTIFY_ID = 3001

    private fun ensureChannel(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "自动记账待确认提醒", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "悬浮窗弹不出来时提醒你有待确认的自动记账账单"
            }
        )
    }

    fun notifyPending(context: Context, count: Int, amountCents: Long?) {
        if (count <= 0) return
        try {
            ensureChannel(context)
            val intent = Intent(context, MainActivity::class.java).apply {
                action = MainActivity.ACTION_OPEN_DRAFTS
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val pending = PendingIntent.getActivity(
                context,
                NOTIFY_ID,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val amountText = if (amountCents != null && amountCents > 0) "（${Money.display(amountCents)}）" else ""
            val text = "有 ${count} 笔自动记账待确认$amountText，点这里确认入账"
            val n = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notify)
                .setContentTitle("自动记账：待你确认")
                .setContentText(text)
                .setAutoCancel(true)
                .setContentIntent(pending)
                .build()
            NotificationManagerCompat.from(context).notify(NOTIFY_ID, n)
        } catch (_: Throwable) {
            // 通知失败也不影响主流程
        }
    }
}