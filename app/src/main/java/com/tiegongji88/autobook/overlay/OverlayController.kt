package com.tiegongji88.autobook.overlay

import android.content.Context
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import com.tiegongji88.R
import com.tiegongji88.core.Money
import com.tiegongji88.data.db.CategoryEntity
import com.tiegongji88.data.model.TxnKind
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.min

/** 悬浮窗里展示的一条草稿（数据来自刚落库的 PENDING 草稿）。 */
data class OverlayItem(
    val draftId: Long,
    val kind: TxnKind,
    val amountCents: Long,
    val merchant: String,
    val note: String,
    val occurredAt: Long,
    val categoryId: Long?,
    val sceneLabel: String,
    /** 付款方式提示（如「广发银行储蓄卡(1105)」），显示在标题行里，只读 */
    val accountHint: String = "",
)

/** 用户点“确认入账”时，每一条勾选并校验通过的草稿。 */
data class OverlayEdit(
    val draftId: Long,
    val kind: TxnKind,
    val amountCents: Long,
    val categoryId: Long,
    val merchant: String,
    val note: String,
)

/**
 * 自动记账悬浮窗（文档 6.8）。
 *
 * - TYPE_APPLICATION_OVERLAY，单实例；显示期间 isShowing=true，服务与流水线据此忽略新事件，防递归；
 * - 最多 10 条，默认全选；金额可改（校验 >0、最多两位小数，校验失败不关闭）；
 * - 30 秒无操作自动关闭并回调 onTimeout；点“全部取消”回调 onCancel；确认只回调勾选项；
 * - 必须主线程调用；没有悬浮窗权限时 show() 直接返回 false，调用方把草稿留在首页待确认。
 */
object OverlayController {

    const val TIMEOUT_MS = 30_000L

    @Volatile
    var isShowing: Boolean = false
        private set

    private var rootView: View? = null
    private var windowManager: WindowManager? = null
    private var mainHandler: Handler? = null

    /**
     * 显示悬浮窗。**返回 null 表示成功；否则返回失败原因短码**（写进诊断日志，便于排查“付款后没弹窗”）。
     */
    fun show(
        context: Context,
        items: List<OverlayItem>,
        categories: List<CategoryEntity>,
        onConfirm: (List<OverlayEdit>) -> Unit,
        onCancel: () -> Unit,
        onTimeout: () -> Unit,
    ): String? {
        if (Looper.myLooper() != Looper.getMainLooper()) return "NOT_MAIN_THREAD"
        // 防御（v0.7.5）：isShowing 若和 rootView 不一致，以 rootView 为准，避免“卡死 true 再也弹不出来”
        if (isShowing && rootView == null) isShowing = false
        if (isShowing) return "ALREADY_SHOWING"
        val shown = items.take(10)
        if (shown.isEmpty()) return "EMPTY_ITEMS"
        val appContext = context.applicationContext
        if (!com.tiegongji88.autobook.runtime.AutoBookPermissions.canDrawOverlays(appContext)) return "NO_OVERLAY_PERMISSION"
        val wm = appContext.getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return "NO_WINDOW_MANAGER"

        val inflater = LayoutInflater.from(appContext)
        val root = inflater.inflate(R.layout.overlay_draft_list, null) as LinearLayout
        val container = root.findViewById<LinearLayout>(R.id.overlay_rows)
        val title = root.findViewById<TextView>(R.id.overlay_title)
        val error = root.findViewById<TextView>(R.id.overlay_error)
        val scroll = root.findViewById<ScrollView>(R.id.overlay_scroll)
        title.text = "自动记账 · 待确认（${shown.size} 条）"

        class Row(
            val item: OverlayItem,
            val check: CheckBox,
            val amount: EditText,
            val category: Spinner,
            val merchant: EditText,
            val note: EditText,
            val categoryIds: List<Long>,
        )

        val rows = ArrayList<Row>()
        val timeFormat = SimpleDateFormat("M月d日 HH:mm", Locale.CHINA)

        shown.forEach { item ->
            val rowView = inflater.inflate(R.layout.item_overlay_draft, container, false)
            val check = rowView.findViewById<CheckBox>(R.id.draft_check)
            val header = rowView.findViewById<TextView>(R.id.draft_header)
            val amount = rowView.findViewById<EditText>(R.id.draft_amount)
            val category = rowView.findViewById<Spinner>(R.id.draft_category)
            val merchant = rowView.findViewById<EditText>(R.id.draft_merchant)
            val note = rowView.findViewById<EditText>(R.id.draft_note)

            val kindLabel = if (item.kind == TxnKind.EXPENSE) "支出" else "收入"
            header.text = listOf(
                item.sceneLabel,
                kindLabel,
                timeFormat.format(Date(item.occurredAt)),
                item.accountHint,
            ).filter { it.isNotBlank() }
                .joinToString(" · ")
            amount.setText(Money.formatCents(item.amountCents))
            merchant.setText(item.merchant)
            note.setText(item.note)

            val candidates = categories.filter { it.kind == item.kind }
            val ids = candidates.map { it.id }
            val names = candidates.map { it.name }.ifEmpty { listOf("（无分类）") }
            val adapter = ArrayAdapter(appContext, android.R.layout.simple_spinner_item, names)
            adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
            category.adapter = adapter
            val selected = ids.indexOf(item.categoryId)
            if (selected >= 0) category.setSelection(selected)

            container.addView(rowView)
            rows += Row(item, check, amount, category, merchant, note, ids)
        }

        val density = appContext.resources.displayMetrics.density
        val maxHeight = (appContext.resources.displayMetrics.heightPixels * 0.5f).toInt()
        scroll.layoutParams = scroll.layoutParams.apply {
            height = min(maxHeight, (rows.size * 132 * density).toInt())
        }

        var closed = false
        val handler = Handler(Looper.getMainLooper())

        fun dismiss() {
            if (closed) return
            closed = true
            handler.removeCallbacksAndMessages(null)
            try {
                wm.removeView(root)
            } catch (_: Throwable) {
                // 视图可能已被系统移走；不能再抛出去把无障碍服务带崩
            }
            rootView = null
            windowManager = null
            mainHandler = null
            isShowing = false
        }

        var reschedule: () -> Unit = {}
        reschedule = {
            handler.removeCallbacksAndMessages(null)
            handler.postDelayed({
                if (!closed) {
                    // 30 秒无操作：关闭并标 EXPIRED，不写账单
                    dismiss()
                    onTimeout()
                }
            }, TIMEOUT_MS)
        }

        // 用户碰一下面板/改一个字就重新计时，避免正在填金额时被超时关掉
        root.setOnTouchListener { _, e ->
            if (e.action == MotionEvent.ACTION_DOWN) reschedule()
            false
        }
        rows.forEach { row ->
            val watcher = object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = reschedule()
                override fun afterTextChanged(s: Editable?) = Unit
            }
            row.amount.addTextChangedListener(watcher)
            row.merchant.addTextChangedListener(watcher)
            row.note.addTextChangedListener(watcher)
        }

