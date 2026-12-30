package com.tiegongji88.data

import androidx.room.withTransaction
import com.tiegongji88.core.Dates
import com.tiegongji88.core.Hashing
import com.tiegongji88.data.db.AppDatabase
import com.tiegongji88.data.db.BudgetEntity
import com.tiegongji88.data.db.CategoryEntity
import com.tiegongji88.data.db.CategorySum
import com.tiegongji88.data.db.DraftEntity
import com.tiegongji88.data.db.TxnEntity
import com.tiegongji88.data.model.DraftStatus
import com.tiegongji88.data.model.TxnKind
import com.tiegongji88.data.model.TxnSource
import java.time.LocalDate
import java.time.YearMonth
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map

/** 一个月收支概览。 */
data class MonthOverview(
    val month: YearMonth,
    val expenseCents: Long,
    val incomeCents: Long,
) {
    val balanceCents: Long get() = incomeCents - expenseCents
}

/** 预算进度。limit 为 0 时不算进度，避免除零。 */
data class BudgetProgress(
    val budget: BudgetEntity,
    val categoryName: String?,
    val spentCents: Long,
) {
    val ratio: Float
        get() = if (budget.limitCents <= 0) 0f
        else (spentCents.toDouble() / budget.limitCents).toFloat().coerceIn(0f, 1f)

    val overBudget: Boolean get() = spentCents > budget.limitCents
    val remainingCents: Long get() = budget.limitCents - spentCents
}

/** 分类排行的一行。 */
data class CategoryRank(
    val categoryName: String,
    val iconName: String,
    val totalCents: Long,
    val count: Int,
    val share: Float,
)

class LedgerRepository(private val db: AppDatabase) {

    private val txnDao = db.txnDao()
    private val draftDao = db.draftDao()
    private val categoryDao = db.categoryDao()
    private val budgetDao = db.budgetDao()

    // ---------- 分类 ----------

    fun observeCategories(): Flow<List<CategoryEntity>> = categoryDao.observeAll()

    fun observeCategories(kind: TxnKind): Flow<List<CategoryEntity>> = categoryDao.observeByKind(kind)

    suspend fun categories(): List<CategoryEntity> = categoryDao.all()

    suspend fun addCategory(name: String, kind: TxnKind, iconName: String = "label") {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        if (categoryDao.byName(trimmed, kind) != null) return
        val nextOrder = categoryDao.all().filter { it.kind == kind }.size
        categoryDao.insert(
            CategoryEntity(name = trimmed, kind = kind, iconName = iconName, sortOrder = nextOrder, builtIn = false)
        )
    }

    /** 删自定义分类（内置分类 DAO 层拒绝）。其下账目归入同方向的「其他」。 */
    suspend fun deleteCustomCategory(id: Long) {
        val cat = categoryDao.all().firstOrNull { it.id == id } ?: return
        if (cat.builtIn) return
        val fallback = categoryDao.byName("其他", cat.kind)
        if (fallback != null) {
            txnDao.all().filter { it.categoryId == id }.forEach {
                txnDao.update(it.copy(categoryId = fallback.id))
            }
        }
        categoryDao.deleteCustom(id)
    }

    /** 分类改名（自定义分类才允许；重名拒绝）。 */
    suspend fun renameCategory(id: Long, newName: String): Boolean {
        val trimmed = newName.trim()
        if (trimmed.isEmpty()) return false
        val cat = categoryDao.all().firstOrNull { it.id == id } ?: return false
        if (cat.builtIn) return false
        if (categoryDao.byName(trimmed, cat.kind) != null) return false
        categoryDao.update(cat.copy(name = trimmed))
        return true
    }

    // ---------- 账目 ----------

    fun observeMonthTxns(month: YearMonth): Flow<List<TxnEntity>> {
        val range = Dates.monthRange(month)
        return txnDao.observeRange(range.first, range.last + 1)
    }

    fun observeRecent(limit: Int = 20): Flow<List<TxnEntity>> = txnDao.observeRecent(limit)

    fun observeOverview(month: YearMonth): Flow<MonthOverview> {
        val range = Dates.monthRange(month)
        val start = range.first
        val end = range.last + 1
        return combine(
            txnDao.observeTotal(TxnKind.EXPENSE, start, end),
            txnDao.observeTotal(TxnKind.INCOME, start, end),
        ) { expense, income -> MonthOverview(month, expense, income) }
    }

