package com.tiegongji88.ui.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.tiegongji88.ai.ImportResult
import com.tiegongji88.ai.ModelFilePolicy
import com.tiegongji88.ai.ModelStatus
import com.tiegongji88.ai.ModelStore
import com.tiegongji88.data.model.TxnKind
import com.tiegongji88.diagnostics.DiagLog
import com.tiegongji88.ui.theme.ExpenseRed
import com.tiegongji88.ui.theme.IncomeGreen
import kotlinx.coroutines.launch

/**
 * 设置页：本地 AI 模型、模型导入、备份恢复、分类管理、诊断信息。
 *
 * 旧版读屏/通知监听已从 AndroidManifest 移除；这里不再提供会自动读屏/读通知的开关。
 */
@Composable
fun SettingsScreen(
    repo: com.tiegongji88.data.LedgerRepository,
    onMessage: (String) -> Unit,
    onAddCategory: (String, TxnKind) -> Unit = { _, _ -> },
    onDeleteCategory: (Long) -> Unit = {},
    onRenameCategory: (Long, String) -> Unit = { _, _ -> },
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var refreshTick by remember { mutableStateOf(0) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) refreshTick++
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    var modelStatus by remember(refreshTick) { mutableStateOf(ModelStore.status(context)) }
    var importing by remember { mutableStateOf(false) }
    var importProgress by remember { mutableStateOf("") }
    var showClearDiag by remember { mutableStateOf(false) }
    var showDiag by remember { mutableStateOf(false) }

    val diagLines = remember(refreshTick) { DiagLog.readAll() }
    val diagBytes = remember(refreshTick) { DiagLog.sizeBytes() }

    val postNotifGranted = remember(refreshTick) {
        Build.VERSION.SDK_INT < 33 ||
            androidx.core.content.ContextCompat.checkSelfPermission(
                context,
                android.Manifest.permission.POST_NOTIFICATIONS,
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED
    }
    val postNotifLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { refreshTick++ }

    val modelPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            importing = true
            importProgress = "正在准备导入模型…"
            val main = Handler(Looper.getMainLooper())
            val result = ModelStore.importModel(context, uri) { written, total ->
                val pct = if (total > 0) ((written * 100) / total).toInt().coerceIn(0, 100) else 0
                main.post { importProgress = "正在导入模型… $pct%" }
            }
            importing = false
            importProgress = ""
            when (result) {
                is ImportResult.Success -> {
                    modelStatus = ModelStore.status(context)
                    DiagLog.log("model", "import_ok", mapOf("sizeBytes" to result.sizeBytes))
                    onMessage("本地 AI 模型导入成功，可以离线截图记账了")
                }
                ImportResult.Cancelled -> onMessage("已取消模型导入")
                is ImportResult.Failed -> {
                    DiagLog.log("model", "import_failed", mapOf("reason" to result.reason))
                    onMessage(result.reason)
                }
            }
            refreshTick++
        }
    }

    val categories by repo.observeCategories().collectAsStateWithLifecycle(initialValue = emptyList())

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("设置", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        AutoPausedNotice()
        ModelCard(
            status = modelStatus,
            importing = importing,
            progress = importProgress,
            onPick = { modelPicker.launch(arrayOf("*/*")) },
        )
        NotificationPermissionCard(
            granted = postNotifGranted,
            onRequest = { postNotifLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS) },
            onOpenSettings = { openAppNotificationSettings(context) },
        )
        CategoryManageCard(
            categories = categories,
            onAdd = onAddCategory,
            onDelete = onDeleteCategory,
            onRename = onRenameCategory,
        )
        DataPortCard(repo = repo, onMessage = onMessage)
        DiagnosticCard(
            lines = diagLines,
            bytes = diagBytes,
            expanded = showDiag,
            onToggle = { showDiag = !showDiag },
            onCopy = {
                val text = diagLines.joinToString("\n").ifBlank { "暂无诊断记录" }
                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("88铁公鸡诊断信息", text))
                onMessage("诊断信息已复制，可以发给帮你排查的人")
            },
            onClear = { showClearDiag = true },
        )
        Card(shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("你的数据在哪", fontWeight = FontWeight.SemiBold)
                Text(
                    "账单和模型都只存在这台手机里，App 没有申请上网权限。" +
                        "截图只在内存里识字和解析，原图不保存；" +
                        "系统云备份已排除账单和模型，备份请用上面的导出功能。",
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Card(shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("关于", fontWeight = FontWeight.SemiBold)
                Text("88铁公鸡 v${com.tiegongji88.BuildConfig.VERSION_NAME}", fontSize = 13.sp)
                Text("一毛不拔，笔笔清楚。", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(
                    "OCR 移植自拾账（MIT）；OCR 模型来自 PP-OCRv4（Apache-2.0）；" +
                        "本地大模型 ${com.tiegongji88.ai.ModelFilePolicy.modelDisplayName}（Apache-2.0）+ LiteRT-LM（Apache-2.0）。详见 THIRD_PARTY_NOTICES。",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(Modifier.height(72.dp))
    }

    if (showClearDiag) {
        AlertDialog(
            onDismissRequest = { showClearDiag = false },
            title = { Text("清空诊断信息？") },
            text = { Text("只会清除本地运行日志，不影响任何账单、草稿和模型。") },
            confirmButton = {
                TextButton(onClick = {
                    showClearDiag = false
                    DiagLog.clear()
                    refreshTick++
                    onMessage("诊断信息已清空")
                }) { Text("清空", color = ExpenseRed) }
            },
            dismissButton = { TextButton(onClick = { showClearDiag = false }) { Text("取消") } },
        )
    }
}

@Composable
private fun AutoPausedNotice() {
    Card(shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("旧版自动读屏已停用", fontWeight = FontWeight.SemiBold)
            Text(
                "这一版不再读取微信/支付宝屏幕，也不会自己弹待确认通知。" +
                    "以后请用「记一笔 → 截图记账」主动选图或分享；旧版留下的自动草稿可以在待确认页一键清空。",
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
@Composable
private fun ModelCard(
    status: ModelStatus,
    importing: Boolean,
    progress: String,
    onPick: () -> Unit,
) {
    Card(shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("本地 AI 模型", fontWeight = FontWeight.SemiBold)
                    Text(
                        when (status) {
                            is ModelStatus.Ready -> "已就绪 · ${ModelFilePolicy.formatBytes(status.sizeBytes)}"
                            is ModelStatus.Invalid -> "模型文件有问题"
                            ModelStatus.Missing -> "还没导入模型"
                        },
                        fontSize = 12.sp,
                        color = when (status) {
                            is ModelStatus.Ready -> IncomeGreen
                            is ModelStatus.Invalid -> ExpenseRed
                            ModelStatus.Missing -> ExpenseRed
                        },
                    )
                }
            }
            Text(
                "识别账单前需要导入一次 ${com.tiegongji88.ai.ModelFilePolicy.fileName}（约 464 MiB）。" +
                    "它只保存在 App 私有目录，不会上传，也没有联网下载。",
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            when (status) {
                is ModelStatus.Ready -> {
                    Text("模型文件只在本机；重装 App 后需要重新导入。", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    OutlinedButton(onClick = onPick, enabled = !importing, modifier = Modifier.fillMaxWidth()) {
                        Text("重新导入模型文件")
                    }
                }
                is ModelStatus.Invalid -> {
                    Text(status.reason, fontSize = 12.sp, color = ExpenseRed)
                    Button(onClick = onPick, enabled = !importing, modifier = Modifier.fillMaxWidth()) {
                        Text("重新选择模型文件")
                    }
                }
                ModelStatus.Missing -> {
                    Button(onClick = onPick, enabled = !importing, modifier = Modifier.fillMaxWidth()) {
                        Text("选择 ${com.tiegongji88.ai.ModelFilePolicy.fileName} 文件")
                    }
                    Text(
                        "如果之前已经把模型传到手机，它通常在「文件管理 → Download」里；选错文件不会导入，会先校验大小和指纹。",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (importing) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(progress.ifBlank { "正在导入模型…" }, fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun NotificationPermissionCard(
    granted: Boolean,
    onRequest: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    Card(shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("预算提醒通知", fontWeight = FontWeight.SemiBold)
                    Text(
                        if (granted) "通知权限已开" else "还没开通知权限",
                        fontSize = 12.sp,
                        color = if (granted) IncomeGreen else ExpenseRed,
                    )
                }
                if (granted) {
                    TextButton(onClick = onOpenSettings) { Text("系统设置") }
                }
            }
            Text(
                "只用于预算快用完时提醒，不会再用通知弹自动识别的账单。没给权限也不影响记账和截图识别。",
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (!granted) {
                Button(onClick = onRequest, modifier = Modifier.fillMaxWidth()) { Text("允许预算提醒") }
                OutlinedButton(onClick = onOpenSettings, modifier = Modifier.fillMaxWidth()) { Text("去系统通知设置") }
            }
        }
    }
}

@Composable
private fun DiagnosticCard(
    lines: List<String>,
    bytes: Long,
    expanded: Boolean,
    onToggle: () -> Unit,
    onCopy: () -> Unit,
    onClear: () -> Unit,
) {
    Card(shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("诊断信息（只保存在本机）", fontWeight = FontWeight.SemiBold)
            Text(
                "只记录耗时、错误码、数量等脱敏信息，不会记录金额、商户、账单原文、通知正文或账号。" +
                    "遇到问题时可以复制给帮你排查的人；所有记录随时可清空。",
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                "当前：${lines.size} 条 · ${formatDiagnosticSize(bytes)}",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onCopy, modifier = Modifier.weight(1f)) { Text("复制诊断信息") }
                OutlinedButton(onClick = onToggle, modifier = Modifier.weight(1f)) {
                    Text(if (expanded) "收起" else "看看记录")
                }
            }
            TextButton(onClick = onClear) { Text("清空诊断信息", color = ExpenseRed, fontSize = 12.sp) }
            if (expanded) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(8.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    val preview = lines.takeLast(30).joinToString("\n").ifBlank { "暂无诊断记录" }
                    Text(preview, fontSize = 10.sp, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

private fun formatDiagnosticSize(bytes: Long): String = when {
    bytes < 1024L -> "$bytes B"
    bytes < 1024L * 1024L -> String.format(java.util.Locale.ROOT, "%.1f KB", bytes / 1024.0)
    else -> String.format(java.util.Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024.0))
}
@Composable
private fun CategoryManageCard(
    categories: List<com.tiegongji88.data.db.CategoryEntity>,
    onAdd: (String, TxnKind) -> Unit,
    onDelete: (Long) -> Unit,
    onRename: (Long, String) -> Unit,
) {
    var newName by remember { mutableStateOf("") }
    var newKind by remember { mutableStateOf(TxnKind.EXPENSE) }
    var renaming by remember { mutableStateOf<com.tiegongji88.data.db.CategoryEntity?>(null) }
    var renameText by remember { mutableStateOf("") }
    var deleting by remember { mutableStateOf<com.tiegongji88.data.db.CategoryEntity?>(null) }

    Card(shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("分类管理", fontWeight = FontWeight.SemiBold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = newName,
                    onValueChange = { newName = it.take(12) },
                    label = { Text("新分类") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                Button(
                    onClick = {
                        if (newName.isNotBlank()) {
                            onAdd(newName.trim(), newKind)
                            newName = ""
                        }
                    },
                    enabled = newName.isNotBlank(),
                ) { Text("添加") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(TxnKind.EXPENSE to "支出类", TxnKind.INCOME to "收入类").forEach { (k, label) ->
                    androidx.compose.material3.FilterChip(
                        selected = newKind == k,
                        onClick = { newKind = k },
                        label = { Text(label) },
                    )
                }
            }
            HorizontalDivider()
            categories.forEach { cat ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        cat.name + if (cat.kind == TxnKind.INCOME) "（收入）" else "",
                        fontSize = 14.sp,
                        modifier = Modifier.weight(1f),
                    )
                    if (!cat.builtIn) {
                        TextButton(onClick = { renaming = cat; renameText = cat.name }) { Text("改名", fontSize = 12.sp) }
                        TextButton(onClick = { deleting = cat }) { Text("删除", fontSize = 12.sp, color = ExpenseRed) }
                    } else {
                        Text("内置", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }

    if (renaming != null) {
        AlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text("分类改名") },
            text = {
                OutlinedTextField(value = renameText, onValueChange = { renameText = it.take(12) }, singleLine = true)
            },
            confirmButton = {
                TextButton(onClick = {
                    renaming?.let { onRename(it.id, renameText.trim()) }
                    renaming = null
                }, enabled = renameText.isNotBlank()) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { renaming = null }) { Text("取消") } },
        )
    }
    if (deleting != null) {
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("删除分类「${deleting!!.name}」？") },
            text = { Text("这个分类下的账目会归入「其他」，账目本身不会丢。") },
            confirmButton = {
                TextButton(onClick = {
                    deleting?.let { onDelete(it.id) }
                    deleting = null
                }) { Text("删除", color = ExpenseRed) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("取消") } },
        )
    }
}

private fun openAppNotificationSettings(context: Context) {
    val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
        putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
    }
    launch(context, intent)
}

private fun launch(context: Context, intent: Intent) {
    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        context.startActivity(intent)
    } catch (_: android.content.ActivityNotFoundException) {
        // 个别 ROM 没有这个设置页，用户可在系统设置里手动找
    }
}