package com.tiegongji88.auto

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.tiegongji88.TiegongjiApp
import com.tiegongji88.data.db.DraftEntity
import com.tiegongji88.data.model.TxnSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * 通知栏通道：读微信/支付宝/美团/抖音的支付通知，生成待确认草稿。
 *
 * 只读通知，不做任何点击或操作。用户在系统设置里授权后才工作，
 * 而且 App 内还有独立开关（见 AutoSettings），关掉就立刻停。
 */
class PaymentNotificationListener : NotificationListenerService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        if (!AutoSettings.notificationChannelEnabled(this)) return

        val pkg = sbn.packageName ?: return
        val extras = sbn.notification?.extras ?: return

        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
        val body = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()
            ?: extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.joinToString("\n") { it.toString() }

        val bill = BillParser.parseNotification(pkg, title, body) ?: return
        // 金额没认出来也存草稿，但标记出来让用户核对——比丢掉一笔账好
        val amount = bill.amountCents ?: 0L
        val now = System.currentTimeMillis()
        val occurredAt = if (sbn.postTime > 0) sbn.postTime else now

        val repo = (application as TiegongjiApp).repository
        scope.launch {
            val categoryId = bill.suggestedCategoryName?.let { name ->
                repo.categories().firstOrNull { it.name == name && it.kind == bill.kind }?.id
            }
            val fingerprint = BillParser.fingerprint(
                payApp = bill.payApp,
                kind = bill.kind,
                amountCents = bill.amountCents,
                merchant = bill.merchant,
                timestampMillis = occurredAt,
            )
            val rawText = listOfNotNull(title, body).joinToString("\n")
            val draft = DraftEntity(
                kind = bill.kind,
                amountCents = amount,
                suggestedCategoryId = categoryId,
                merchant = bill.merchant,
                note = "",
                source = TxnSource.NOTIFICATION,
                payApp = bill.payApp.label,
                occurredAt = occurredAt,
                createdAt = now,
                fingerprint = fingerprint,
                rawText = rawText.take(500),
                needsCloudHelp = !bill.confident,
            )
            if (repo.offerDraft(draft)) {
                val saved = repo.draftByFingerprint(fingerprint) ?: draft
                DraftNotifier.notifyDraft(
                    this@PaymentNotificationListener,
                    saved,
                    repo.draftCount(),
                )
            }
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}