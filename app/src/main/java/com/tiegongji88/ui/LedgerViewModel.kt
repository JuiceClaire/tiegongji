package com.tiegongji88.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.tiegongji88.core.Dates
import com.tiegongji88.data.BudgetProgress
import com.tiegongji88.data.CategoryRank
import com.tiegongji88.data.LedgerRepository
import com.tiegongji88.data.MonthOverview
import com.tiegongji88.data.db.CategoryEntity
import com.tiegongji88.data.db.DraftEntity
import com.tiegongji88.data.db.TxnEntity
import com.tiegongji88.data.model.TxnKind
import com.tiegongji88.auto.BudgetNotifier
import java.time.LocalDate
import java.time.YearMonth
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * 一个 ViewModel 管全 App：个人自用、数据量小，没必要每个页面一个。
 * 月份可切换，切月时下面的 Flow 自动跟着换（flatMapLatest）。
 * appContext 用于发预算警告通知（applicationContext，不持有 Activity）。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class LedgerViewModel(
    private val repo: LedgerRepository,
    private val appContext: android.content.Context? = null,
) : ViewModel() {

    private val _month = MutableStateFlow(Dates.currentMonth())
    val month: StateFlow<YearMonth> = _month.asStateFlow()

    val overview: StateFlow<MonthOverview> = _month
        .flatMapLatest { repo.observeOverview(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), MonthOverview(_month.value, 0, 0))

    val groupedTxns: StateFlow<List<Pair<LocalDate, List<TxnEntity>>>> = _month
        .flatMapLatest { repo.observeGroupedMonth(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val categories: StateFlow<List<CategoryEntity>> = repo.observeCategories()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val drafts: StateFlow<List<DraftEntity>> = repo.observeDrafts()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val budgetProgress: StateFlow<List<BudgetProgress>> = _month
        .flatMapLatest { repo.observeBudgetProgress(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _rankKind = MutableStateFlow(TxnKind.EXPENSE)
    val rankKind: StateFlow<TxnKind> = _rankKind.asStateFlow()

    val ranks: StateFlow<List<CategoryRank>> = _month
        .flatMapLatest { m -> _rankKind.flatMapLatest { k -> repo.observeCategoryRanks(m, k) } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _toast = MutableStateFlow<String?>(null)
    val toast: StateFlow<String?> = _toast.asStateFlow()

    fun setMonth(month: YearMonth) { _month.value = month }
    fun previousMonth() { _month.value = _month.value.minusMonths(1) }
    fun nextMonth() { _month.value = _month.value.plusMonths(1) }
    fun backToCurrentMonth() { _month.value = Dates.currentMonth() }
    fun setRankKind(kind: TxnKind) { _rankKind.value = kind }

    fun consumeToast() { _toast.value = null }
    private fun say(message: String) { _toast.value = message }

    /** 给界面用的提示入口（导出/导入结果之类）。 */
    fun notify(message: String) = say(message)

    fun addManual(kind: TxnKind, amountCents: Long, categoryId: Long, date: LocalDate, note: String) {
        viewModelScope.launch {
            runCatching { repo.addManual(kind, amountCents, categoryId, date, note) }
                .onSuccess {
                    say("记好了，${if (kind == TxnKind.EXPENSE) "支出" else "收入"}已入账")
                    checkBudgetWarnings(YearMonth.from(date))
                }
                .onFailure { say("没记上：${it.message ?: "金额或分类有问题"}") }
        }
    }

    fun updateTxn(txn: TxnEntity) {
        viewModelScope.launch {
            runCatching { repo.updateTxn(txn) }
                .onSuccess { say("改好了") }
                .onFailure { say("没改上：${it.message ?: "金额或分类有问题"}") }
        }
    }

    fun deleteTxn(txn: TxnEntity) {
        viewModelScope.launch {
            repo.deleteTxn(txn)
            say("已删除这笔")
        }
    }

    fun confirmDraft(
        draft: DraftEntity,
        categoryId: Long,
        kind: TxnKind,
        amountCents: Long,
        note: String,
        merchant: String,
        merchantLegal: String,
    ) {
        viewModelScope.launch {
            val date = Dates.fromEpochMillis(draft.occurredAt)
            when (
                val result = repo.confirmDraft(
                    draftId = draft.id,
                    kind = kind,
                    amountCents = amountCents,
                    categoryId = categoryId,
                    date = date,
                    note = note,
                    merchant = merchant,
                    merchantLegal = merchantLegal,
                )
            ) {
                is LedgerRepository.ConfirmResult.Confirmed -> {
                    say("已入账")
                    checkBudgetWarnings(YearMonth.from(date))
                }
                LedgerRepository.ConfirmResult.NeedAmount ->
                    say("金额还没填，填好大于 0 的金额再确认")
                LedgerRepository.ConfirmResult.Duplicate ->
                    say("这笔已经记过了，跳过")
            }
        }
    }

    /** 入账后检查当月预算：≥80% / ≥100% 各发一次通知，markBudgetWarned 防重复。 */
    private suspend fun checkBudgetWarnings(month: YearMonth) {
        val ctx = appContext ?: return
        // 只查支出方向的月份；收入入账不会推高预算进度，但查一遍也无害（无警告即返回）
        val due = runCatching { repo.budgetWarningsDue(month) }.getOrNull() ?: return
        due.forEach { warning ->
            com.tiegongji88.auto.BudgetNotifier.notifyBudgetWarning(ctx, warning)
            repo.markBudgetWarned(warning.budgetId, warning.newWarned80, warning.newWarned100)
        }
    }

    fun dismissDraft(id: Long) {
        viewModelScope.launch {
            repo.dismissDraft(id)
            say("已忽略")
        }
    }

    fun clearDrafts() {
        viewModelScope.launch {
            repo.clearDrafts()
            say("待确认已清空")
        }
    }

    fun setBudget(categoryId: Long?, limitCents: Long) {
        viewModelScope.launch {
            repo.setBudget(_month.value, categoryId, limitCents)
            say(if (limitCents > 0) "预算已设置" else "预算已取消")
        }
    }

    fun addCategory(name: String, kind: TxnKind) {
        viewModelScope.launch {
            repo.addCategory(name, kind)
            say("分类已添加")
        }
    }

    fun deleteCustomCategory(id: Long) {
        viewModelScope.launch {
            repo.deleteCustomCategory(id)
            say("分类已删除，其下账目归入「其他」")
        }
    }

    fun renameCategory(id: Long, newName: String) {
        viewModelScope.launch {
            val ok = repo.renameCategory(id, newName)
            say(if (ok) "分类已改名" else "改名没成功：名字为空、重名或内置分类")
        }
    }

    /** 公鸡嘴里的话：花钱多了就念叨一句，省了就夸一句。 */
    fun roosterLine(overview: MonthOverview, budgets: List<BudgetProgress>): String {
        val total = budgets.firstOrNull { it.budget.categoryId == null }
        if (total != null && total.overBudget) return "这个月超支了，钱包在哭。"
        if (total != null && total.ratio >= 0.8f) return "快见底了，悠着点花。"
        if (overview.expenseCents == 0L) return "本月还没开张，一毛不拔，好样的。"
        if (overview.balanceCents > 0) return "还有结余，继续保持。"
        return "记清楚每一笔，钱才知道去哪了。"
    }

    class Factory(
        private val repo: LedgerRepository,
        private val appContext: android.content.Context? = null,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T = LedgerViewModel(repo, appContext) as T
    }
}