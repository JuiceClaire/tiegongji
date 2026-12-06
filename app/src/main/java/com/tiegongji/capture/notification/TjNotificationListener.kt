package com.tiegongji.capture.notification

import android.app.Notification
import android.content.ComponentName
import android.os.Build
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import com.tiegongji.TjApp
import com.tiegongji.data.repo.CaptureResult
import com.tiegongji.domain.model.Source
import com.tiegongji.domain.parse.RawEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * 通知监听（v1 的自动记账主力通道）。
 *
 * 原则：
 * - 只做三件事：过滤、抽文本、投递协程；解析和写库都离开 binder 线程
 * - 只处理白名单包（默认微信/支付宝）
 * - 同一条通知 1 秒内重复回调只处理一次
 * - 拿不到金额就静默丢弃，绝不打扰用户
 */
class TjNotificationListener : NotificationListenerService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** key -> elapsedRealtime，容量封顶防泄漏 */
    private val recent = object : LinkedHashMap<String, Long>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>?): Boolean =
            size > 256
    }

    private var minuteBucket: Long = 0
    private var minuteCount: Int = 0

    override fun onListenerConnected() {
        super.onListenerConnected()
        Log.i(TAG, "listener connected")
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val statusBar = sbn ?: return
        val notification: Notification = statusBar.notification ?: return

        val flags = notification.flags
        if (flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        if (statusBar.isOngoing) return

        val container = TjApp.instance.container
        val pkg = statusBar.packageName ?: return
        if (pkg !in container.settings.notificationWhitelist) return

        val title = NotificationText.title(notification)
        val body = NotificationText.body(notification)
        if (body.isBlank()) return

        if (!allowByDebounce(pkg, title, body)) return
        if (!allowByRateLimit()) return

        val postedAt = if (statusBar.postTime > 0) statusBar.postTime else System.currentTimeMillis()
        val raw = RawEvent(
            source = Source.NOTIFICATION,
            pkg = pkg,
            title = title,
            text = body,
            postedAt = postedAt,
        )

        scope.launch {
            try {
                val result = container.capture.handle(raw)
                when (result) {
                    is CaptureResult.Drafted -> onCaptured(container, result)
                    else -> Unit
                }
            } catch (t: Throwable) {
                Log.w(TAG, "capture failed", t)
            }
        }
    }

    private suspend fun onCaptured(container: com.tiegongji.AppContainer, result: CaptureResult.Drafted) {
        container.notifier.ensureChannels()
        if (result.autoPosted) {
            container.notifier.notifyPosted(
                com.tiegongji.core.money.Money.format(kotlin.math.abs(result.draft.amountCents)),
                result.draft.merchant,
            )
            return
        }
        if (!container.settings.draftNotificationEnabled) return
        val count = container.txns.draftCount()
        container.notifier.notifyDrafts(count)
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        Log.w(TAG, "listener disconnected, request rebind")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            requestRebind(ComponentName(this, TjNotificationListener::class.java))
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun allowByDebounce(pkg: String, title: String?, body: String): Boolean {
        val key = "$pkg|${title.orEmpty()}|${body.hashCode()}"
        val now = SystemClock.elapsedRealtime()
        synchronized(recent) {
            val last = recent[key]
            if (last != null && now - last < DEBOUNCE_MS) return false
            recent[key] = now
            return true
        }
    }

    /** 保险丝：每分钟最多 20 条，防止异常刷屏 */
    private fun allowByRateLimit(): Boolean {
        val bucket = SystemClock.elapsedRealtime() / 60_000L
        synchronized(this) {
            if (bucket != minuteBucket) {
                minuteBucket = bucket
                minuteCount = 0
            }
            if (minuteCount >= MAX_PER_MINUTE) return false
            minuteCount++
            return true
        }
    }

    companion object {
        private const val TAG = "TjNotif"
        private const val DEBOUNCE_MS = 1_000L
        private const val MAX_PER_MINUTE = 20
    }
}
