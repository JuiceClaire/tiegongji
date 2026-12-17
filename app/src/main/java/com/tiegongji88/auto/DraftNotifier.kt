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
import com.tiegongji88.data.db.DraftEntity
import com.tiegongji88.data.model.TxnKind

/**
 * 草稿提醒。默认走通知栏（你选的方案）——不用额外权限、最稳。
 * 点通知直接进 App 的待确认列表。
 */
object DraftNotifier {

    private const val CHANNEL_ID = "draft_pending"
    private const val SUMMARY_ID = 1001

    fun ensureChannel(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.draft_channel_name),
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = context.getString(R.string.draft_channel_desc)
            setShowBadge(true)
        }
        manager.createNotificationChannel(channel)
    }

    /** 一条草稿一条提醒；同一笔重复触发时靠指纹已在入库前挡掉，这里不会重复响。 */
    fun notifyDraft(context: Context, draft: DraftEntity, pendingCount: Int) {
        ensureChannel(context)

        val intent = Intent(context, MainActivity::class.java).apply {
            action = MainActivity.ACTION_OPEN_DRAFTS
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pending = PendingIntent.getActivity(
            context,
            SUMMARY_ID,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val direction = if (draft.kind == TxnKind.EXPENSE) "支出" else "收入"
        val amountText = if (draft.amountCents > 0) Money.display(draft.amountCents) else "金额待填"
        val title = "$direction $amountText"
        val body = buildString {
            append(draft.payApp.ifBlank { "自动抓取" })
            if (draft.merchant.isNotBlank()) append(" · ").append(draft.merchant)
            append("　点一下核对入账")
            if (pendingCount > 1) append("（共 $pendingCount 笔待确认）")
        }

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notify)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(pending)
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .build()

        // Android 13+ 需要通知权限；没给就静默跳过，草稿仍在 App 里等着
        try {
            NotificationManagerCompat.from(context).notify(SUMMARY_ID, notification)
        } catch (_: SecurityException) {
            // 用户没给通知权限，不打扰；App 内的待确认列表照样能看到
        }
    }

    // ---------- 预算警告 ----------

    private const val BUDGET_CHANNEL_ID = "budget_warning"
    private const val BUDGET_NOTIFY_BASE_ID = 2000

    private fun ensureBudgetChannel(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(BUDGET_CHANNEL_ID) != null) return
        manager.createNotificationChannel(
            NotificationChannel(
                BUDGET_CHANNEL_ID,
                context.getString(R.string.budget_channel_name),
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply { description = context.getString(R.string.budget_channel_desc) }
        )
    }

    /**
     * 预算警告：≥80% 提醒一次、≥100% 再提醒一次（防重复由调用方 markBudgetWarned 保证）。
     * 点通知进预算页。
     */
    fun notifyBudgetWarning(context: Context, warning: com.tiegongji88.data.LedgerRepository.BudgetWarning) {
        ensureBudgetChannel(context)
        val intent = Intent(context, MainActivity::class.java).apply {
            action = MainActivity.ACTION_OPEN_BUDGET
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pending = PendingIntent.getActivity(
            context,
            BUDGET_NOTIFY_BASE_ID + warning.budgetId.toInt(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val scope = warning.categoryName ?: "本月总预算"
        val title = if (warning.reached100) "$scope 已花完" else "$scope 快见底了"
        val pct = (warning.spentCents * 100 / warning.limitCents).toInt()
        val body = "已花 ${Money.display(warning.spentCents)} / 预算 ${Money.display(warning.limitCents)}" +
            "（$pct%）。点一下看看预算。"
        val notification = NotificationCompat.Builder(context, BUDGET_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notify)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(pending)
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .build()
        try {
            NotificationManagerCompat.from(context)
                .notify(BUDGET_NOTIFY_BASE_ID + warning.budgetId.toInt(), notification)
        } catch (_: SecurityException) {
            // 没给通知权限：预算页里照样能看到进度条
        }
    }

    // ---------- 微信读屏受限提示 ----------

    private const val HINT_ID = 3001

    /** 微信空白页（读屏被限制）提示：引导改用截图记账。每次会话只发一次由服务控制。 */
    fun notifyWechatBlocked(context: Context) {
        ensureChannel(context)
        val intent = Intent(context, MainActivity::class.java).apply {
            action = MainActivity.ACTION_OPEN_DRAFTS
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pending = PendingIntent.getActivity(
            context,
            HINT_ID,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val body = "微信限制了读屏，请用截图记账：把支付截图分享给本 App 即可。"
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notify)
            .setContentTitle("读屏没抓到内容")
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(pending)
            .setAutoCancel(true)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(HINT_ID, notification)
        } catch (_: SecurityException) {
            // 没通知权限就不打扰
        }
    }
}