package com.tiegongji88.ui.settings

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tiegongji88.data.LedgerRepository
import com.tiegongji88.data.export.BackupCodec
import com.tiegongji88.data.export.BackupMerger
import com.tiegongji88.data.export.CsvExporter
import com.tiegongji88.data.importer.BillImportMerger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 数据导入导出卡片。
 *
 * 用系统文件选择器（SAF）——不申请存储权限，你自己决定文件放哪。
 * 导出走「创建文档」，导入走「打开文档」，都是系统标准弹窗。
 */
@Composable
fun DataPortCard(repo: LedgerRepository, onMessage: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var pendingCsv by remember { mutableStateOf<String?>(null) }
    var pendingBackup by remember { mutableStateOf<String?>(null) }
    var importPlan by remember { mutableStateOf<BackupMerger.Plan?>(null) }
    var billPlan by remember { mutableStateOf<BillImportMerger.Plan?>(null) }
    var busy by remember { mutableStateOf(false) }

    val createCsv = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/csv")
    ) { uri ->
        val content = pendingCsv
        pendingCsv = null
        if (uri == null || content == null) return@rememberLauncherForActivityResult
        scope.launch {
            val ok = writeText(context, uri, content)
            onMessage(if (ok) "账单已导出，Excel 可直接打开" else "导出失败，换个位置试试")
        }
    }

    val createBackup = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        val content = pendingBackup
        pendingBackup = null
        if (uri == null || content == null) return@rememberLauncherForActivityResult
        scope.launch {
            val ok = writeText(context, uri, content)
            onMessage(if (ok) "备份已保存，换手机时用它恢复" else "备份失败，换个位置试试")
        }
    }

    val openBackup = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            busy = true
            val result = runCatching {
                val text = withContext(Dispatchers.IO) { readText(context, uri) }
                    ?: error("读不出文件内容")
                repo.planImport(text)
            }
            busy = false
            result.onSuccess { importPlan = it }
                .onFailure { onMessage("导入失败：${it.message ?: "文件格式不对"}") }
        }
    }

    val openBill = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            busy = true
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        repo.planBillImport(input)
                    } ?: error("打不开文件")
                }
            }
            busy = false
            result.onSuccess { billPlan = it }
                .onFailure { onMessage("导入失败：${it.message ?: "文件格式不对"}") }
        }
    }

    Card(shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("数据导出与备份", fontWeight = FontWeight.SemiBold)
            Text(
                "账单是你的资产。导出成表格方便对账，备份用来换手机或防误删。文件存哪由你决定。",
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            OutlinedButton(
                onClick = {
                    scope.launch {
                        busy = true
                        val csv = runCatching { repo.exportCsv() }.getOrNull()
                        busy = false
                        if (csv == null) {
                            onMessage("导出失败")
                        } else {
                            pendingCsv = csv
                            createCsv.launch(CsvExporter.fileName())
                        }
                    }
                },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth(),
            ) { Text("导出账单表格（CSV，Excel 能开）") }

            OutlinedButton(
                onClick = {
                    scope.launch {
                        busy = true
                        val json = runCatching { repo.exportBackup() }.getOrNull()
                        busy = false
                        if (json == null) {
                            onMessage("备份失败")
                        } else {
                            pendingBackup = json
                            createBackup.launch(BackupCodec.fileName())
                        }
                    }
                },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth(),
            ) { Text("导出完整备份（JSON）") }

            OutlinedButton(
                onClick = { openBackup.launch(arrayOf("application/json", "text/plain", "*/*")) },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth(),
            ) { Text("从备份恢复") }

            OutlinedButton(
                onClick = {
                    openBill.launch(
                        arrayOf(
                            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                            "text/csv", "text/comma-separated-values", "application/csv",
                            "text/plain", "application/octet-stream", "*/*",
                        )
                    )
                },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth(),
            ) { Text(if (busy) "处理中…" else "导入 Excel/CSV 账单（微信/支付宝）") }

            Text(
                "恢复不会覆盖现有账目：重复的自动跳过。",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    importPlan?.let { plan ->
        AlertDialog(
            onDismissRequest = { importPlan = null },
            title = { Text("确认恢复") },
            text = {
                Column {
                    Text(plan.summary.ifBlank { "没有需要新增的内容" })
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "现有的账目不会被改动或删除。",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        importPlan = null
                        scope.launch {
                            busy = true
                            val count = runCatching { repo.applyImport(plan) }.getOrDefault(0)
                            busy = false
                            onMessage("恢复完成，新增 $count 笔")
                        }
                    },
                    enabled = plan.newTxns.isNotEmpty() || plan.newCategories.isNotEmpty() || plan.budgets.isNotEmpty(),
                ) { Text("恢复") }
            },
            dismissButton = { TextButton(onClick = { importPlan = null }) { Text("取消") } },
        )
    }

    billPlan?.let { plan ->
        BillImportConfirmDialog(
            plan = plan,
            busy = busy,
            onConfirm = {
                scope.launch {
                    busy = true
                    val count = runCatching { repo.applyBillImport(plan) }.getOrDefault(0)
                    busy = false
                    billPlan = null
                    onMessage("导入完成，新增 $count 笔")
                }
            },
            onDismiss = { billPlan = null },
        )
    }
}

private suspend fun writeText(context: Context, uri: Uri, content: String): Boolean =
    withContext(Dispatchers.IO) {
        runCatching {
            context.contentResolver.openOutputStream(uri)?.use { out ->
                out.write(content.toByteArray(Charsets.UTF_8))
                out.flush()
            } ?: error("打不开输出流")
        }.isSuccess
    }

private fun readText(context: Context, uri: Uri): String? =
    runCatching {
        context.contentResolver.openInputStream(uri)?.use { input ->
            input.readBytes().toString(Charsets.UTF_8)
        }
    }.getOrNull()