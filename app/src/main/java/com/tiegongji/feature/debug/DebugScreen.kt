package com.tiegongji.feature.debug

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tiegongji.AppContainer
import com.tiegongji.core.time.Time
import com.tiegongji.data.db.RawEventRow
import com.tiegongji.ui.components.EmptyHint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * 通知调试页：没有服务器，这是迭代规则的唯一入口。
 * 原文 + 每个解析阶段的中间结果都在这。
 */
@Composable
fun DebugScreen(container: AppContainer, onBack: () -> Unit) {
    val context = LocalContext.current
    val zone = container.clock.zone()
    var rows by remember { mutableStateOf<List<RawEventRow>>(emptyList()) }
    var selected by remember { mutableStateOf<RawEventRow?>(null) }

    LaunchedEffect(Unit) {
        rows = withContext(Dispatchers.IO) { container.rawEventDao.recent(100) }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onBack) { Text("返回") }
            Text(text = "通知调试（近 100 条）", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        }
        HorizontalDivider()

        if (rows.isEmpty()) {
            EmptyHint("还没有捕获到通知\n在系统设置里开启通知读取权限后，微信/支付宝的通知会出现在这里")
        } else {
            LazyColumn(modifier = Modifier.weight(1f)) {
                items(rows, key = { it.id }) { row ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { selected = row }
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                    ) {
                        Row {
                            Text(
                                text = row.outcome,
                                fontSize = 11.sp,
                                color = outcomeColor(row.outcome),
                                fontWeight = FontWeight.Medium,
                            )
                            Spacer(modifier = Modifier.weight(1f))
                            Text(
                                text = Time.formatDateTime(row.capturedAt, zone),
                                fontSize = 10.sp,
                                color = MaterialTheme.colorScheme.outline,
                            )
                        }
                        Spacer(modifier = Modifier.height(3.dp))
                        Text(
                            text = row.text.replace('\n', ' ').take(90),
                            fontSize = 13.sp,
                        )
                        Text(
                            text = row.pkg.orEmpty(),
                            fontSize = 10.sp,
                            color = MaterialTheme.colorScheme.outline,
                        )
                    }
                    HorizontalDivider()
                }
            }
        }
    }

    selected?.let { row ->
        val fullText = buildString {
            append("包名：").append(row.pkg.orEmpty()).append("\n")
            append("时间：").append(Time.formatDateTime(row.postedAt, zone)).append("\n")
            append("结果：").append(row.outcome).append("\n\n")
            append("原文：\n").append(row.text).append("\n\n")
            append("解析过程：\n").append(prettyTrace(row.detail))
        }
        AlertDialog(
            onDismissRequest = { selected = null },
            title = { Text("通知详情") },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxHeight(0.8f)
                        .verticalScroll(rememberScrollState()),
                ) {
                    Text(text = fullText, fontSize = 12.sp, lineHeight = 18.sp)
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        runCatching {
                            val clipboard = context.getSystemService(ClipboardManager::class.java)
                            clipboard?.setPrimaryClip(ClipData.newPlainText("tiegongji-debug", fullText))
                        }
                        selected = null
                    },
                ) { Text("复制全文") }
            },
            dismissButton = { TextButton(onClick = { selected = null }) { Text("关闭") } },
        )
    }
}

private fun prettyTrace(detail: String?): String {
    if (detail.isNullOrBlank()) return "（无，可能被过滤或解析异常）"
    return runCatching {
        val root = JSONObject(detail)
        val stages = root.optJSONArray("stages") ?: return root.toString()
        buildString {
            for (i in 0 until stages.length()) {
                val stage = stages.optJSONObject(i) ?: continue
                append(stage.optString("name")).append("：").append(stage.optString("detail")).append('\n')
            }
        }
    }.getOrElse { detail }
}

@Composable
private fun outcomeColor(outcome: String) = when {
    outcome.startsWith("DRAFTED") -> MaterialTheme.colorScheme.primary
    outcome.startsWith("DUPLICATE") -> MaterialTheme.colorScheme.outline
    outcome.startsWith("REJECTED") -> MaterialTheme.colorScheme.error
    else -> MaterialTheme.colorScheme.onSurface
}
