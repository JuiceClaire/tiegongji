package com.tiegongji88.debug

import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import com.tiegongji88.R
import com.tiegongji88.TiegongjiApp
import kotlinx.coroutines.runBlocking

/**
 * 自动记账调试页（仅 debug 包，Release 不包含）。
 *
 * 7 个场景按钮 + 1 个「触发内容变化」按钮（AC-14）。
 * 无障碍服务开了 flagIncludeNotImportantViews，页面上的文字都会进快照：
 * 所以按钮/说明/状态全部用中性词，只有「模拟文字区」带场景文案，和真实支付页的文字结构一致；
 * 而且页面文字在点「触发内容变化」时**保持完全不变**（只切一个 1x1 隐形 View 的显隐），
 * 这样同一页面的指纹不变，才能真正验证“5 秒内不重复弹窗”。
 *
 * 支持 adb 带场景名启动：--es scene WECHAT_TRANSFER_OUT。
 */
class DebugPayActivity : ComponentActivity() {

    private lateinit var paymentLines: LinearLayout
    private lateinit var statusView: TextView
    private lateinit var bumpView: View

    private var sceneIndex = 0

    private val scenes: List<Pair<String, List<String>>> = listOf(
        "微信转出" to listOf("微信支付", "转账成功", "¥25.80", "收款方 张三", "支付方式 零钱"),
        "微信收款" to listOf("微信支付", "收款到账", "¥100.00", "收款方 张三", "已存入零钱"),
        "微信发红包" to listOf("微信红包", "红包已发出", "¥88.00", "恭喜发财，大吉大利"),
        "微信收红包" to listOf("微信红包", "红包已领取", "¥12.34", "已存入零钱"),
        "支付宝发红包" to listOf("支付宝红包", "红包已发出", "¥66.00"),
        "支付宝收红包" to listOf("支付宝红包", "红包已领取", "¥6.66", "已收"),
        "支付宝收款" to listOf("支付宝收款", "收款成功", "¥50.00", "已存入余额"),
    )

    private val sceneIds = listOf(
        "WECHAT_TRANSFER_OUT",
        "WECHAT_RECEIVE",
        "WECHAT_RED_PACKET_SEND",
        "WECHAT_RED_PACKET_RECEIVE",
        "ALIPAY_RED_PACKET_SEND",
        "ALIPAY_RED_PACKET_RECEIVE",
        "ALIPAY_RECEIVE",
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_debug_pay)
        paymentLines = findViewById(R.id.debug_payment_lines)
        statusView = findViewById(R.id.debug_status)
        bumpView = findViewById(R.id.debug_bump)
        val buttons = findViewById<LinearLayout>(R.id.debug_scene_buttons)

        var row: LinearLayout? = null
        for (index in scenes.indices) {
            if (index % 2 == 0) {
                row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    )
                }
                buttons.addView(row)
            }
            val btn = Button(this).apply {
                text = "场景 ${index + 1}"
                textSize = 12f
                isAllCaps = false
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener { showScene(index) }
            }
            row?.addView(btn)
        }

        val triggerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }
        triggerRow.addView(Button(this).apply {
            text = "⟳ 触发内容变化"
            textSize = 12f
            isAllCaps = false
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener { triggerContentChange() }
        })
        triggerRow.addView(Button(this).apply {
            text = "查看事件日志"
            textSize = 12f
            isAllCaps = false
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener { startActivity(Intent(this@DebugPayActivity, DebugLogActivity::class.java)) }
        })
        buttons.addView(triggerRow)

        // AC-15/AC-16 验收：直接塞 3 条测试草稿并弹悬浮窗（勾 2 条只写 2 条）
        val multiRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }
        multiRow.addView(Button(this).apply {
            text = "多笔测试"
            textSize = 12f
            isAllCaps = false
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener {
                val app = application as TiegongjiApp
                Thread { runBlocking { app.autoBook.debugPreviewMultiDraft() } }.start()
            }
        })
        buttons.addView(multiRow)

        val requested = intent.getStringExtra("scene")
        val requestedIndex = sceneIds.indexOf(requested)
        showScene(if (requestedIndex >= 0) requestedIndex else 0)
    }

    private fun showScene(index: Int) {
        sceneIndex = index
        val lines = scenes[index].second
        paymentLines.removeAllViews()
        lines.forEachIndexed { i, line ->
            val tv = TextView(this).apply {
                text = line
                textSize = if (i == 2) 22f else 14f
                if (i == 2) setTypeface(typeface, Typeface.BOLD)
                setTextColor(0xFF1F2A24.toInt())
                setPadding(0, 4, 0, 4)
            }
            paymentLines.addView(tv)
        }
        paymentLines.addView(bumpView)
        renderStatus()
    }

    /** 只切 1x1 隐形 View 的显隐：会触发 WINDOW_CONTENT_CHANGED，但不会改变任何文字。 */
    private fun triggerContentChange() {
        bumpView.visibility = if (bumpView.visibility == View.VISIBLE) View.GONE else View.VISIBLE
    }

    private fun renderStatus() {
        statusView.text = "已选 ${sceneIndex + 1}：${scenes[sceneIndex].first}（${sceneIds[sceneIndex]}）"
    }

    override fun onResume() {
        super.onResume()
        renderStatus()
    }
}