package com.tiegongji88.autobook.runtime

import android.content.Context
import com.tiegongji88.BuildConfig
import com.tiegongji88.auto.BudgetNotifier
import com.tiegongji88.autobook.core.AutoBookPipeline
import com.tiegongji88.autobook.model.AutoBookReason
import com.tiegongji88.autobook.model.Clock
import com.tiegongji88.autobook.model.ConfigProvider
import com.tiegongji88.autobook.model.PageSnapshot
import com.tiegongji88.autobook.model.ParseMode
import com.tiegongji88.autobook.model.PipelineResult
import com.tiegongji88.autobook.model.Platform
import com.tiegongji88.autobook.model.RuleConfig
import com.tiegongji88.autobook.model.SceneType
import com.tiegongji88.autobook.model.SessionProvider
import com.tiegongji88.autobook.overlay.OverlayController
import com.tiegongji88.autobook.overlay.OverlayEdit
import com.tiegongji88.autobook.overlay.OverlayItem
import com.tiegongji88.autobook.parse.AutoBillParser
import com.tiegongji88.autobook.parse.LocalHeuristicParser
import com.tiegongji88.core.Dates
import com.tiegongji88.data.LedgerRepository
import com.tiegongji88.data.db.AppDatabase
import com.tiegongji88.data.db.DraftEntity
import com.tiegongji88.data.model.TxnKind
import com.tiegongji88.diagnostics.DiagLog
import com.tiegongji88.autobook.model.BillDraft
import java.time.YearMonth
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 无障碍自动记账的 Android 集成层：把纯 Kotlin 流水线接到 Room、悬浮窗、诊断日志和预算提醒上。
 *
 * 离线红线：本 App 不申请 INTERNET。解析器保留远程实现与单测（AutoBillParser/RemoteBillParser），
 * 但这里固定 LOCAL + 空 baseUrl，等于永不联网。
 */
