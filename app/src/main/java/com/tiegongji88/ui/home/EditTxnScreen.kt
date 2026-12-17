package com.tiegongji88.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tiegongji88.core.Dates
import com.tiegongji88.core.Money
import com.tiegongji88.data.db.CategoryEntity
import com.tiegongji88.data.db.TxnEntity
import com.tiegongji88.data.model.TxnKind
import java.time.LocalDate
import java.time.ZoneOffset

/**
 * 编辑一笔已入账的账目（首页点账目行进来）。
 * 预填原值，改完保存走 updateTxn；金额必须 >0。
 */
@Composable
fun EditTxnScreen(
    txn: TxnEntity,
    categories: List<CategoryEntity>,
    onSave: (TxnEntity) -> Unit,
    onCancel: () -> Unit,
) {
    var kind by remember(txn.id) { mutableStateOf(txn.kind) }
    var amountText by remember(txn.id) { mutableStateOf(Money.formatCents(txn.amountCents)) }
    var pickedId by remember(txn.id) { mutableStateOf(txn.categoryId) }
    var date by remember(txn.id) { mutableStateOf(Dates.fromEpochMillis(txn.occurredAt)) }
    var note by remember(txn.id) { mutableStateOf(txn.note) }
    var merchant by remember(txn.id) { mutableStateOf(txn.merchant) }
    var showDatePicker by remember { mutableStateOf(false) }

    val visibleCategories = categories.filter { it.kind == kind }
    val effectiveId = pickedId.takeIf { id -> visibleCategories.any { it.id == id } }
        ?: visibleCategories.firstOrNull()?.id
    val cents = Money.parseYuanToCents(amountText)
    val canSave = cents != null && cents > 0 && effectiveId != null

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("编辑账目", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)

        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            listOf(TxnKind.EXPENSE to "支出", TxnKind.INCOME to "收入").forEachIndexed { index, (k, label) ->
                SegmentedButton(
                    selected = kind == k,
                    onClick = { kind = k },
                    shape = SegmentedButtonDefaults.itemShape(index = index, count = 2),
                ) { Text(label) }
            }
        }

        Card(shape = RoundedCornerShape(18.dp)) {
            Column(Modifier.padding(18.dp)) {
                Text("金额", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = amountText,
                    onValueChange = { input -> amountText = input.filter { it.isDigit() || it == '.' }.take(12) },
                    modifier = Modifier.fillMaxWidth(),
                    prefix = { Text("¥ ", fontSize = 22.sp) },
                    singleLine = true,
                    isError = amountText.isNotBlank() && cents == null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                )
            }
        }

        Text("分类", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            visibleCategories.forEach { cat ->
                FilterChip(
                    selected = cat.id == effectiveId,
                    onClick = { pickedId = cat.id },
                    label = { Text(cat.name) },
                )
            }
        }

        Text("哪天", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedButton(onClick = { showDatePicker = true }) {
            Text("${date.year}年${Dates.formatDay(date)}")
        }
        if (showDatePicker) {
            val pickerState = rememberDatePickerState(
                initialSelectedDateMillis = date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
            )
            DatePickerDialog(
                onDismissRequest = { showDatePicker = false },
                confirmButton = {
                    TextButton(onClick = {
                        pickerState.selectedDateMillis?.let { millis ->
                            date = java.time.Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate()
                        }
                        showDatePicker = false
                    }) { Text("确定") }
                },
                dismissButton = {
                    TextButton(onClick = { showDatePicker = false }) { Text("取消") }
                },
            ) { DatePicker(state = pickerState) }
        }

        OutlinedTextField(
            value = merchant,
            onValueChange = { merchant = it.take(40) },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("商家/对方（可不填）") },
            singleLine = true,
        )
        OutlinedTextField(
            value = note,
            onValueChange = { note = it.take(60) },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("备注（可不填）") },
            singleLine = true,
        )

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = onCancel) { Text("取消") }
            Spacer(Modifier.width(8.dp))
            Button(
                onClick = {
                    val c = cents ?: return@Button
                    val catId = effectiveId ?: return@Button
                    onSave(
                        txn.copy(
                            kind = kind,
                            amountCents = c,
                            categoryId = catId,
                            occurredAt = Dates.toEpochMillis(date),
                            note = note.trim(),
                            merchant = merchant.trim(),
                        )
                    )
                },
                enabled = canSave,
            ) { Text("保存") }
        }
        Spacer(Modifier.height(48.dp))
    }
}