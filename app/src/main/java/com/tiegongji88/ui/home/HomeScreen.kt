package com.tiegongji88.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tiegongji88.core.Dates
import com.tiegongji88.core.Money
import com.tiegongji88.data.BudgetProgress
import com.tiegongji88.data.MonthOverview
import com.tiegongji88.data.db.CategoryEntity
import com.tiegongji88.data.db.DraftEntity
import com.tiegongji88.data.db.TxnEntity
import com.tiegongji88.data.model.TxnKind
import com.tiegongji88.ui.components.categoryIcon
import com.tiegongji88.ui.theme.ExpenseRed
import com.tiegongji88.ui.theme.IncomeGreen
import com.tiegongji88.ui.theme.RoosterGold
import java.time.LocalDate
import java.time.YearMonth

@Composable
fun HomeScreen(
    month: YearMonth,
    overview: MonthOverview,
    grouped: List<Pair<LocalDate, List<TxnEntity>>>,
    categories: List<CategoryEntity>,
    drafts: List<DraftEntity>,
    budgets: List<BudgetProgress>,
    roosterLine: String,
    onPrevMonth: () -> Unit,
    onNextMonth: () -> Unit,
    onOpenDrafts: () -> Unit,
    onEditTxn: (TxnEntity) -> Unit,
    onDeleteTxn: (TxnEntity) -> Unit,
) {
    val categoryById = categories.associateBy { it.id }
    // 长按删除：先弹确认，防误触
    var pendingDelete by remember { mutableStateOf<TxnEntity?>(null) }
    if (pendingDelete != null) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("删除这笔？") },
            text = {
                val t = pendingDelete!!
                Text(
                    "${categoryById[t.categoryId]?.name ?: "未分类"} " +
                        (if (t.kind == TxnKind.EXPENSE) "-" else "+") + Money.formatCents(t.amountCents) +
                        "（${Dates.formatDay(Dates.fromEpochMillis(t.occurredAt))}）。删了就没了。",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    pendingDelete?.let(onDeleteTxn)
                    pendingDelete = null
                }) { Text("删除", color = ExpenseRed) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) { Text("取消") }
            },
        )
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            MonthSwitcher(month, onPrevMonth, onNextMonth)
        }
        item {
            OverviewCard(overview, roosterLine)
        }
        if (drafts.isNotEmpty()) {
            item {
                DraftBanner(drafts.size, onOpenDrafts)
            }
        }
        if (budgets.isNotEmpty()) {
            item {
                BudgetStrip(budgets)
            }
        }
        if (grouped.isEmpty()) {
            item { EmptyHint() }
        }
        grouped.forEach { (date, txns) ->
            item(key = "header-$date") {
                DayHeader(date, txns)
            }
            items(txns, key = { it.id }) { txn ->
                TxnRow(
                    txn = txn,
                    category = categoryById[txn.categoryId],
                    onClick = { onEditTxn(txn) },
                    onLongClick = { pendingDelete = txn },
                )
            }
        }
        item { Spacer(Modifier.height(72.dp)) }
    }
}

@Composable
private fun MonthSwitcher(month: YearMonth, onPrev: () -> Unit, onNext: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        IconButton(onClick = onPrev) {
            Icon(Icons.Filled.ChevronLeft, contentDescription = "上个月")
        }
        Text(
            text = Dates.formatMonth(month),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 12.dp),
        )
        IconButton(onClick = onNext) {
            Icon(Icons.Filled.ChevronRight, contentDescription = "下个月")
        }
    }
}

@Composable
private fun OverviewCard(overview: MonthOverview, roosterLine: String) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primary),
        shape = RoundedCornerShape(20.dp),
    ) {
        Column(Modifier.padding(20.dp)) {
            Text(
                "本月支出",
                color = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.75f),
                fontSize = 13.sp,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                Money.display(overview.expenseCents),
                color = RoosterGold,
                fontSize = 34.sp,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth()) {
                Column(Modifier.weight(1f)) {
                    Text("收入", color = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.7f), fontSize = 12.sp)
                    Text(
                        Money.display(overview.incomeCents),
                        color = MaterialTheme.colorScheme.onPrimary,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
                Column(Modifier.weight(1f)) {
                    Text("结余", color = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.7f), fontSize = 12.sp)
                    Text(
                        Money.display(overview.balanceCents),
                        color = MaterialTheme.colorScheme.onPrimary,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
            Spacer(Modifier.height(14.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(22.dp)
                        .clip(CircleShape)
                        .background(RoosterGold),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("🐓", fontSize = 12.sp)
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    roosterLine,
                    color = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.9f),
                    fontSize = 13.sp,
                )
            }
        }
    }
}

@Composable
private fun DraftBanner(count: Int, onClick: () -> Unit) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
        shape = RoundedCornerShape(16.dp),
    ) {
        Row(
            Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                Icons.Filled.NotificationsActive,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    "$count 笔待确认",
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
                Text(
                    "自动抓到的账单，点一下核对入账",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f),
                )
            }
            TextButton(onClick = onClick) { Text("去确认") }
        }
    }
}

@Composable
private fun BudgetStrip(budgets: List<BudgetProgress>) {
    Card(shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            budgets.take(3).forEach { p ->
                Column {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(
                            p.categoryName ?: "本月总预算",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                        )
                        Text(
                            "${Money.display(p.spentCents)} / ${Money.display(p.budget.limitCents)}",
                            fontSize = 12.sp,
                            color = if (p.overBudget) ExpenseRed else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                    ) {
                        Box(
                            Modifier
                                .fillMaxWidth(p.ratio)
                                .height(6.dp)
                                .clip(RoundedCornerShape(3.dp))
                                .background(if (p.overBudget) ExpenseRed else RoosterGold)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DayHeader(date: LocalDate, txns: List<TxnEntity>) {
    val expense = txns.filter { it.kind == TxnKind.EXPENSE }.sumOf { it.amountCents }
    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = 8.dp, bottom = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            Dates.formatDay(date),
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            "支出 ${Money.display(expense)}",
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun TxnRow(
    txn: TxnEntity,
    category: CategoryEntity?,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Row(
            Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    categoryIcon(category?.iconName ?: "label"),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    category?.name ?: "未分类",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                )
                val sub = listOf(txn.merchant, txn.note).filter { it.isNotBlank() }.joinToString(" · ")
                if (sub.isNotBlank()) {
                    Text(sub, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                }
            }
            Text(
                text = (if (txn.kind == TxnKind.EXPENSE) "-" else "+") + Money.formatCents(txn.amountCents),
                color = if (txn.kind == TxnKind.EXPENSE) ExpenseRed else IncomeGreen,
                fontWeight = FontWeight.SemiBold,
                fontSize = 16.sp,
            )
        }
    }
}

@Composable
private fun EmptyHint() {
    Card(shape = RoundedCornerShape(16.dp)) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("🐓", fontSize = 32.sp)
            Spacer(Modifier.height(8.dp))
            Text("这个月还没记账", fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(4.dp))
            Text(
                "点下面的「记一笔」开始，或在设置里打开自动记账",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}