    fun observeCategoryRanks(month: YearMonth, kind: TxnKind): Flow<List<CategoryRank>> {
        val range = Dates.monthRange(month)
        return combine(
            txnDao.observeCategorySums(kind, range.first, range.last + 1),
            categoryDao.observeAll(),
        ) { sums: List<CategorySum>, categories: List<CategoryEntity> ->
            val byId = categories.associateBy { it.id }
            val total = sums.sumOf { it.totalCents }
            sums.mapNotNull { sum ->
                val cat = byId[sum.categoryId] ?: return@mapNotNull null
                CategoryRank(
                    categoryName = cat.name,
                    iconName = cat.iconName,
                    totalCents = sum.totalCents,
                    count = sum.count,
                    share = if (total <= 0) 0f else sum.totalCents.toFloat() / total,
                )
            }
        }
    }

    /** 按天分组的账目，首页列表用。 */
    fun observeGroupedMonth(month: YearMonth): Flow<List<Pair<LocalDate, List<TxnEntity>>>> =
        observeMonthTxns(month).map { list ->
            list.groupBy { Dates.fromEpochMillis(it.occurredAt) }
                .toSortedMap(compareByDescending { it })
                .toList()
        }

    suspend fun addManual(
        kind: TxnKind,
        amountCents: Long,
        categoryId: Long,
        date: LocalDate,
        note: String,
    ): Long {
        require(amountCents > 0) { "金额必须大于 0" }
        val now = System.currentTimeMillis()
        return txnDao.insert(
            TxnEntity(
                kind = kind,
                amountCents = amountCents,
                categoryId = categoryId,
                occurredAt = Dates.toEpochMillis(date),
                note = note.trim(),
                source = TxnSource.MANUAL,
                createdAt = now,
                fingerprint = null,
            )
        )
    }

    suspend fun updateTxn(txn: TxnEntity) = txnDao.update(txn)

    suspend fun deleteTxn(txn: TxnEntity) = txnDao.delete(txn)

    suspend fun txnById(id: Long): TxnEntity? = txnDao.byId(id)

    suspend fun allTxns(): List<TxnEntity> = txnDao.all()

    // ---------- 导出与备份 ----------

    /** 导出全部账目为 CSV 文本（Excel 可直接打开）。 */
    suspend fun exportCsv(): String =
        com.tiegongji88.data.export.CsvExporter.export(txnDao.all(), categoryDao.all())

    /** 导出完整备份（账目 + 分类 + 预算）。 */
    suspend fun exportBackup(): String {
        val allBudgets = mutableListOf<BudgetEntity>()
        // 预算按月份存，这里把已有的月份都收上来
        val months = txnDao.all().map { Dates.fromEpochMillis(it.occurredAt) }
            .map { YearMonth.from(it) }
            .distinct()
            .plus(Dates.currentMonth())
            .distinct()
        months.forEach { allBudgets.addAll(budgetDao.month(monthKey(it))) }
        return com.tiegongji88.data.export.BackupCodec.encode(
            com.tiegongji88.data.export.BackupCodec.Backup(
                exportedAt = System.currentTimeMillis(),
                txns = txnDao.all(),
                categories = categoryDao.all(),
                budgets = allBudgets.distinctBy { it.monthKey to it.categoryId },
            )
        )
    }

    /**
     * 导入备份。先算合并方案（不写库），返回摘要让用户确认；
     * 真正落库在 applyImport。
     */
    suspend fun planImport(json: String): com.tiegongji88.data.export.BackupMerger.Plan {
        val backup = com.tiegongji88.data.export.BackupCodec.decode(json)
        return com.tiegongji88.data.export.BackupMerger.plan(
            backup = backup,
            existingCategories = categoryDao.all(),
            existingTxns = txnDao.all(),
        )
    }

