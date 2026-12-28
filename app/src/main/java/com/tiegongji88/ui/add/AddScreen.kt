package com.tiegongji88.ui.add

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tiegongji88.core.Dates
import com.tiegongji88.core.Money
import com.tiegongji88.data.db.CategoryEntity
import com.tiegongji88.data.model.TxnKind
import com.tiegongji88.ui.components.categoryIcon
import com.tiegongji88.ui.theme.RoosterGold
import java.time.LocalDate

/**
 * 手动记一笔。金额输入用文本框而不是数字键盘弹层——
 * 少一层交互，也方便以后接语音/OCR 填进来。
 */
@Composable
fun AddScreen(
    categories: List<CategoryEntity>,
    onSave: (TxnKind, Long, Long, LocalDate, String) -> Unit,
    repo: com.tiegongji88.data.LedgerRepository,
    onMessage: (String) -> Unit,
    onDraftCreated: () -> Unit,
    sharedImageUri: android.net.Uri? = null,
    onSharedConsumed: () -> Unit = {},
) {
    var kind by remember { mutableStateOf(TxnKind.EXPENSE) }
    var amountText by remember { mutableStateOf("") }
    var selectedCategoryId by remember { mutableStateOf<Long?>(null) }
    var note by remember { mutableStateOf("") }
    var pickedDate by remember { mutableStateOf(Dates.today()) }
    var showDatePicker by remember { mutableStateOf(false) }

    val visibleCategories = categories.filter { it.kind == kind }
    // 切收支时把选中的分类清掉，避免拿支出分类记收入
    val effectiveCategoryId = selectedCategoryId?.takeIf { id -> visibleCategories.any { it.id == id } }
        ?: visibleCategories.firstOrNull()?.id

    val amountCents = Money.parseYuanToCents(amountText)
    val amountInvalid = amountText.isNotBlank() && amountCents == null
    val canSave = amountCents != null && amountCents > 0 && effectiveCategoryId != null

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        ScreenshotCard(
            repo = repo,
            categories = categories,
            onMessage = onMessage,
            onDraftCreated = onDraftCreated,
            sharedImageUri = sharedImageUri,
            onSharedConsumed = onSharedConsumed,
        )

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
                    placeholder = { Text("0.00", fontSize = 28.sp) },
                    textStyle = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold),
                    prefix = { Text("¥ ", fontSize = 22.sp) },
                    singleLine = true,
                    isError = amountInvalid,
                    supportingText = {
                        if (amountInvalid) Text("最多两位小数，别带符号")
                    },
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
                val selected = cat.id == effectiveCategoryId
                FilterChip(
                    selected = selected,
                    onClick = { selectedCategoryId = cat.id },
                    label = { Text(cat.name) },
                    leadingIcon = {
                        Icon(
                            categoryIcon(cat.iconName),
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                    },
                )
            }
        }

        Text("哪天", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(0 to "今天", 1 to "昨天", 2 to "前天").forEach { (offset, label) ->
                val day = Dates.today().minusDays(offset.toLong())
                FilterChip(
                    selected = pickedDate == day,
                    onClick = { pickedDate = day },
                    label = { Text(label) },
                )
            }
            // 更早的日期用日历选
            val isCustom = pickedDate < Dates.today().minusDays(2)
            FilterChip(
                selected = isCustom,
                onClick = { showDatePicker = true },
                label = { Text(if (isCustom) Dates.formatDay(pickedDate) else "选日期…") },
            )
        }
        if (showDatePicker) {
            val pickerState = androidx.compose.material3.rememberDatePickerState(
                initialSelectedDateMillis = pickedDate
                    .atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli(),
            )
            androidx.compose.material3.DatePickerDialog(
                onDismissRequest = { showDatePicker = false },
                confirmButton = {
                    androidx.compose.material3.TextButton(onClick = {
                        pickerState.selectedDateMillis?.let { millis ->
                            pickedDate = java.time.Instant.ofEpochMilli(millis)
                                .atZone(java.time.ZoneOffset.UTC).toLocalDate()
                        }
                        showDatePicker = false
                    }) { Text("确定") }
                },
                dismissButton = {
                    androidx.compose.material3.TextButton(onClick = { showDatePicker = false }) { Text("取消") }
                },
            ) {
                androidx.compose.material3.DatePicker(state = pickerState)
            }
        }

        OutlinedTextField(
            value = note,
            onValueChange = { note = it.take(60) },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("备注（可不填）") },
            singleLine = true,
        )

        Button(
            onClick = {
                val cents = amountCents ?: return@Button
                val catId = effectiveCategoryId ?: return@Button
                onSave(kind, cents, catId, pickedDate, note)
                amountText = ""
                note = ""
                pickedDate = Dates.today()
            },
            enabled = canSave,
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp),
            shape = RoundedCornerShape(14.dp),
        ) {
            Icon(Icons.Filled.Check, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text("记一笔", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        }

        Spacer(Modifier.height(24.dp))
    }
}

