package com.tiegongji88.debug

import android.os.Bundle
import android.widget.Button
import android.widget.TextView
import androidx.activity.ComponentActivity
import com.tiegongji88.R
import com.tiegongji88.autobook.runtime.AutoBookEventLog
import com.tiegongji88.autobook.runtime.AutoBookPermissions
import com.tiegongji88.autobook.runtime.AutoBookPrefs

/**
 * 自动记账调试日志页（仅 debug 包，AC-22）。
 * 展示最近事件环形日志：时间、包名、忽略原因/命中场景、指纹前 8 位、解析方式、耗时。
 * 只在进入/点刷新时更新，避免每秒改文字造成无意义的事件风暴。
 */
class DebugLogActivity : ComponentActivity() {

    private lateinit var statusView: TextView
    private lateinit var logView: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_debug_log)
        statusView = findViewById(R.id.debug_log_status)
        logView = findViewById(R.id.debug_log_text)
        findViewById<Button>(R.id.debug_log_refresh).setOnClickListener { refresh() }
        refresh()
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        val prefs = AutoBookPrefs.get(this)
        statusView.text = buildString {
            append("总开关=").append(if (prefs.enabled) "开" else "关")
            append(" · 无障碍=").append(if (AutoBookPermissions.isAccessibilityEnabled(this@DebugLogActivity)) "已开" else "未开")
            append(" · 悬浮窗=").append(if (AutoBookPermissions.canDrawOverlays(this@DebugLogActivity)) "已授权" else "未授权")
        }
        val entries = AutoBookEventLog.snapshot().takeLast(40).reversed()
        logView.text = if (entries.isEmpty()) {
            "（还没有事件）"
        } else {
            entries.joinToString("\n") { AutoBookEventLog.format(it) }
        }
    }
}