    /** 落库：先建分类拿到真实 id，再把账目的占位 id 换成真实 id。 */
    suspend fun applyImport(plan: com.tiegongji88.data.export.BackupMerger.Plan): Int {
        // 占位 id 是负数（-1, -2...），按新分类的顺序对应
        val placeholderToReal = mutableMapOf<Long, Long>()
        plan.newCategories.forEachIndexed { index, category ->
            val realId = categoryDao.insert(category)
            placeholderToReal[-(index + 1L)] = realId
        }
        var inserted = 0
        plan.newTxns.forEach { txn ->
            val realCategory = if (txn.categoryId < 0) placeholderToReal[txn.categoryId] else txn.categoryId
            if (realCategory == null) return@forEach
            txnDao.insert(txn.copy(categoryId = realCategory))
            inserted++
        }
        plan.budgets.forEach { budget ->
            val realCategory = budget.categoryId?.let { if (it < 0) placeholderToReal[it] else it }
            if (budget.categoryId != null && realCategory == null) return@forEach
            budgetDao.upsert(budget.copy(categoryId = realCategory))
        }
        return inserted
    }

    // ---------- Excel/CSV 账单导入 ----------

    /**
     * 解析微信/支付宝导出的 xlsx 或本 App 导出的 CSV，算出导入方案（不写库），
     * 返回摘要+预览让用户确认；真正落库在 applyBillImport。
     */
    suspend fun planBillImport(input: java.io.InputStream): com.tiegongji88.data.importer.BillImportMerger.Plan {
        val rows = com.tiegongji88.data.importer.BillTableReader.read(input)
        val parsed = com.tiegongji88.data.importer.BillTableParser.parse(rows)
        return com.tiegongji88.data.importer.BillImportMerger.plan(
            parsed = parsed,
            existingCategories = categoryDao.all(),
            existingTxns = txnDao.all(),
        )
    }

    /** 落库：把确认过的导入方案写进账目表，返回实际新增笔数。 */
    suspend fun applyBillImport(plan: com.tiegongji88.data.importer.BillImportMerger.Plan): Int {
        var inserted = 0
        plan.newTxns.forEach { txn ->
            txnDao.insert(txn)
            inserted++
        }
        return inserted
    }

    // ---------- 草稿 ----------

    fun observeDrafts(): Flow<List<DraftEntity>> = draftDao.observeAll()

    fun observeDraftCount(): Flow<Int> = draftDao.observeCount()

    /**
     * 自动通道调用：指纹在草稿或已入账里出现过就丢弃。
     * 金额没认出来（<=0）也入库标记待填——比静默丢一笔好；确认入账时金额必须 >0。
     * 返回 true 表示确实新建了一条草稿。
     */
    suspend fun offerDraft(draft: DraftEntity): Boolean {
        if (draft.fingerprint.isBlank()) return false
        if (txnDao.fingerprintExists(draft.fingerprint)) return false
        val existing = draftDao.byFingerprint(draft.fingerprint)
        if (existing != null) {
            // 还在待确认：同一页面反复触发不重复弹
            if (existing.status == DraftStatus.PENDING) return false
            // 之前被取消/过期：这次用户又触发了同一页面，重新激活原来的草稿
            draftDao.update(draft.copy(id = existing.id, createdAt = System.currentTimeMillis()))
            return true
        }
        return draftDao.insertIgnore(draft) != -1L
    }

    suspend fun draftById(id: Long): DraftEntity? = draftDao.byId(id)

    suspend fun draftByFingerprint(fingerprint: String): DraftEntity? = draftDao.byFingerprint(fingerprint)

    suspend fun draftCount(): Int = draftDao.count()

    /** 忽略一条草稿：改成 DISMISSED 留档，不再出现在待确认列表。 */
    suspend fun dismissDraft(id: Long) {
        draftDao.dismiss(id)
    }

    /** 只清空未确认草稿（标 DISMISSED），不动正式账目。 */
    suspend fun clearDrafts() {
        draftDao.dismissAllPending()
    }

    /** 悬浮窗 30 秒无操作超时：标 EXPIRED 留档，不写账单。 */
    suspend fun expireDrafts(ids: List<Long>) {
        if (ids.isNotEmpty()) draftDao.expire(ids)
    }

    /** 首页「待确认」里的 PENDING 草稿（悬浮窗权限缺失时靠它兜底）。 */
    suspend fun pendingDrafts(): List<DraftEntity> = draftDao.pendingAll()