/** 待确认草稿列表：本地 AI 识别结果在这里由用户最后核对。 */
@Composable
fun DraftsScreen(
    drafts: List<com.tiegongji88.data.db.DraftEntity>,
    categories: List<CategoryEntity>,
    onConfirm: (com.tiegongji88.data.db.DraftEntity, Long, TxnKind, Long, String, String, String) -> Unit,
    onDismiss: (Long) -> Unit,
    onClearAll: () -> Unit = {},
) {
    var showClearDialog by remember { mutableStateOf(false) }

    if (drafts.isEmpty()) {
        Column(
            Modifier
                .fillMaxSize()
                .padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text("🐓", fontSize = 40.sp)
            Spacer(Modifier.height(10.dp))
            Text("没有待确认的账单", fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(6.dp))
            Text(
                "用「记一笔」里的截图记账，本地 AI 识别后会出现在这里",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        return
    }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("${drafts.size} 笔待确认", fontWeight = FontWeight.SemiBold)
            androidx.compose.material3.TextButton(onClick = { showClearDialog = true }) {
                Text("清空全部待确认", fontSize = 12.sp)
            }
        }
        Text(
            "下面都是没入账的草稿（自动记账 / 截图识别），金额、商户、分类都能改；" +
                "确认前不会扣钱、不会算进收支。",
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        drafts.forEach { draft ->
            DraftCard(draft, categories, onConfirm, onDismiss)
        }
        Spacer(Modifier.height(72.dp))
    }

    if (showClearDialog) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { showClearDialog = false },
            title = { Text("清空全部待确认？") },
            text = { Text("只删除还没确认的草稿（包括旧版自动记账留下的误判），已经入账的账单不会被删除。") },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = {
                    showClearDialog = false
                    onClearAll()
                }) { Text("清空", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { showClearDialog = false }) { Text("取消") }
            },
        )
    }
}

@Composable
private fun DraftCard(
    draft: com.tiegongji88.data.db.DraftEntity,
    categories: List<CategoryEntity>,
    onConfirm: (com.tiegongji88.data.db.DraftEntity, Long, TxnKind, Long, String, String, String) -> Unit,
    onDismiss: (Long) -> Unit,
) {
    var kind by remember(draft.id) { mutableStateOf(draft.kind) }
    val candidates = categories.filter { it.kind == kind }
    var pickedId by remember(draft.id) {
        mutableStateOf(draft.suggestedCategoryId ?: candidates.firstOrNull()?.id)
    }
    val effectiveId = pickedId?.takeIf { id -> candidates.any { it.id == id } }
        ?: candidates.firstOrNull()?.id
    var amountText by remember(draft.id) {
        mutableStateOf(if (draft.amountCents > 0) Money.formatCents(draft.amountCents) else "")
    }
    var merchantText by remember(draft.id) { mutableStateOf(draft.merchant) }
    var merchantLegalText by remember(draft.id) { mutableStateOf(draft.merchantLegal) }
    var note by remember(draft.id) { mutableStateOf(draft.note) }
    var rawExpanded by remember(draft.id) { mutableStateOf(false) }

    val cents = Money.parseYuanToCents(amountText)
    val canConfirm = cents != null && cents > 0 && effectiveId != null

    Card(shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    (draft.payApp.ifBlank { "未知" }) + " · " + sourceLabel(draft),
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    Dates.formatDay(Dates.fromEpochMillis(draft.occurredAt)),
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (draft.accountHint.isNotBlank()) {
                Text(
                    "付款方式：" + draft.accountHint,
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            OutlinedTextField(
                value = merchantText,
                onValueChange = { merchantText = it.take(40) },
                label = { Text("店铺/商家（展示名）") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = merchantLegalText,
                onValueChange = { merchantLegalText = it.take(60) },
                label = { Text("商户全称（选填）") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(TxnKind.EXPENSE to "支出", TxnKind.INCOME to "收入").forEach { (k, label) ->
                    FilterChip(
                        selected = kind == k,
                        onClick = { kind = k },
                        label = { Text(label) },
                    )
                }
            }
            OutlinedTextField(
                value = amountText,
                onValueChange = { it.filter { c -> c.isDigit() || c == '.' }.take(12).let { v -> amountText = v } },
                label = { Text(if (draft.amountCents <= 0) "金额（待填）" else "金额") },
                placeholder = { Text("0.00") },
                prefix = { Text("¥ ") },
                singleLine = true,
                isError = amountText.isNotBlank() && cents == null,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.fillMaxWidth(),
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                candidates.forEach { cat ->
                    FilterChip(
                        selected = effectiveId == cat.id,
                        onClick = { pickedId = cat.id },
                        label = { Text(cat.name, fontSize = 12.sp) },
                    )
                }
            }
            OutlinedTextField(
                value = note,
                onValueChange = { note = it.take(60) },
                label = { Text("备注") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            if (draft.needsCloudHelp) {
                Text(
                    "本地 AI 标了待核对项：请确认金额、商户和分类。",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.tertiary,
                )
            }
            if (draft.rawText.isNotBlank()) {
                androidx.compose.material3.TextButton(onClick = { rawExpanded = !rawExpanded }) {
                    Text(if (rawExpanded) "收起原文" else "看识别原文", fontSize = 12.sp)
                }
                if (rawExpanded) {
                    Text(
                        draft.rawText,
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(
                                MaterialTheme.colorScheme.surfaceVariant,
                                RoundedCornerShape(8.dp),
                            )
                            .padding(10.dp),
                    )
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                androidx.compose.material3.TextButton(onClick = { onDismiss(draft.id) }) { Text("忽略") }
                Spacer(Modifier.width(8.dp))
                Button(
                    onClick = {
                        val c = cents ?: return@Button
                        val id = effectiveId ?: return@Button
                        onConfirm(draft, id, kind, c, note, merchantText.trim(), merchantLegalText.trim())
                    },
                    enabled = canConfirm,
                ) { Text("确认入账") }
            }
        }
    }
}

private fun sourceLabel(draft: com.tiegongji88.data.db.DraftEntity): String = when (draft.source.name) {
    "OCR" -> "截图 AI"
    "ACCESSIBILITY" -> "自动记账"
    "NOTIFICATION" -> "自动记账（通知）"
    "MANUAL" -> "手动"
    "IMPORT" -> "导入"
    else -> draft.source.name
}
