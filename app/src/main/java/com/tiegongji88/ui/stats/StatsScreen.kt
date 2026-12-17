package com.tiegongji88.ui.stats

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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tiegongji88.core.Dates
import com.tiegongji88.core.Money
import com.tiegongji88.data.CategoryRank
import com.tiegongji88.data.MonthOverview
import com.tiegongji88.data.model.TxnKind
import com.tiegongji88.ui.components.categoryIcon
import com.tiegongji88.ui.theme.ExpenseRed
import com.tiegongji88.ui.theme.IncomeGreen
import com.tiegongji88.ui.theme.RoosterGold
import java.time.YearMonth

@Composable
fun StatsScreen(
    month: YearMonth,
    overview: MonthOverview,
    ranks: List<CategoryRank>,
    rankKind: TxnKind,
    onKindChange: (TxnKind) -> Unit,
) {
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text(Dates.formatMonth(month), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SummaryTile("支出", overview.expenseCents, ExpenseRed, Modifier.weight(1f))
            SummaryTile("收入", overview.incomeCents, IncomeGreen, Modifier.weight(1f))
        }

        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            listOf(TxnKind.EXPENSE to "支出排行", TxnKind.INCOME to "收入排行").forEachIndexed { i, (k, label) ->
                SegmentedButton(
                    selected = rankKind == k,
                    onClick = { onKindChange(k) },
                    shape = SegmentedButtonDefaults.itemShape(index = i, count = 2),
                ) { Text(label) }
            }
        }

        if (ranks.isEmpty()) {
            Card(shape = RoundedCornerShape(16.dp)) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text("🐓", fontSize = 28.sp)
                    Spacer(Modifier.height(8.dp))
                    Text("这个月还没有数据", fontSize = 14.sp)
                }
            }
        } else {
            val total = ranks.sumOf { it.totalCents }
            Card(shape = RoundedCornerShape(16.dp)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    ranks.forEach { rank ->
                        RankRow(rank, if (rankKind == TxnKind.EXPENSE) ExpenseRed else IncomeGreen)
                    }
                    Spacer(Modifier.height(2.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("合计", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        Text(Money.display(total), fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    }
                }
            }
        }
        Spacer(Modifier.height(72.dp))
    }
}

@Composable
private fun SummaryTile(label: String, cents: Long, color: androidx.compose.ui.graphics.Color, modifier: Modifier) {
    Card(modifier = modifier, shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(16.dp)) {
            Text(label, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(4.dp))
            Text(Money.display(cents), color = color, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun RankRow(rank: CategoryRank, color: androidx.compose.ui.graphics.Color) {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(30.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    categoryIcon(rank.iconName),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(16.dp),
                )
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(rank.categoryName, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                Text("${rank.count} 笔 · ${(rank.share * 100).toInt()}%", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(Money.display(rank.totalCents), fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        }
        Spacer(Modifier.height(6.dp))
        Box(
            Modifier
                .fillMaxWidth()
                .height(5.dp)
                .clip(RoundedCornerShape(3.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
        ) {
            Box(
                Modifier
                    .fillMaxWidth(rank.share.coerceIn(0f, 1f))
                    .height(5.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(color)
            )
        }
    }
}