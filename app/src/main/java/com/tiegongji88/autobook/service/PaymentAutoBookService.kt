package com.tiegongji88.autobook.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import androidx.core.app.NotificationCompat
import com.tiegongji88.BuildConfig
import com.tiegongji88.MainActivity
import com.tiegongji88.R
import com.tiegongji88.TiegongjiApp
import com.tiegongji88.autobook.overlay.OverlayController
import com.tiegongji88.autobook.runtime.AutoBookPrefs
import com.tiegongji88.diagnostics.DiagLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * 无障碍自动记账服务（只读）。
 *
 * 明确不做的事：
 * - 不模拟点击/滑动/手势（全类没有 performAction / dispatchGesture / GestureDescription）；
 * - 标准版只监听微信和支付宝（debug 包额外监听本 App 的模拟支付页）；
 * - 总开关没开、悬浮窗正显示、包名不在白名单时立刻 return，什么都不采集；
 * - 无障碍回调里只做同步快照（深度 ≤30、节点 ≤600），解析与入库全在协程里，不阻塞系统回调。
 *
 * 前台保活（v0.7.1，真机实测后加）：
 * 小米/澎湃会在 App 退到后台约 1 分钟后把进程冻结（GreezeManager），
 * 冻结后系统不再把微信/支付宝的无障碍事件送进来 —— 用户付款时服务“装死”就是这个原因。
 * 所以总开关打开时用一条低优先级常驻通知把本服务抬成前台服务（specialUse），
 * 关闭总开关立即撤掉通知。
 */
class PaymentAutoBookService : AccessibilityService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val debouncer = EventDebouncer(DEBOUNCE_MS)

    @Volatile
    private var destroyed = false

    @Volatile
    private var keepAlive = false

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        DiagLog.log("autobook", "service_connected", mapOf("package" to packageName))
        // 运行时再声明一次：标准版只有两个支付 App；debug 包追加自己用来验收 DebugPayActivity。
        val info = serviceInfo ?: AccessibilityServiceInfo()
        info.eventTypes = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED or
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
        info.feedbackType = AccessibilityServiceInfo.FEEDBACK_GENERIC
        info.notificationTimeout = 100
        info.flags = AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS or
            AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS or
            AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        info.packageNames = watchedPackages().toTypedArray()
        serviceInfo = info
        syncForeground()
    }

    private fun watchedPackages(): List<String> {
        val base = listOf(WECHAT_PACKAGE, ALIPAY_PACKAGE)
        return if (BuildConfig.DEBUG) base + packageName else base
    }

    /** 总开关 ↔ 前台保活通知 保持一致。任何异常都只记诊断，不把无障碍服务带崩。 */
    internal fun syncForeground() {
        val want = !destroyed && AutoBookPrefs.get(this).enabled &&
            com.tiegongji88.autobook.runtime.AutoBookPermissions.isAccessibilityEnabled(this)
        if (want == keepAlive) return
        try {
            if (want) {
                ensureChannel()
                startForeground(NOTIFICATION_ID, buildNotification())
                keepAlive = true
                DiagLog.log("autobook", "keepalive_started")
            } else {
                stopForeground(STOP_FOREGROUND_REMOVE)
                keepAlive = false
                DiagLog.log("autobook", "keepalive_stopped")
            }
        } catch (t: Throwable) {
            // 个别 ROM 在后台拒绝 startForeground：不影响无障碍本身，只记一笔
            DiagLog.log("autobook", "keepalive_failed", mapOf("error" to t.javaClass.simpleName))
        }
    }

    private fun ensureChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "自动记账运行中", NotificationManager.IMPORTANCE_LOW).apply {
                description = "自动记账开启时显示，防止系统冻结后台进程导致收不到付款事件"
                setShowBadge(false)
            }
        )
    }

    private fun buildNotification(): Notification {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pending = PendingIntent.getActivity(
            this,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notify)
            .setContentTitle("自动记账运行中")
            .setContentText("只读识别微信/支付宝支付成功页，点确认才入账")
            .setOngoing(true)
            .setShowWhen(false)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(pending)
            .build()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // 设置页切换总开关后会 startService 过来，立刻同步前台保活状态（不用等下一次无障碍事件）
        syncForeground()
        return START_NOT_STICKY
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || destroyed) return
        syncForeground()
        val type = event.eventType
        if (type != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
            type != AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
        ) return

        val pkg = event.packageName?.toString() ?: return
        if (pkg !in watchedPackages()) return
        if (!AutoBookPrefs.get(this).enabled) return
        // 悬浮窗自己在屏上时不再处理事件：否则悬浮窗里的文字变化又会触发一轮识别
        if (OverlayController.isShowing) return

        val now = System.currentTimeMillis()
        if (!debouncer.shouldProcess(pkg, now)) return

        val root = runCatching { rootInActiveWindow }.getOrNull() ?: return
        val rootPkg = runCatching { root.packageName?.toString() }.getOrNull()
        if (rootPkg != null && rootPkg != pkg) return

        val snapshot = SnapshotAdapter.capture(
            root = root,
            packageName = pkg,
            windowClass = event.className?.toString(),
            capturedAt = now,
        )
        val app = application as? TiegongjiApp ?: return
        scope.launch {
            runCatching { app.autoBook.handlePage(snapshot) }
                .onFailure {
                    DiagLog.log("autobook", "handle_error", mapOf("error" to it.javaClass.simpleName))
                }
        }
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        destroyed = true
        instance = null
        try {
            if (keepAlive) stopForeground(STOP_FOREGROUND_REMOVE)
        } catch (_: Throwable) {
        }
        keepAlive = false
        OverlayController.dismissOnServiceDestroy()
        scope.cancel()
        DiagLog.log("autobook", "service_destroyed")
        super.onDestroy()
    }

    companion object {
        const val WECHAT_PACKAGE = "com.tencent.mm"
        const val ALIPAY_PACKAGE = "com.eg.android.AlipayGphone"
        private const val DEBOUNCE_MS = 350L
        private const val CHANNEL_ID = "autobook_keepalive"
        private const val NOTIFICATION_ID = 1001

        @Volatile
        private var instance: PaymentAutoBookService? = null

        /** 设置页切开关后立刻同步保活通知（服务没连上就等系统连上时自动同步）。 */
        fun requestSync() {
            val svc = instance ?: return
            Handler(Looper.getMainLooper()).post { runCatching { svc.syncForeground() } }
        }
    }
}