    /**
     * 软去重（v0.7.4）：同一笔付款的页面文字稍微变一点（广告/未读条数/时间），指纹就变了，光靠指纹挡不住重复弹窗。
     * 兜底：最近 [since] 之后有没有同金额、同方向的已入账记录或待确认草稿。
     */
    suspend fun hasRecentSameAmount(amountCents: Long, kind: TxnKind, since: Long): Boolean =
        txnDao.existsRecentSameAmount(amountCents, kind, since) ||
            draftDao.existsPendingSameAmount(amountCents, kind, since)

    /**
     * 截图 AI 识别出的账单 → 草稿。返回新建草稿数。
     *
     * 指纹已改为“图片哈希 + 槽位号”：不再把模型自由生成的金额/商户拼进指纹，
     * 否则同一张图两次措辞稍有变化就会绕过去重。
     */
    suspend fun offerParsedDrafts(
        drafts: List<com.tiegongji88.ai.ParsedDraft>,
        imageHash: String,
        rawText: String,
    ): Int {
        val now = System.currentTimeMillis()
        val cats = categoryDao.all()
        var created = 0
        drafts.forEachIndexed { index, parsed ->
            val categoryId = parsed.suggestedCategoryName?.let { name ->
                cats.firstOrNull { it.name == name && it.kind == parsed.kind }?.id
            }
            // 解析出日期用日期的中午（避免时区边界跨天）；没有日期就用当下，草稿卡会标待核对
            val occurredAt = parsed.dateIso?.let { iso ->
                runCatching { Dates.toEpochMillis(LocalDate.parse(iso)) + 12 * 3600_000L }.getOrNull()
            } ?: now
            val fingerprint = Hashing.ocrSlotFingerprint(imageHash, index)
            val ok = offerDraft(
                DraftEntity(
                    kind = parsed.kind,
                    amountCents = parsed.amountCents ?: 0L,
                    suggestedCategoryId = categoryId,
                    merchant = parsed.merchant.trim(),
                    merchantLegal = parsed.merchantLegal.trim(),
                    note = "",
                    source = TxnSource.OCR,
                    payApp = parsed.payAppLabel?.takeIf { it.isNotBlank() } ?: "未知",
                    occurredAt = occurredAt,
                    createdAt = now,
                    fingerprint = fingerprint,
                    rawText = (parsed.sourceLines.joinToString("\n").ifBlank { rawText }).take(1200),
                    needsCloudHelp = parsed.needsReview || parsed.amountCents == null || parsed.suggestedCategoryName == null,
                )
            )
            if (ok) created++
        }
        return created
    }

    /** confirmDraft 的结果：入账 id / 重复跳过 / 金额待填被拒。 */
    sealed interface ConfirmResult {
        data class Confirmed(val txnId: Long) : ConfirmResult
        data object Duplicate : ConfirmResult
        data object NeedAmount : ConfirmResult
    }

    /**
     * 确认草稿 → 落成正式账目，然后删掉草稿。
     * 金额 <=0 拒绝入账（草稿保留，等用户填好金额再确认）。
     */
    suspend fun confirmDraft(
        draftId: Long,
        kind: TxnKind,
        amountCents: Long,
        categoryId: Long,
        date: LocalDate,
        note: String,
        merchant: String,
        merchantLegal: String = "",
    ): ConfirmResult {
        if (amountCents <= 0) return ConfirmResult.NeedAmount
        // 确认入账必须在同一个 Room 事务里：
        // 1) UPDATE draft SET status='CONFIRMED' WHERE id=? AND status='PENDING'
        // 2) 受影响行数 != 1 直接中止，不插账单（连点两下/并发确认只有一次能成功）
        // 3) 插入 txn，draftId 唯一索引兜底
        return db.withTransaction {
            val draft = draftDao.byId(draftId) ?: return@withTransaction ConfirmResult.Duplicate
            if (draft.status != DraftStatus.PENDING) return@withTransaction ConfirmResult.Duplicate
            // 双保险：确认时再查一次指纹，防止两条通道同时抓到同一笔
            if (txnDao.fingerprintExists(draft.fingerprint)) {
                draftDao.dismiss(draftId)
                return@withTransaction ConfirmResult.Duplicate
            }
            if (draftDao.markConfirmed(draftId) != 1) {
                return@withTransaction ConfirmResult.Duplicate
            }
            // 用户没改日期时保留草稿原本的时分秒，改了日期才用新日期的零点。
            val occurredAt = if (Dates.fromEpochMillis(draft.occurredAt) == date) {
                draft.occurredAt
            } else {
                Dates.toEpochMillis(date)
            }
            val id = txnDao.insert(
                TxnEntity(
                    kind = kind,
                    amountCents = amountCents,
                    categoryId = categoryId,
                    occurredAt = occurredAt,
                    note = note.trim(),
                    merchant = merchant.trim(),
                    merchantLegal = merchantLegal.trim(),
                    source = draft.source,
                    createdAt = System.currentTimeMillis(),
                    fingerprint = draft.fingerprint,
                    draftId = draftId,
                )
            )
            ConfirmResult.Confirmed(id)
        }
    }

