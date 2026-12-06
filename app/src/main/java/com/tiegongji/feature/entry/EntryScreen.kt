package com.tiegongji.feature.entry

import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import com.tiegongji.domain.model.Category
import com.tiegongji.domain.model.Direction
import com.tiegongji.ui.components.TjChip
import kotlinx.coroutines.launch

private val ACCOUNTS = listOf("微信零钱", "支付宝", "银行卡", "现金")
private val KEYPAD = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", ".", "0", "⌫")

@Composable
fun EntryScreen(
    container: AppContainer,
    onCancel: () -> Unit,
    onSaved: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var direction by remember { mutableStateOf(Direction.EXPENSE) }
    var input by remember { mutableStateOf("") }
    var category by remember { mutableStateOf<String?>(null) }
    var account by remember { mutableStateOf<String?>(null) }
    var note by remember { mutableStateOf("") }
    var categories by remember { mutableStateOf<List<Category>>(emptyList()) }
    var saving by remember { mutableStateOf(false) }

    LaunchedEffect(direction) {
        categories = container.categories.byKind(direction)
        if (category != null && categories.none { it.name == category }) category = null
    }

    val cents = Money.parseInputToCents(input)
    val canSave = (cents ?: 0L) > 0L && !saving

    fun press(key: String) {
        when (key) {
            "⌫" -> input = input.dropLast(1)
            "." -> if (!input.contains(".")) input = (input.ifEmpty { "0" }) + "."
            else -> {
                if (input.length >= 9) return
                input = if (input == "0") key else input + key
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onCancel) { Text("取消") }
            Spacer(modifier = Modifier.weight(1f))
            DirectionToggle(direction = direction, onChange = { direction = it })
            Spacer(modifier = Modifier.weight(1f))
            TextButton(
                enabled = canSave,
                onClick = {
                    val value = cents ?: return@TextButton
                    if (saving) return@TextButton
                    saving = true
                    scope.launch {
                        container.txns.insertManual(
                            amountCents = value,
                            direction = direction,
                            category = category,
                            account = account,
                            merchant = null,
                            note = note.ifBlank { null },
                            occurredAt = container.clock.nowMillis(),
                        )
                        onSaved()
                    }
                },
            ) { Text("保存", fontWeight = FontWeight.SemiBold) }
        }

        Text(
            text = (if (direction == Direction.INCOME) "+" else "") +
                "¥" + (input.ifEmpty { "0" }),
            modifier = Modifier.fillMaxWidth().padding(vertical = 18.dp),
            textAlign = TextAlign.Center,
            fontSize = 40.sp,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.primary,
        )

        LazyRow(
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(categories, key = { it.name }) { item ->
                TjChip(
                    text = item.name,
                    selected = item.name == category,
                    onClick = { category = if (category == item.name) null else item.name },
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        LazyRow(
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(ACCOUNTS) { item ->
                TjChip(
                    text = item,
                    selected = item == account,
                    onClick = { account = if (account == item) null else item },
                )
            }
        }

        OutlinedTextField(
            value = note,
            onValueChange = { if (it.length <= 40) note = it },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            placeholder = { Text("备注（可选）", fontSize = 13.sp) },
            singleLine = true,
            textStyle = androidx.compose.ui.text.TextStyle(fontSize = 14.sp),
        )

        Spacer(modifier = Modifier.weight(1f))

        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 10.dp)) {
            KEYPAD.chunked(3).forEach { row ->
                Row(modifier = Modifier.fillMaxWidth()) {
                    row.forEach { key ->
                        KeypadKey(
                            text = key,
                            modifier = Modifier.weight(1f),
                            onClick = { press(key) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DirectionToggle(direction: Direction, onChange: (Direction) -> Unit) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Row {
            DirectionTab("支出", direction == Direction.EXPENSE) { onChange(Direction.EXPENSE) }
            DirectionTab("收入", direction == Direction.INCOME) { onChange(Direction.INCOME) }
        }
    }
}

@Composable
private fun DirectionTab(text: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .background(
                if (selected) MaterialTheme.colorScheme.primary else androidx.compose.ui.graphics.Color.Transparent,
                RoundedCornerShape(20.dp),
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 8.dp),
    ) {
        Text(
            text = text,
            fontSize = 13.sp,
            color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun KeypadKey(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier = modifier
            .padding(4.dp)
            .height(56.dp)
            .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(10.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            fontSize = if (text == "⌫") 18.sp else 20.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}
