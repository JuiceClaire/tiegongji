package com.tiegongji.feature.settings

import android.content.Intent
import android.provider.Settings as AndroidSettings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationManagerCompat
import com.tiegongji.AppContainer
import com.tiegongji.core.time.Time
import com.tiegongji.data.io.BackupJson
import com.tiegongji.data.io.SafFile
import com.tiegongji.data.io.TxnCsvExporter
import com.tiegongji.ui.components.SectionTitle
import com.tiegongji.ui.components.SettingsRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

@Composable
fun SettingsScreen(
    container: AppContainer,
    onDebug: () -> Unit,
    onDataChanged: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val zone = container.clock.zone()

    var statusTick by remember { mutableIntStateOf(0) }
    val listenerEnabled = remember(statusTick) {
        runCatching {
            NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)
        }.getOrDefault(false)
    }

    var autoPost by remember { mutableStateOf(container.settings.autoPostEnabled) }
    var draftNotify by remember { mutableStateOf(container.settings.draftNotificationEnabled) }
    var whitelist by remember { mutableStateOf(container.settings.notificationWhitelist) }
    var showWhitelist by remember { mutableStateOf(false) }
    var candidates by remember { mutableStateOf<List<Pair<String, Int>>>(emptyList()) }
    var info by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }

    val versionName = remember {
        runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull() ?: "-"
    }
    val rulesVersion = remember {
        runCatching { container.rulesLoader.rules().version }.getOrDefault(-1)
    }

    fun fileName(prefix: String, ext: String): String =
        "$prefix-${Time.formatDate(container.clock.nowMillis(), zone).replace("-", "")}.$ext"

    // ---------- 导入账单 ----------
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            busy = true
            info = null
            try {
                val bytes = withContext(Dispatchers.IO) { SafFile.readBytes(context, uri) }
                if (bytes == null) {
                    info = "读取文件失败"
                } else {
                    val summary = container.importRepo.import(bytes)
                    info = buildString {
                        append("导入完成（").append(summary.format.cn).append("）\n")
                        append("解析 ").append(summary.parsed).append(" 条，新增 ")
                        append(summary.inserted).append(" 条，重复 ")
                        append(summary.duplicates).append(" 条，跳过 ")
                        append(summary.skipped).append(" 条")
                        if (summary.failures.isNotEmpty()) {
                            append("\n失败 ").append(summary.failures.size).append(" 行：")
                            append(summary.failures.first().reason)
                        }
                    }
                    onDataChanged()
                }
            } catch (t: Throwable) {
                info = "导入失败：${t.message}"
            } finally {
                busy = false
            }
        }
    }

    // ---------- 导出 CSV ----------
    val csvLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            busy = true
            try {
                val txns = container.txns.allForExport()
                val bytes = withContext(Dispatchers.IO) {
                    val out = ByteArrayOutputStream()
                    TxnCsvExporter.write(out, txns, zone)
                    out.toByteArray()
                }
                val ok = withContext(Dispatchers.IO) { SafFile.writeBytes(context, uri, bytes) }
                info = if (ok) "已导出 ${txns.size} 笔账单" else "导出失败"
            } catch (t: Throwable) {
                info = "导出失败：${t.message}"
            } finally {
                busy = false
            }
        }
    }

    // ---------- 备份 JSON ----------
    val backupLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            busy = true
            try {
                val txns = container.txns.allForExport()
                val categories = container.categories.all()
                val dict = container.categories.learnedMerchants()
                val json = withContext(Dispatchers.IO) {
                    BackupJson.build(txns, categories, dict, container.clock.nowMillis())
                }
                val ok = withContext(Dispatchers.IO) { SafFile.writeText(context, uri, json) }
                if (ok) {
                    container.settings.lastBackupAt = container.clock.nowMillis()
                    info = "已备份 ${txns.size} 笔账单"
                } else {
                    info = "备份失败"
                }
            } catch (t: Throwable) {
                info = "备份失败：${t.message}"
            } finally {
                busy = false
            }
        }
    }

    // ---------- 恢复 JSON ----------
    val restoreLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            busy = true
            try {
                val bytes = withContext(Dispatchers.IO) { SafFile.readBytes(context, uri) }
                if (bytes == null) {
                    info = "读取文件失败"
                } else {
                    val text = String(bytes, Charsets.UTF_8)
                    val summary = container.restoreRepo.restore(text)
                    info = "恢复完成：新增 ${summary.inserted} 笔，跳过重复 ${summary.skipped} 笔，补充分类 ${summary.categoriesAdded} 个"
                    onDataChanged()
                }
            } catch (t: Throwable) {
                info = "恢复失败：${t.message}"
            } finally {
                busy = false
            }
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp),
    ) {
        Text(
            text = "设置",
            modifier = Modifier.padding(start = 16.dp, top = 12.dp, bottom = 4.dp),
            fontSize = 20.sp,
            style = MaterialTheme.typography.headlineSmall,
        )

        SectionTitle("自动记账")
        SettingsRow(
            title = "通知读取权限",
            subtitle = if (listenerEnabled) "已开启，只读取白名单应用的通知" else "未开启，自动记账不会工作",
            onClick = {
                runCatching {
                    context.startActivity(Intent(AndroidSettings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                }
            },
            trailing = {
                Text(
                    text = if (listenerEnabled) "已开启" else "去开启",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.primary,
                )
            },
        )
        SettingsRow(
            title = "刷新权限状态",
            subtitle = "从系统设置返回后点这里",
            onClick = { statusTick++ },
        )
        SettingsRow(
            title = "通知白名单",
            subtitle = "${whitelist.size} 个应用：" + whitelist.joinToString("、") { shortPkg(it) },
            onClick = {
                showWhitelist = true
                scope.launch {
                    val observed = withContext(Dispatchers.IO) { container.rawEventDao.distinctPackages() }
                    val merged = LinkedHashMap<String, Int>()
                    com.tiegongji.data.prefs.Settings.DEFAULT_WHITELIST.forEach { merged[it] = 0 }
                    observed.forEach { (pkg, count) -> merged[pkg] = count }
                    candidates = merged.map { it.key to it.value }
                }
            },
        )
        SettingsRow(
            title = "高置信度自动入账",
            subtitle = "默认关闭：v1 先把准确性做扎实",
            trailing = {
                Switch(
                    checked = autoPost,
                    onCheckedChange = {
                        autoPost = it
                        container.settings.autoPostEnabled = it
                    },
                )
            },
        )
        SettingsRow(
            title = "待确认提醒",
            subtitle = "识别到新草稿时发一条通知",
            trailing = {
                Switch(
                    checked = draftNotify,
                    onCheckedChange = {
                        draftNotify = it
                        container.settings.draftNotificationEnabled = it
                    },
                )
            },
        )

        HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))

        SectionTitle("数据")
        SettingsRow(
            title = "导入微信 / 支付宝账单",
            subtitle = "选择导出的 zip 或 csv；自动去重",
            onClick = {
                importLauncher.launch(
                    arrayOf(
                        "application/zip",
                        "text/csv",
                        "text/comma-separated-values",
                        "application/octet-stream",
                    ),
                )
            },
        )
        SettingsRow(
            title = "导出 CSV",
            subtitle = "UTF-8 带 BOM，Excel 直接打开不乱码",
            onClick = { csvLauncher.launch(fileName("tiegongji-bills", "csv")) },
        )
        SettingsRow(
            title = "备份为 JSON",
            subtitle = "账单 + 分类 + 商户词典，可完整恢复",
            onClick = { backupLauncher.launch(fileName("tiegongji-backup", "json")) },
        )
        SettingsRow(
            title = "从 JSON 备份恢复",
            subtitle = "重复账单会被跳过",
            onClick = { restoreLauncher.launch(arrayOf("application/json", "*/*")) },
        )
        SettingsRow(
            title = "清空所有数据",
            subtitle = "不可恢复，建议先备份",
            onClick = { confirmClear = true },
        )

        HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))

        SectionTitle("调试")
        SettingsRow(
            title = "通知调试页",
            subtitle = "查看最近抓到的通知原文与解析过程",
            onClick = onDebug,
        )

        HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))

        SectionTitle("关于")
        SettingsRow(title = "版本", subtitle = "$versionName · 规则 v$rulesVersion")
        Surface(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
            color = MaterialTheme.colorScheme.surfaceVariant,
            shape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp),
        ) {
            Text(
                text = "铁公鸡不申请网络权限，所有数据只存在这台手机上。" +
                    "没有账号、没有云同步、没有统计上报。\n\n" +
                    "自动记账只读取你勾选的应用的通知，仅在本机解析。" +
                    "想验证这一点：系统设置里看本应用的权限，没有「网络」这一项。\n\n" +
                    "卸载 App 会连同数据库一起删除，换机前请先备份 JSON。",
                modifier = Modifier.padding(14.dp),
                fontSize = 12.sp,
                lineHeight = 18.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    if (busy) {
        Text(
            text = "处理中…",
            modifier = Modifier.padding(horizontal = 16.dp),
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.primary,
        )
    }

    info?.let { message ->
        AlertDialog(
            onDismissRequest = { info = null },
            title = { Text("提示") },
            text = { Text(message) },
            confirmButton = { TextButton(onClick = { info = null }) { Text("好") } },
        )
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("确认清空？") },
            text = { Text("将删除全部账单、待确认草稿和商户词典。分类保留。此操作不可恢复。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmClear = false
                        scope.launch {
                            container.txns.clearAllData()
                            withContext(Dispatchers.IO) { container.rawEventDao.clear() }
                            onDataChanged()
                            info = "已清空"
                        }
                    },
                ) {
                    Text("清空", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("取消") } },
        )
    }

    if (showWhitelist) {
        AlertDialog(
            onDismissRequest = { showWhitelist = false },
            title = { Text("允许读取通知的应用") },
            text = {
                Column(
                    modifier = Modifier
                        .heightIn(max = 420.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    Text(
                        text = "默认只读微信和支付宝。列表里出现过的其他应用也可以勾上（例如银行 App）。",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.outline,
                        modifier = Modifier.padding(bottom = 8.dp),
                    )
                    candidates.forEach { (pkg, count) ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    whitelist = if (pkg in whitelist) whitelist - pkg else whitelist + pkg
                                }
                                .padding(vertical = 4.dp),
                        ) {
                            Checkbox(checked = pkg in whitelist, onCheckedChange = null)
                            Column(modifier = Modifier.padding(start = 8.dp)) {
                                Text(text = shortPkg(pkg), fontSize = 14.sp)
                                Text(text = pkg, fontSize = 10.sp, color = MaterialTheme.colorScheme.outline)
                                if (count > 0) {
                                    Text(
                                        text = "已捕获 $count 条",
                                        fontSize = 10.sp,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        container.settings.notificationWhitelist = whitelist
                        showWhitelist = false
                    },
                ) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { showWhitelist = false }) { Text("取消") } },
        )
    }
}

private fun shortPkg(pkg: String): String = when (pkg) {
    "com.tencent.mm" -> "微信"
    "com.eg.android.AlipayGphone" -> "支付宝"
    else -> pkg.substringAfterLast('.').ifBlank { pkg }
}