    /**
     * 无障碍自动记账：把流水线解析出来的草稿落成 PENDING 草稿，返回新建（或重新激活）的草稿。
     *
     * 指纹约定：第一条用流水线指纹本身，后续（最多 10 条）用 sha256("流水线指纹#序号")，
     * 这样同一页面只弹一次，但同页多笔草稿各自有独立 id、互不影响。
     */
    suspend fun offerAutoBookDrafts(
        pipelineFingerprint: String,
        scene: String,
        parseMode: String,
        payApp: String,
        drafts: List<com.tiegongji88.autobook.model.BillDraft>,
        sourceText: String,
    ): List<DraftEntity> {
        if (pipelineFingerprint.isBlank()) return emptyList()
        val now = System.currentTimeMillis()
        val cats = categoryDao.all()
        val saved = mutableListOf<DraftEntity>()
        drafts.take(10).forEachIndexed { index, d ->
            if (d.amountCents <= 0) return@forEachIndexed
            val fp = if (index == 0) pipelineFingerprint else Hashing.sha256("$pipelineFingerprint#$index")
            val categoryId = d.categoryName?.let { name ->
                cats.firstOrNull { it.name == name && it.kind == d.kind }?.id
            } ?: cats.firstOrNull { it.name == "其他" && it.kind == d.kind }?.id
            val entity = DraftEntity(
                kind = d.kind,
                amountCents = d.amountCents,
                suggestedCategoryId = categoryId,
                merchant = d.merchant.trim().take(60),
                note = d.note.trim().take(60),
                source = TxnSource.ACCESSIBILITY,
                payApp = payApp,
                occurredAt = d.occurredAt.takeIf { it > 0 } ?: now,
                createdAt = now,
                fingerprint = fp,
                rawText = d.sourceText.ifBlank { sourceText }.take(1200),
                needsCloudHelp = false,
                merchantLegal = "",
                scene = scene,
                parseMode = parseMode,
                accountHint = d.accountHint.trim().take(40),
                confidence = d.confidence.coerceIn(0.0, 1.0),
                status = DraftStatus.PENDING,
            )
            offerAutoBookDraft(entity)?.let { saved += it }
        }
        return saved
    }

    /**
     * 单条自动记账草稿落库。返回 null 表示不该再弹（已在待确认或已入账）；
     * 之前被取消/过期的同指纹草稿会被重新激活（返回带原 id 的草稿）。
     */
    suspend fun offerAutoBookDraft(draft: DraftEntity): DraftEntity? {
        if (draft.fingerprint.isBlank()) return null
        if (txnDao.fingerprintExists(draft.fingerprint)) return null
        val existing = draftDao.byFingerprint(draft.fingerprint)
        if (existing != null) {
            if (existing.status == DraftStatus.PENDING) return null
            val revived = draft.copy(id = existing.id)
            draftDao.update(revived)
            return revived
        }
        val id = draftDao.insertIgnore(draft)
        return if (id == -1L) null else draft.copy(id = id)
    }

    // ---------- 预算警告（入账后调用） ----------

    /** 一条该发的预算警告（80% 或 100%），发完通知后调 markBudgetWarned 防重复。 */
    data class BudgetWarning(
        val budgetId: Long,
        val categoryName: String?,
        val limitCents: Long,
        val spentCents: Long,
        /** true=已达/超 100%，false=达 80%。 */
        val reached100: Boolean,
        val newWarned80: Boolean,
        val newWarned100: Boolean,
    )