class AutoBookRuntime(
    context: Context,
    private val repo: LedgerRepository,
    db: AppDatabase,
) {
    private val appContext = context.applicationContext
    private val prefs = AutoBookPrefs.get(appContext)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val rules: RuleConfig = RuleConfig().let { base ->
        // debug 包额外监听本 App 的模拟支付页（DebugPayActivity）；标准版只有微信/支付宝。
        if (BuildConfig.DEBUG) base.copy(allowedPackages = base.allowedPackages + appContext.packageName) else base
    }

    private val configProvider = object : ConfigProvider {
        override fun isEnabled(): Boolean = prefs.enabled
        override fun rules(): RuleConfig = rules
    }

    private val dedupStore = RoomDedupStore(db.dedupDao(), rules.dedupTtlMs, rules.failCooldownMs)

    private val pipeline = AutoBookPipeline(
        clock = Clock { System.currentTimeMillis() },
        // 本 App 是本地单用户账本，没有账号体系；总开关就是唯一门槛（测试用 Fake 覆盖 NOT_LOGGED_IN 分支）。
        session = object : SessionProvider {
            override fun isLoggedIn(): Boolean = true
        },
        config = configProvider,
        dedup = dedupStore,
        parser = AutoBillParser(
            remote = null,
            local = LocalHeuristicParser(),
            mode = ParseMode.LOCAL,
            baseUrl = "",
        ),
        overlayBusy = { OverlayController.isShowing },
        appVersion = BuildConfig.VERSION_NAME,
    )

    /** 处理一页快照：跑流水线 → 落草稿 → （有权限就）弹悬浮窗确认。 */
    suspend fun handlePage(page: PageSnapshot): PipelineResult {
        val result = pipeline.process(page)
        when (result) {
            is PipelineResult.Ignored -> {
                AutoBookEventLog.add(page.packageName, result.reason.name, elapsedMs = result.elapsedMs)
                val details = mutableMapOf<String, Any?>(
                    "reason" to result.reason.name,
                    "package" to page.packageName,
                    "durationMs" to result.elapsedMs,
                )
                // 被忽略时补几个“不含正文”的布尔/长度特征（排障用，不泄露内容）：
                // 下次再遇到分类不上，能立刻知道是“没文字”还是“有文字但没命中关键词”。
                if (result.reason == AutoBookReason.SCENE_UNKNOWN ||
                    result.reason == AutoBookReason.NOT_PAYMENT_PAGE ||
                    result.reason == AutoBookReason.PARSE_EMPTY
                ) {
                    val t = com.tiegongji88.autobook.core.TextSanitizer.sanitize(page.nodes, rules)
                    details["length"] = t.length
                    details["payOk"] = t.contains("支付成功") || t.contains("付款成功") || t.contains("交易成功")
                    details["yuan"] = t.contains("¥") || t.contains("￥")
                    details["okWord"] = t.contains("成功")
                }
                DiagLog.log("autobook", "ignored", details)
            }

            is PipelineResult.Success -> onSuccess(result)
        }
        return result
    }

    private suspend fun onSuccess(result: PipelineResult.Success) {
        val payApp = when (result.scene.platform) {
            Platform.WECHAT -> "微信"
            Platform.ALIPAY -> "支付宝"
        }
        // 软去重（v0.7.4）：同一笔付款的页面文字稍有变化（广告/未读条数/时间），指纹就变了，光靠指纹挡不住重复弹窗。
        // 兜底：最近 SOFT_DEDUPE_WINDOW_MS 内已有同金额同方向的已入账或待确认记录 → 不再新建草稿/弹窗。
        val since = System.currentTimeMillis() - SOFT_DEDUPE_WINDOW_MS
        val softDup = result.drafts.firstOrNull { repo.hasRecentSameAmount(it.amountCents, it.kind, since) }
        if (softDup != null) {
            AutoBookEventLog.add(
                packageName = payApp,
                outcome = "SOFT_DUPLICATE",
                scene = result.scene.label,
                fingerprintPrefix = result.fingerprint.take(8),
                parseMode = result.parseMode.name,
                elapsedMs = result.elapsedMs,
            )
            DiagLog.log(
                "autobook",
                "ignored",
                mapOf("reason" to "SOFT_DUPLICATE", "package" to payApp, "durationMs" to result.elapsedMs),
            )
            return
        }
        val saved = repo.offerAutoBookDrafts(
            pipelineFingerprint = result.fingerprint,
            scene = result.scene.name,
            parseMode = result.parseMode.name,
            payApp = payApp,
            drafts = result.drafts,
            sourceText = result.text,
        )
        AutoBookEventLog.add(
            packageName = payApp,
            outcome = if (saved.isEmpty()) "DUPLICATE" else "OK",
            scene = result.scene.label,
            fingerprintPrefix = result.fingerprint.take(8),
            parseMode = result.parseMode.name,
            elapsedMs = result.elapsedMs,
        )
        DiagLog.log(
            "autobook",
            "prepared",
            mapOf(
                "scene" to result.scene.name,
                "fingerprint" to result.fingerprint.take(8),
                "draftCount" to saved.size,
                "parseMode" to result.parseMode.name,
                "durationMs" to result.elapsedMs,
            ),
        )
        if (saved.isEmpty()) return
        // v0.7.5「无需弹窗自动记账入账」：开关打开 → 不弹窗，直接按解析结果入账；
        // 开关关闭（默认）→ 弹悬浮窗，用户点「确认入账」才写账本。
        if (AutoBookPrefs.get(appContext).autoConfirm) {
            autoConfirmDrafts(saved)
            return
        }
        showOverlayFor(saved)
    }

    /**
     * 自动入账（开关打开时）：把刚落的 PENDING 草稿直接确认入账。
     * 仍然走 repo.confirmDraft 的 Room 事务（markConfirmed 行数!=1 中止 + txn.draftId 唯一索引），
     * 所以即使重复调用也不会入两笔。
     */
    private suspend fun autoConfirmDrafts(saved: List<DraftEntity>) {
        val cats = repo.categories()
        var confirmed = 0
        saved.forEach { d ->
            if (d.amountCents <= 0) return@forEach
            val categoryId = d.suggestedCategoryId
                ?: cats.firstOrNull { it.name == "其他" && it.kind == d.kind }?.id
                ?: cats.firstOrNull { it.kind == d.kind }?.id
                ?: return@forEach
            val date = Dates.fromEpochMillis(d.occurredAt)
            val result = repo.confirmDraft(
                draftId = d.id,
                kind = d.kind,
                amountCents = d.amountCents,
                categoryId = categoryId,
                date = date,
                note = d.note,
                merchant = d.merchant,
                merchantLegal = d.merchantLegal,
            )
            if (result is LedgerRepository.ConfirmResult.Confirmed) {
                confirmed++
                checkBudgetWarnings(YearMonth.from(date))
            }
        }
        AutoBookEventLog.add(appContext.packageName, "AUTO_CONFIRMED:$confirmed/${saved.size}")
        DiagLog.log("autobook", "auto_confirmed", mapOf("confirmed" to confirmed, "requested" to saved.size))
    }

    /**
     * 仅 debug 验收用（AC-15/AC-16）：不走无障碍，直接插 3 条测试草稿并弹悬浮窗，
     * 用来验证「3 条里勾 2 条只写 2 条」「改金额后按改后的数值入账」。Release 里这个函数直接返回 false。
     */
    suspend fun debugPreviewMultiDraft(): Boolean {
        if (!BuildConfig.DEBUG) return false
        val now = System.currentTimeMillis()
        val drafts = listOf(
            BillDraft(1111, TxnKind.EXPENSE, "餐饮", "测试商户甲", occurredAt = now, note = "多笔1", confidence = 0.9),
            BillDraft(2222, TxnKind.EXPENSE, "交通", "测试商户乙", occurredAt = now, note = "多笔2", confidence = 0.9),
            BillDraft(3333, TxnKind.INCOME, "收款", "测试商户丙", occurredAt = now, note = "多笔3", confidence = 0.9),
        )
        val saved = repo.offerAutoBookDrafts(
            pipelineFingerprint = "debug-multi-$now",
            scene = SceneType.WECHAT_TRANSFER_OUT.name,
            parseMode = ParseMode.LOCAL.name,
            payApp = "微信",
            drafts = drafts,
            sourceText = "多笔测试",
        )
        if (saved.isEmpty()) return false
        showOverlayFor(saved)
        return true
    }

    private suspend fun showOverlayFor(saved: List<DraftEntity>) {
        if (!AutoBookPermissions.canDrawOverlays(appContext)) {
            // 没有悬浮窗权限：不崩溃，草稿已经是 PENDING，首页「待确认」里能看到
            DiagLog.log("autobook", "overlay_permission_missing", mapOf("draftCount" to saved.size))
            AutoBookEventLog.add(appContext.packageName, "OVERLAY_PERMISSION_MISSING")
            // v0.7.5 兜底：弹窗没权限时发一条通知提醒，点一下直达待确认页（否则用户压根不知道）
            AutoBookNotifier.notifyPending(appContext, saved.size, saved.firstOrNull()?.amountCents)
            return
        }

        val categories = repo.categories()
        val items = saved.map { d ->
            OverlayItem(
                draftId = d.id,
                kind = d.kind,
                amountCents = d.amountCents,
                merchant = d.merchant,
                note = d.note,
                occurredAt = d.occurredAt,
                categoryId = d.suggestedCategoryId,
                sceneLabel = sceneLabelOf(d.scene),
                accountHint = d.accountHint,
            )
        }
        // v0.7.5：show() 返回 null = 成功；否则返回失败原因短码（NOT_MAIN_THREAD/ALREADY_SHOWING/NO_OVERLAY_PERMISSION/ADD_FAILED:xxx）
        val failReason = withContext(Dispatchers.Main) {
            OverlayController.show(
                context = appContext,
                items = items,
                categories = categories,
                onConfirm = { edits -> onOverlayConfirm(edits) },
                onCancel = { onOverlayCancel(items.map { it.draftId }) },
                onTimeout = { onOverlayTimeout(items.map { it.draftId }) },
            )
        }
        if (failReason != null) {
            DiagLog.log(
                "autobook",
                "overlay_not_shown",
                mapOf("reason" to failReason, "draftCount" to saved.size),
            )
            AutoBookEventLog.add(appContext.packageName, "OVERLAY_FAIL:" + failReason)
            AutoBookNotifier.notifyPending(appContext, saved.size, saved.firstOrNull()?.amountCents)
        }
    }

    private fun sceneLabelOf(sceneName: String): String =
        SceneType.entries.firstOrNull { it.name == sceneName }?.label ?: sceneName

    private fun onOverlayConfirm(edits: List<OverlayEdit>) {
        scope.launch {
            var confirmed = 0
            edits.forEach { e ->
                val draft: DraftEntity = repo.draftById(e.draftId) ?: return@forEach
                val date = Dates.fromEpochMillis(draft.occurredAt)
                val outcome = repo.confirmDraft(
                    draftId = e.draftId,
                    kind = e.kind,
                    amountCents = e.amountCents,
                    categoryId = e.categoryId,
                    date = date,
                    note = e.note,
                    merchant = e.merchant,
                    merchantLegal = draft.merchantLegal,
                )
                if (outcome is LedgerRepository.ConfirmResult.Confirmed) {
                    confirmed++
                    checkBudgetWarnings(YearMonth.from(date))
                }
            }
            AutoBookEventLog.add(appContext.packageName, "CONFIRMED:$confirmed/${edits.size}")
            DiagLog.log(
                "autobook",
                "overlay_confirmed",
                mapOf("confirmed" to confirmed, "requested" to edits.size),
            )
        }
    }

    private fun onOverlayCancel(ids: List<Long>) {
        scope.launch {
            ids.forEach { repo.dismissDraft(it) }
            AutoBookEventLog.add(appContext.packageName, "CANCELLED")
            DiagLog.log("autobook", "overlay_cancelled", mapOf("count" to ids.size))
        }
    }

    private fun onOverlayTimeout(ids: List<Long>) {
        scope.launch {
            repo.expireDrafts(ids)
            AutoBookEventLog.add(appContext.packageName, "EXPIRED")
            DiagLog.log("autobook", "overlay_expired", mapOf("count" to ids.size))
        }
    }

    /** 确认入账后查当月预算：≥80% / ≥100% 各提醒一次（和手动入账同一条逻辑）。 */
    private suspend fun checkBudgetWarnings(month: YearMonth) {
        val due = runCatching { repo.budgetWarningsDue(month) }.getOrNull() ?: return
        due.forEach { warning ->
            BudgetNotifier.notifyBudgetWarning(appContext, warning)
            repo.markBudgetWarned(warning.budgetId, warning.newWarned80, warning.newWarned100)
        }
    }

    private companion object {
        /** 软去重窗口：10 分钟内同金额同方向视为同一笔（只挡“页面文字变了”的重复，不改正常流程）。 */
        const val SOFT_DEDUPE_WINDOW_MS = 600_000L
    }
}