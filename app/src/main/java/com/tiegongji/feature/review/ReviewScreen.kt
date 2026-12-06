package com.tiegongji.feature.review

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tiegongji.AppContainer
import com.tiegongji.core.money.Money
import com.tiegongji.core.time.Time
import com.tiegongji.domain.model.Category
import com.tiegongji.domain.model.Direction
import com.tiegongji.domain.model.MissingField
import com.tiegongji.domain.model.Txn
import com.tiegongji.ui.components.CategoryPickerDialog
import com.tiegongji.ui.components.EmptyHint
import com.tiegongji.ui.theme.IncomeGreen
import kotlinx.coroutines.launch

/**
 * 待确认：v1 默认所有自动识别都进这里（准确性优先）。
 * 确认动作会把用户改过的分类写进商户词典。
 */
@Composable
fun ReviewScreen(container: AppContainer, refresh: Int, onChanged: () -> Unit) {
    val scope = rememberCoroutineScope()
    var drafts by remember { mutableStateOf<List<Txn>>(emptyList()) }
    var categories by remember { mutableStateOf<List<Category>>(emptyList()) }
    var picking by remember { mutableStateOf<Txn?>(null) }

    LaunchedEffect(refresh) {
        drafts = container.txns.drafts()
        categories = container.categories.all()
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(text = "待确认", fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
            Spacer(modifier = Modifier.weight(1f))
            if (drafts.isNotEmpty()) {
                TextButton(
                    onClick = {
                        scope.launch {
                            container.txns.confirmAllHighConfidence()
                            onChanged()
                        }
                    },
                ) { Text("确认高置信度", fontSize = 13.sp) }
            }
        }

        if (drafts.isEmpty()) {
            EmptyHint("没有待确认的账单\n自动识别的结果会出现在这里")
        } else {
            LazyColumn(modifier = Modifier.weight(1f)) {
                items(drafts, key = { it.id }) { txn ->
                    DraftCard(
                        txn = txn,
                        onConfirm = {
                            scope.launch {
                                container.txns.confirmDraft(txn.id)
                                onChanged()
                            }
                        },
                        onChangeCategory = { picking = txn },
                        onIgnore = {
                            scope.launch {
                                container.txns.ignoreDraft(txn.id)
                                onChanged()
                            }
                        },
                    )
                }
            }
        }
    }

    picking?.let { txn ->
        CategoryPickerDialog(
            categories = categories.filter { it.kind == txn.direction },
            selected = txn.category,
            onSelect = { category ->
                scope.launch {
                    container.txns.confirmDraft(txn.id, category)
                    onChanged()
                }
            },
            onDismiss = { picking = null },
        )
    }
}

@Composable
private fun DraftCard(
    txn: Txn,
    onConfirm: () -> Unit,
    onChangeCategory: () -> Unit,
    onIgnore: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = (if (txn.direction == Direction.INCOME) "+" else "-") +
                        Money.format(kotlin.math.abs(txn.amountCents)),
                    fontSize = 20.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (txn.direction == Direction.INCOME) {
                        IncomeGreen
                    } else {
                        MaterialTheme.colorScheme.primary
                    },
                )
                Spacer(modifier = Modifier.weight(1f))
                Text(
                    text = "置信度 ${(txn.confidence * 100).toInt()}%",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.outline,
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = txn.merchant ?: "未识别商户",
                fontSize = 14.sp,
            )
            Text(
                text = buildString {
                    append(txn.scene.cn)
                    append(" · ")
                    append(Time.formatDateTime(txn.occurredAt, java.time.ZoneId.systemDefault()))
                },
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.outline,
            )
            if (txn.category == null) {
                Text(
                    text = "缺分类，确认前建议补一个",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            Spacer(modifier = Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onConfirm) { Text("确认", fontSize = 13.sp) }
                OutlinedButton(onClick = onChangeCategory) { Text("改分类", fontSize = 13.sp) }
                TextButton(onClick = onIgnore) {
                    Text("忽略", fontSize = 13.sp, color = MaterialTheme.colorScheme.outline)
                }
            }
        }
    }
}
