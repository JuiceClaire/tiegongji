package com.tiegongji.feature.stats

import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tiegongji.AppContainer
import com.tiegongji.core.money.Money
import com.tiegongji.core.time.Time
import com.tiegongji.data.repo.CategorySlice
import com.tiegongji.data.repo.MonthSummary
import com.tiegongji.domain.model.Direction
import com.tiegongji.domain.model.Txn
import com.tiegongji.ui.components.EmptyHint
import com.tiegongji.ui.components.MonthBar
import com.tiegongji.ui.components.ThinBar
import com.tiegongji.ui.theme.IncomeGreen
import java.time.YearMonth

@Composable
fun StatsScreen(container: AppContainer, refresh: Int) {
    val clock = container.clock
    val zone = clock.zone()
    var month by remember { mutableStateOf(Time.currentMonth(clock)) }
    var txns by remember { mutableStateOf<List<Txn>>(emptyList()) }
    var summary by remember { mutableStateOf(MonthSummary(0, 0)) }
    var breakdown by remember { mutableStateOf<List<CategorySlice>>(emptyList()) }

    LaunchedEffect(month, refresh) {
        txns = container.txns.monthTxns(month, limit = 2000)
        summary = container.txns.monthSummary(month)
        breakdown = container.txns.categoryBreakdown(month, Direction.EXPENSE)
    }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
    ) {
        MonthBar(
            month = month,
            onPrev = { month = month.minusMonths(1) },
            onNext = { month = month.plusMonths(1) },
        )

        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            StatBox("支出", Money.format(kotlin.math.abs(summary.expense)), MaterialTheme.colorScheme.primary, Modifier.weight(1f))
            StatBox("收入", Money.format(summary.income), IncomeGreen, Modifier.weight(1f))
            StatBox("结余", Money.format(summary.balance), MaterialTheme.colorScheme.onSurface, Modifier.weight(1f))
        }

        Surface(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surfaceVariant,
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Text(text = "每日支出", fontSize = 13.sp, color = MaterialTheme.colorScheme.outline)
                Spacer(modifier = Modifier.height(10.dp))
                DailyBarChart(
                    txns = txns,
                    month = month,
                    zone = zone,
                    modifier = Modifier.fillMaxWidth().height(120.dp),
                )
            }
        }

        if (breakdown.isEmpty()) {
            EmptyHint("这个月还没有支出")
        } else {
            Text(
                text = "支出分类",
                modifier = Modifier.padding(start = 20.dp, top = 12.dp, bottom = 6.dp),
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.outline,
            )
            val total = breakdown.sumOf { kotlin.math.abs(it.amount) }.coerceAtLeast(1)
            breakdown.forEach { slice ->
                val abs = kotlin.math.abs(slice.amount)
                Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(text = slice.category, fontSize = 14.sp)
                        Spacer(modifier = Modifier.weight(1f))
                        Text(
                            text = Money.format(abs) + "  ${(abs * 100 / total)}%",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.outline,
                        )
                    }
                    Spacer(modifier = Modifier.height(5.dp))
                    ThinBar(
                        fraction = abs.toFloat() / total.toFloat(),
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}

@Composable
private fun StatBox(label: String, value: String, color: Color, modifier: Modifier = Modifier) {
    Column(modifier = modifier) {
        Text(text = label, fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
        Text(text = value, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = color)
    }
}

/** 每日支出柱状图：Compose Canvas 手绘，不引图表库 */
@Composable
private fun DailyBarChart(txns: List<Txn>, month: YearMonth, zone: java.time.ZoneId, modifier: Modifier = Modifier) {
    val days = month.lengthOfMonth()
    val daily = LongArray(days)
    for (txn in txns) {
        if (txn.direction == Direction.EXPENSE) {
            val day = Time.toLocalDate(txn.occurredAt, zone).dayOfMonth
            if (day in 1..days) daily[day - 1] += -txn.amountCents
        }
    }
    val maxValue = (daily.maxOrNull() ?: 0L).coerceAtLeast(1L)
    val barColor = MaterialTheme.colorScheme.primary
    val emptyColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f)

    Canvas(modifier = modifier) {
        val gap = 1.5f
        val barWidth = ((size.width - gap * (days - 1)) / days).coerceAtLeast(1f)
        for (i in 0 until days) {
            val value = daily[i]
            val height = if (value <= 0) 2f else (size.height * value.toFloat() / maxValue.toFloat())
            val x = i * (barWidth + gap)
            drawRoundRect(
                color = if (value <= 0) emptyColor else barColor,
                topLeft = Offset(x, size.height - height),
                size = Size(barWidth, height),
                cornerRadius = CornerRadius(barWidth / 3f),
            )
        }
    }
}