    /**
     * 入账后检查某月预算进度，返回需要发通知的警告（每档只发一次）。
     * 纯查询+计算，不写库；调用方发完通知再 markBudgetWarned。
     */
    suspend fun budgetWarningsDue(month: YearMonth): List<BudgetWarning> {
        val budgets = budgetDao.month(monthKey(month))
        if (budgets.isEmpty()) return emptyList()
        val range = Dates.monthRange(month)
        val monthExpense = txnDao.total(TxnKind.EXPENSE, range.first, range.last + 1)
        val names = categoryDao.all().associate { it.id to it.name }
        val out = mutableListOf<BudgetWarning>()
        for (b in budgets) {
            if (b.limitCents <= 0) continue
            val spent = if (b.categoryId == null) monthExpense
            else txnDao.categoryTotal(TxnKind.EXPENSE, b.categoryId, range.first, range.last + 1)
            val pct = spent.toDouble() / b.limitCents
            val hit100 = pct >= 1.0 && !b.warned100
            val hit80 = pct >= 0.8 && !b.warned80
            if (!hit100 && !hit80) continue
            out.add(
                BudgetWarning(
                    budgetId = b.id,
                    categoryName = b.categoryId?.let { names[it] },
                    limitCents = b.limitCents,
                    spentCents = spent,
                    reached100 = pct >= 1.0,
                    newWarned80 = b.warned80 || pct >= 0.8,
                    newWarned100 = b.warned100 || pct >= 1.0,
                )
            )
        }
        return out
    }

    // ---------- 预算 ----------

    fun observeBudgets(month: YearMonth): Flow<List<BudgetEntity>> =
        budgetDao.observeMonth(monthKey(month))

    suspend fun setBudget(month: YearMonth, categoryId: Long?, limitCents: Long) {
        val key = monthKey(month)
        val existing = budgetDao.month(key).firstOrNull { it.categoryId == categoryId }
        if (limitCents <= 0) {
            existing?.let { budgetDao.deleteById(it.id) }
            return
        }
        budgetDao.upsert(
            BudgetEntity(
                id = existing?.id ?: 0,
                monthKey = key,
                categoryId = categoryId,
                limitCents = limitCents,
                // 改了额度就重新给提醒机会
                warned80 = false,
                warned100 = false,
            )
        )
    }

    /** 预算进度：总预算 + 各分类预算，一次算好给界面。 */
    fun observeBudgetProgress(month: YearMonth): Flow<List<BudgetProgress>> {
        val range = Dates.monthRange(month)
        val start = range.first
        val end = range.last + 1
        return combine(
            budgetDao.observeMonth(monthKey(month)),
            categoryDao.observeAll(),
            txnDao.observeTotal(TxnKind.EXPENSE, start, end),
            txnDao.observeCategorySums(TxnKind.EXPENSE, start, end),
        ) { budgets, categories, monthExpense, sums ->
            val nameById = categories.associate { it.id to it.name }
            val spentByCategory = sums.associate { it.categoryId to it.totalCents }
            budgets
                .sortedWith(compareBy({ it.categoryId != null }, { it.categoryId ?: 0 }))
                .map { b ->
                    val spent = if (b.categoryId == null) monthExpense
                    else spentByCategory[b.categoryId] ?: 0L
                    BudgetProgress(
                        budget = b,
                        categoryName = b.categoryId?.let { nameById[it] },
                        spentCents = spent,
                    )
                }
        }
    }

    suspend fun monthExpense(month: YearMonth): Long {
        val range = Dates.monthRange(month)
        return txnDao.total(TxnKind.EXPENSE, range.first, range.last + 1)
    }

    suspend fun categoryExpense(month: YearMonth, categoryId: Long): Long {
        val range = Dates.monthRange(month)
        return txnDao.categoryTotal(TxnKind.EXPENSE, categoryId, range.first, range.last + 1)
    }

    suspend fun budgets(month: YearMonth): List<BudgetEntity> = budgetDao.month(monthKey(month))

    suspend fun markBudgetWarned(id: Long, warned80: Boolean, warned100: Boolean) =
        budgetDao.updateWarnings(id, warned80, warned100)

    companion object {
        fun monthKey(month: YearMonth): String =
            "${month.year}-${month.monthValue.toString().padStart(2, '0')}"
    }
}