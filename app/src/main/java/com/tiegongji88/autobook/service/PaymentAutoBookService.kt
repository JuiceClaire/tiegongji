package com.tiegongji88.autobook.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.view.accessibility.AccessibilityEvent
import com.tiegongji88.BuildConfig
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
 */
class PaymentAutoBookService : AccessibilityService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val debouncer = EventDebouncer(DEBOUNCE_MS)

    @Volatile
    private var destroyed = false

    override fun onServiceConnected() {
        super.onServiceConnected()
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
    }

    private fun watchedPackages(): List<String> {
        val base = listOf(WECHAT_PACKAGE, ALIPAY_PACKAGE)
        return if (BuildConfig.DEBUG) base + packageName else base
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || destroyed) return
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
        OverlayController.dismissOnServiceDestroy()
        scope.cancel()
        DiagLog.log("autobook", "service_destroyed")
        super.onDestroy()
    }

    companion object {
        const val WECHAT_PACKAGE = "com.tencent.mm"
        const val ALIPAY_PACKAGE = "com.eg.android.AlipayGphone"
        private const val DEBOUNCE_MS = 350L
    }
}