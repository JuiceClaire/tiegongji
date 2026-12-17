package com.tiegongji88.data

import com.tiegongji88.core.Dates
import com.tiegongji88.data.db.AppDatabase
import com.tiegongji88.data.db.BudgetEntity
import com.tiegongji88.data.db.CategoryEntity
import com.tiegongji88.data.db.CategorySum
import com.tiegongji88.data.db.DraftEntity
import com.tiegongji88.data.db.TxnEntity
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
        if (draftDao.fingerprintExists(draft.fingerprint)) return false
        if (txnDao.fingerprintExists(draft.fingerprint)) return false
        return draftDao.insertIgnore(draft) != -1L
    }

    suspend fun draftById(id: Long): DraftEntity? = draftDao.byId(id)

    suspend fun draftByFingerprint(fingerprint: String): DraftEntity? = draftDao.byFingerprint(fingerprint)

    suspend fun draftCount(): Int = draftDao.count()

    suspend fun dismissDraft(id: Long) = draftDao.deleteById(id)

    /** 截图识别出的账单 → 草稿。返回 true 表示新建了草稿。 */
    suspend fun offerScreenshotDraft(parsed: com.tiegongji88.auto.ScreenshotParser.Result): Boolean {
        val now = System.currentTimeMillis()
        val categoryId = parsed.suggestedCategoryName?.let { name ->
            categoryDao.all().firstOrNull { it.name == name && it.kind == parsed.kind }?.id
        }
        val fingerprint = com.tiegongji88.auto.BillParser.fingerprint(
            payApp = parsed.payApp,
            kind = parsed.kind,
            amountCents = parsed.amountCents,
            merchant = parsed.merchant,
            timestampMillis = now,
        )
        return offerDraft(
            DraftEntity(
                kind = parsed.kind,
                amountCents = parsed.amountCents ?: 0L,
                suggestedCategoryId = categoryId,
                merchant = parsed.merchant,
                note = "",
                source = TxnSource.OCR,
                payApp = parsed.payApp.label,
                occurredAt = now,
                createdAt = now,
                fingerprint = fingerprint,
                rawText = "",
                needsCloudHelp = !parsed.confident,
            )
        )
    }

    /**
     * 新截图管线（PP-OCRv4 + 拾账后处理 + 卡片流解析）的多单草稿入库。
     * 指纹 = SHA-256(图片内容哈希|方向|金额|商户|日期)，同一张图重复导入天然去重；
     * 不同截图里的同一笔靠 confirmDraft 的指纹双保险 + 用户核对。
     * [imageHash] 为图片字节 SHA-256（调用方算好传入）。返回新建草稿数。
     */
    suspend fun offerParsedDrafts(
        drafts: List<com.tiegongji88.auto.parse.ParsedDraft>,
        imageHash: String,
        payAppLabel: String,
        rawText: String,
    ): Int {
        val now = System.currentTimeMillis()
        val cats = categoryDao.all()
        var created = 0
        drafts.forEachIndexed { index, parsed ->
            val categoryId = parsed.suggestedCategoryName?.let { name ->
                cats.firstOrNull { it.name == name && it.kind == parsed.kind }?.id
            }
            // 解析出日期用日期的中午（避免时区边界跨天）；没有就用当下
            val occurredAt = parsed.dateIso?.let { iso ->
                runCatching { Dates.toEpochMillis(LocalDate.parse(iso)) + 12 * 3600_000L }.getOrNull()
            } ?: now
            val fingerprint = com.tiegongji88.auto.BillParser.contentFingerprint(
                source = "ocr:$imageHash#$index",
                kind = parsed.kind,
                amountCents = parsed.amountCents,
                merchant = parsed.merchant,
                dateIso = parsed.dateIso ?: "",
            )
            val ok = offerDraft(
                DraftEntity(
                    kind = parsed.kind,
                    amountCents = parsed.amountCents ?: 0L,
                    suggestedCategoryId = categoryId,
                    merchant = parsed.merchant,
                    note = "",
                    source = TxnSource.OCR,
                    payApp = payAppLabel,
                    occurredAt = occurredAt,
                    createdAt = now,
                    fingerprint = fingerprint,
                    rawText = (parsed.sourceLines.joinToString("\n").ifBlank { rawText }).take(800),
                    needsCloudHelp = parsed.needsReview || parsed.amountCents == null,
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
    ): ConfirmResult {
        if (amountCents <= 0) return ConfirmResult.NeedAmount
        val draft = draftDao.byId(draftId) ?: return ConfirmResult.Duplicate
        // 双保险：确认时再查一次指纹，防止两条通道同时抓到同一笔
        if (txnDao.fingerprintExists(draft.fingerprint)) {
            draftDao.deleteById(draftId)
            return ConfirmResult.Duplicate
        }
        val id = txnDao.insert(
            TxnEntity(
                kind = kind,
                amountCents = amountCents,
                categoryId = categoryId,
                occurredAt = Dates.toEpochMillis(date),
                note = note.trim(),
                merchant = draft.merchant,
                source = draft.source,
                createdAt = System.currentTimeMillis(),
                fingerprint = draft.fingerprint,
            )
        )
        draftDao.deleteById(draftId)
        return ConfirmResult.Confirmed(id)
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