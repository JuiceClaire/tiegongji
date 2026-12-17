package com.tiegongji88.ui.budget

import androidx.compose.foundation.background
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tiegongji88.core.Dates
import com.tiegongji88.core.Money
import com.tiegongji88.data.BudgetProgress
import com.tiegongji88.data.db.CategoryEntity
import com.tiegongji88.data.model.TxnKind
import com.tiegongji88.ui.theme.ExpenseRed
import com.tiegongji88.ui.theme.RoosterGold
import java.time.YearMonth

@Composable
fun BudgetScreen(
    month: YearMonth,
    progress: List<BudgetProgress>,
    categories: List<CategoryEntity>,
    onSetBudget: (Long?, Long) -> Unit,
) {
    var editing by remember { mutableStateOf<BudgetTarget?>(null) }
    val expenseCategories = categories.filter { it.kind == TxnKind.EXPENSE }
    val totalBudget = progress.firstOrNull { it.budget.categoryId == null }
    val categoryBudgets = progress.filter { it.budget.categoryId != null }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text(
            "${Dates.formatMonth(month)} 预算",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )

        Text("本月总预算", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (totalBudget == null) {
            Card(shape = RoundedCornerShape(16.dp)) {
                Column(Modifier.padding(18.dp)) {
                    Text("还没设总预算", fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "设一个数，花到 80% 和超支时提醒你",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(12.dp))
                    Button(onClick = { editing = BudgetTarget(null, "本月总预算", 0) }) { Text("设总预算") }
                }
            }
        } else {
            BudgetCard(totalBudget) {
                editing = BudgetTarget(null, "本月总预算", totalBudget.budget.limitCents)
            }
        }

        Text("分类预算（可选）", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        categoryBudgets.forEach { p ->
            BudgetCard(p) {
                editing = BudgetTarget(p.budget.categoryId, p.categoryName ?: "分类", p.budget.limitCents)
            }
        }

        OutlinedButton(
            onClick = { editing = BudgetTarget(null, "", 0, pickCategory = true) },
            modifier = Modifier.fillMaxWidth(),
        ) { Text("加一个分类预算") }

        Spacer(Modifier.height(72.dp))
    }

    editing?.let { target ->
        if (target.pickCategory) {
            CategoryPickerDialog(
                categories = expenseCategories,
                existingIds = categoryBudgets.mapNotNull { it.budget.categoryId }.toSet(),
                onDismiss = { editing = null },
                onPick = { cat -> editing = BudgetTarget(cat.id, cat.name, 0) },
            )
        } else {
            BudgetEditDialog(
                target = target,
                onDismiss = { editing = null },
                onSave = { cents ->
                    onSetBudget(target.categoryId, cents)
                    editing = null
                },
            )
        }
    }
}

private data class BudgetTarget(
    val categoryId: Long?,
    val label: String,
    val currentCents: Long,
    val pickCategory: Boolean = false,
)

@Composable
private fun BudgetCard(p: BudgetProgress, onEdit: () -> Unit) {
    Card(shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(16.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(p.categoryName ?: "本月总预算", fontWeight = FontWeight.SemiBold)
                TextButton(onClick = onEdit) { Text("改") }
            }
            Text(
                "${Money.display(p.spentCents)} / ${Money.display(p.budget.limitCents)}",
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                color = if (p.overBudget) ExpenseRed else MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.height(8.dp))
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
            ) {
                Box(
                    Modifier
                        .fillMaxWidth(p.ratio)
                        .height(8.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(if (p.overBudget) ExpenseRed else RoosterGold)
                )
            }
            Spacer(Modifier.height(8.dp))
            Text(
                when {
                    p.overBudget -> "超支 ${Money.display(-p.remainingCents)}"
                    p.ratio >= 0.8f -> "快用完了，剩 ${Money.display(p.remainingCents)}"
                    else -> "还剩 ${Money.display(p.remainingCents)}"
                },
                fontSize = 12.sp,
                color = if (p.overBudget) ExpenseRed else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun BudgetEditDialog(target: BudgetTarget, onDismiss: () -> Unit, onSave: (Long) -> Unit) {
    var text by remember(target) {
        mutableStateOf(if (target.currentCents > 0) Money.formatCents(target.currentCents) else "")
    }
    val cents = Money.parseYuanToCents(text)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(target.label) },
        text = {
            Column {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it.filter { c -> c.isDigit() || c == '.' }.take(12) },
                    label = { Text("每月额度") },
                    prefix = { Text("¥ ") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    isError = text.isNotBlank() && cents == null,
                )
                Spacer(Modifier.height(8.dp))
                Text("填 0 表示取消这个预算", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onSave(cents ?: 0L) },
                enabled = text.isBlank() || cents != null,
            ) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
private fun CategoryPickerDialog(
    categories: List<CategoryEntity>,
    existingIds: Set<Long>,
    onDismiss: () -> Unit,
    onPick: (CategoryEntity) -> Unit,
) {
    val available = categories.filter { it.id !in existingIds }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("选个分类") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (available.isEmpty()) {
                    Text("所有支出分类都设过预算了")
                } else {
                    available.forEach { cat ->
                        TextButton(onClick = { onPick(cat) }, modifier = Modifier.fillMaxWidth()) {
                            Text(cat.name)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
    )
}