        root.findViewById<Button>(R.id.overlay_confirm).setOnClickListener {
            val edits = ArrayList<OverlayEdit>()
            var invalid: String? = null
            for (row in rows) {
                if (!row.check.isChecked) continue
                val cents = Money.parseYuanToCents(row.amount.text?.toString())
                val categoryId = row.categoryIds.getOrNull(row.category.selectedItemPosition) ?: -1L
                if (cents == null || cents <= 0) {
                    invalid = "金额要大于 0，最多两位小数"
                    break
                }
                if (categoryId <= 0) {
                    invalid = "请给勾选的账单选一个分类"
                    break
                }
                edits += OverlayEdit(
                    draftId = row.item.draftId,
                    kind = row.item.kind,
                    amountCents = cents,
                    categoryId = categoryId,
                    merchant = row.merchant.text?.toString()?.trim().orEmpty(),
                    note = row.note.text?.toString()?.trim().orEmpty(),
                )
            }
            if (invalid != null) {
                error.visibility = View.VISIBLE
                error.text = invalid
                reschedule()
                return@setOnClickListener
            }
            if (edits.isEmpty()) {
                error.visibility = View.VISIBLE
                error.text = "至少勾选一条再确认"
                reschedule()
                return@setOnClickListener
            }
            dismiss()
            onConfirm(edits)
        }

        root.findViewById<Button>(R.id.overlay_cancel).setOnClickListener {
            dismiss()
            onCancel()
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.FILL_HORIZONTAL
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        }

        return try {
            wm.addView(root, params)
            rootView = root
            windowManager = wm
            mainHandler = handler
            isShowing = true
            reschedule()
            null
        } catch (t: Throwable) {
            // 权限被临时收回/系统拒绝加窗：不崩溃，草稿已在待确认列表里
            isShowing = false
            "ADD_FAILED:" + t.javaClass.simpleName
        }
    }

    /** 无障碍服务被关掉/进程退出时，把悬浮窗收掉，避免野窗口留在屏幕上。 */
    fun dismissOnServiceDestroy() {
        val root = rootView ?: return
        val wm = windowManager
        val h = mainHandler ?: return
        val run = Runnable {
            h.removeCallbacksAndMessages(null)
            try {
                wm?.removeView(root)
            } catch (_: Throwable) {
            }
            rootView = null
            windowManager = null
            mainHandler = null
            isShowing = false
        }
        if (Looper.myLooper() == Looper.getMainLooper()) run.run() else h.post(run)
    }
}