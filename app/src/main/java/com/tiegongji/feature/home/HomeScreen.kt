package com.tiegongji.feature.home

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tiegongji.AppContainer
import com.tiegongji.core.money.Money
import com.tiegongji.core.time.Time
import com.tiegongji.data.repo.MonthSummary
import com.tiegongji.domain.model.Category
import com.tiegongji.domain.model.Direction
import com.tiegongji.domain.model.Txn
import com.tiegongji.ui.components.AmountText
import com.tiegongji.ui.components.CategoryPickerDialog
import com.tiegongji.ui.components.EmptyHint
import com.tiegongji.ui.theme.IncomeGreen
import kotlinx.coroutines.launch
import java.time.YearMonth

@Composable
fun HomeScreen(
    container: AppContainer,
    refresh: Int,
    snackbar: SnackbarHostState,
    onAdd: () -> Unit,
    onChanged: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val clock = container.clock
    val zone = clock.zone()

    var month by remember { mutableStateOf(Time.currentMonth(clock)) }
    var txns by remember { mutableStateOf<List<Txn>>(emptyList()) }
    var summary by remember { mutableStateOf(MonthSummary(0, 0)) }
    var categories by remember { mutableStateOf<List<Category>>(emptyList()) }
    var detail by remember { mutableStateOf<Txn?>(null) }

    LaunchedEffect(month, refresh) {
        txns = container.txns.monthTxns(month)
        summary = container.txns.monthSummary(month)
        categories = container.categories.all()
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            MonthBar(
                month = month,
                onPrev = { month = month.minusMonths(1) },
                onNext = { month = month.plusMonths(1) },
            )
            SummaryCard(summary)
            Spacer(modifier = Modifier.height(4.dp))

            if (txns.isEmpty()) {
                EmptyHint("这个月还没有账\n点右下角记一笔")
            } else {
                LazyColumn(modifier = Modifier.weight(1f)) {
                    val groups = txns.groupBy { Time.formatDate(it.occurredAt, zone) }
                    groups.forEach { (date, list) ->
                        item(key = "header-$date") {
                            DayHeader(
                                millis = list.first().occurredAt,
                                netCents = list.sumOf { it.amountCents },
                            )
                        }
                        items(list, key = { it.id }) { txn ->
                            TxnRow(txn = txn, onClick = { detail = txn })
                        }
                    }
                }
            }
        }

        FloatingActionButton(
            onClick = onAdd,
            modifier = Modifier.align(Alignment.BottomEnd).padding(20.dp),
        ) {
            Text(text = "＋", fontSize = 26.sp)
        }
    }

    detail?.let { txn ->
        TxnDetailDialog(
            txn = txn,
            categories = categories.filter {
                it.kind == txn.direction && !it.archived
            },
            onDismiss = { detail = null },
            onCategory = { category ->
                scope.launch {
                    container.txns.updateCategory(txn.id, category)
                    detail = null
                    onChanged()
                    snackbar.showSnackbar("已改为「$category」，下次同商户自动识别")
                }
            },
            onDelete = {
                scope.launch {
                    container.txns.deleteTxn(txn.id)
                    detail = null
                    onChanged()
                    snackbar.showSnackbar("已删除")
                }
            },
        )
    }
}

@Composable
private fun MonthBar(month: YearMonth, onPrev: () -> Unit, onNext: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TextButton(onClick = onPrev) { Text("‹", fontSize = 20.sp) }
        Text(
            text = Time.formatMonth(month),
            modifier = Modifier.weight(1f),
            textAlign = TextAlign.Center,
            fontSize = 16.sp,
            fontWeight = FontWeight.SemiBold,
        )
        TextButton(onClick = onNext) { Text("›", fontSize = 20.sp) }
    }
}

@Composable
private fun SummaryCard(summary: MonthSummary) {
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        shape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 14.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            SummaryColumn("支出", Money.format(kotlin.math.abs(summary.expense)), MaterialTheme.colorScheme.primary)
            SummaryColumn(
                "收入",
                Money.format(summary.income),
                if (summary.income > 0) IncomeGreen else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            SummaryColumn(
                "结余",
                Money.format(summary.balance),
                MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

@Composable
private fun SummaryColumn(label: String, value: String, color: androidx.compose.ui.graphics.Color) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(text = label, fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
        Spacer(modifier = Modifier.height(4.dp))
        Text(text = value, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = color)
    }
}

@Composable
private fun DayHeader(millis: Long, netCents: Long) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = Time.formatDayLabel(millis, java.time.ZoneId.systemDefault()),
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.outline,
        )
        Spacer(modifier = Modifier.weight(1f))
        Text(
            text = if (netCents >= 0) "+${Money.format(netCents)}" else Money.format(netCents),
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.outline,
        )
    }
}

@Composable
private fun TxnRow(txn: Txn, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = txn.merchant ?: txn.note ?: txn.category ?: txn.scene.cn,
                fontSize = 15.sp,
            )
            Spacer(modifier = Modifier.height(2.dp))
            val subtitle = buildString {
                append(txn.category ?: "未分类")
                txn.account?.let { append(" · ").append(it) }
                append(" · ").append(Time.formatTime(txn.occurredAt, java.time.ZoneId.systemDefault()))
            }
            Text(text = subtitle, fontSize = 11.sp, color = MaterialTheme.colorScheme.outline)
        }
        Spacer(modifier = Modifier.width(12.dp))
        val abs = Money.format(kotlin.math.abs(txn.amountCents))
        val color = if (txn.direction == Direction.INCOME) IncomeGreen else MaterialTheme.colorScheme.onSurface
        AmountText(
            text = if (txn.direction == Direction.INCOME) "+$abs" else "-$abs",
            color = color,
            fontSize = 16,
        )
    }
}

@Composable
private fun TxnDetailDialog(
    txn: Txn,
    categories: List<Category>,
    onDismiss: () -> Unit,
    onCategory: (String) -> Unit,
    onDelete: () -> Unit,
) {
    var showCategoryPicker by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(txn.merchant ?: "账单详情") },
        text = {
            Column {
                Text(
                    text = (if (txn.direction == Direction.INCOME) "+" else "-") +
                        Money.format(kotlin.math.abs(txn.amountCents)),
                    fontSize = 24.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (txn.direction == Direction.INCOME) IncomeGreen else MaterialTheme.colorScheme.primary,
                )
                Spacer(modifier = Modifier.height(8.dp))
                DetailLine("时间", Time.formatDateTime(txn.occurredAt, java.time.ZoneId.systemDefault()))
                DetailLine("分类", txn.category ?: "未分类")
                DetailLine("账户", txn.account ?: "—")
                DetailLine("来源", txn.source.cn + " / " + txn.scene.cn)
                if (txn.note != null) DetailLine("备注", txn.note)
            }
        },
        confirmButton = {
            TextButton(onClick = { showCategoryPicker = true }) { Text("改分类") }
        },
        dismissButton = {
            Row {
                TextButton(onClick = onDelete) {
                    Text("删除", color = MaterialTheme.colorScheme.error)
                }
                TextButton(onClick = onDismiss) { Text("关闭") }
            }
        },
    )

    if (showCategoryPicker) {
        CategoryPickerDialog(
            categories = categories,
            selected = txn.category,
            onSelect = onCategory,
            onDismiss = { showCategoryPicker = false },
        )
    }
}

@Composable
private fun DetailLine(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Text(text = label, fontSize = 13.sp, color = MaterialTheme.colorScheme.outline)
        Spacer(modifier = Modifier.width(12.dp))
        Text(text = value, fontSize = 13.sp)
    }
}
