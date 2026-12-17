package com.tiegongji88.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tiegongji88.core.Dates
import com.tiegongji88.core.Money
import com.tiegongji88.data.importer.BillImportMerger
import com.tiegongji88.data.model.TxnKind
import com.tiegongji88.ui.theme.ExpenseRed
import com.tiegongji88.ui.theme.IncomeGreen
import java.time.Instant
import java.time.LocalDateTime

/**
 * Excel/CSV 账单导入的确认弹窗。
 *
 * 先给摘要（新增/跳过重复/跳过中性/失败），再给对账提示和失败原因，
 * 最后预览前 10 笔。用户点「导入」才落库——跟备份恢复一个套路。
 */
@Composable
fun BillImportConfirmDialog(
    plan: BillImportMerger.Plan,
    busy: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("确认导入账单") },
        text = {
            Column(
                Modifier
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                Text(plan.summary, fontWeight = FontWeight.SemiBold)

                if (plan.reconciliationNotes.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    plan.reconciliationNotes.forEach { note ->
                        Text(note, fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
                    }
                }

                if (plan.warnings.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    plan.warnings.take(3).forEach { warning ->
                        Text(warning, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }

                if (plan.failures.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Text("失败明细（前 5 条）：", fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    plan.failures.take(5).forEach { failure ->
                        Text(
                            "第${failure.rowIndex + 1}行：${failure.reason}",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }

                if (plan.preview.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    HorizontalDivider()
                    Spacer(Modifier.height(6.dp))
                    Text("预览（最新的前 ${plan.preview.size} 笔）：", fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(4.dp))
                    plan.preview.forEach { row -> PreviewLine(row) }
                }

                Spacer(Modifier.height(8.dp))
                Text(
                    "确认后只新增，不会改动或删除现有账目。重复的自动跳过。",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                enabled = plan.newTxns.isNotEmpty() && !busy,
            ) { Text(if (busy) "导入中…" else "导入 ${plan.newTxns.size} 笔") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !busy) { Text("取消") }
        },
    )
}

@Composable
private fun PreviewLine(row: BillImportMerger.PreviewRow) {
    val dateTime = LocalDateTime.ofInstant(Instant.ofEpochMilli(row.occurredAtMillis), Dates.zone())
    val timeText = "${Dates.formatDay(dateTime.toLocalDate())} " +
        "${dateTime.hour.toString().padStart(2, '0')}:${dateTime.minute.toString().padStart(2, '0')}"
    val isExpense = row.kind == TxnKind.EXPENSE
    Row(Modifier.fillMaxWidth()) {
        Column(Modifier.weight(1f)) {
            Text(
                row.merchant.ifEmpty { row.note.ifEmpty { "（无商家）" } },
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                "$timeText · ${row.categoryName}",
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            (if (isExpense) "-" else "+") + Money.display(row.amountCents),
            fontSize = 13.sp,
            color = if (isExpense) ExpenseRed else IncomeGreen,
        )
    }
    Spacer(Modifier.height(6.dp))
}