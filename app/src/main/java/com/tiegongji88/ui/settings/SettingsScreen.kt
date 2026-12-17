package com.tiegongji88.ui.settings

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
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
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.tiegongji88.auto.AutoSettings
import com.tiegongji88.ui.theme.ExpenseRed
import com.tiegongji88.ui.theme.IncomeGreen

/**
 * 设置页 = 自动记账控制台 + 红米保活引导 + 数据说明。
 *
 * 每条通道两道锁：系统授权 + App 内开关。界面上把两道锁的状态都显示出来，
 * 缺哪一步就给一个直达按钮，不让用户瞎找。
 */
@Composable
fun SettingsScreen(
    repo: com.tiegongji88.data.LedgerRepository,
    onMessage: (String) -> Unit,
    onAddCategory: (String, com.tiegongji88.data.model.TxnKind) -> Unit = { _, _ -> },
    onDeleteCategory: (Long) -> Unit = {},
    onRenameCategory: (Long, String) -> Unit = { _, _ -> },
) {
    val context = LocalContext.current

    // 从系统设置页回来时刷新授权状态
    var refreshTick by remember { mutableStateOf(0) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) refreshTick++
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val notifGranted = remember(refreshTick) { AutoSettings.notificationAccessGranted(context) }
    val accessGranted = remember(refreshTick) { AutoSettings.accessibilityGranted(context) }
    var notifEnabled by remember(refreshTick) { mutableStateOf(AutoSettings.notificationChannelEnabled(context)) }
    var accessEnabled by remember(refreshTick) { mutableStateOf(AutoSettings.accessibilityChannelEnabled(context)) }

    // Android 13+ 发通知（草稿提醒/预算警告）需要 POST_NOTIFICATIONS 运行时授权
    val postNotifGranted = remember(refreshTick) {
        android.os.Build.VERSION.SDK_INT < 33 ||
            androidx.core.content.ContextCompat.checkSelfPermission(
                context, android.Manifest.permission.POST_NOTIFICATIONS,
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED
    }
    val postNotifLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
    ) { }

    // 分类管理用的分类列表
    val categories by repo.observeCategories()
        .collectAsStateWithLifecycle(initialValue = emptyList())

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("设置", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)

        // ---------- 通道一：读屏 ----------
        ChannelCard(
            title = "读屏自动记账（推荐）",
            description = "付完钱，读取支付成功页上的文字，自动生成待确认账单。信息最全，商家名也能抓到。",
            granted = accessGranted,
            grantedLabel = "无障碍已开启",
            missingLabel = "还没开无障碍",
            enabled = accessEnabled,
            onEnabledChange = {
                accessEnabled = it
                AutoSettings.setAccessibilityChannelEnabled(context, it)
            },
            onGrantClick = { openAccessibilitySettings(context) },
            grantButtonText = "去开无障碍",
            extraHint = if (!accessGranted) {
                "红米第一次开会被拦：先去「应用信息 → 高级设置 → 允许受限制的设置」，再回来开无障碍。"
            } else null,
        )

        // ---------- 通道二：通知 ----------
        ChannelCard(
            title = "通知栏记账（保险丝）",
            description = "读支付通知。信息少一些（常缺商家名），但权限稳定，读屏被系统掐掉时它还能顶上。",
            granted = notifGranted,
            grantedLabel = "通知使用权已授予",
            missingLabel = "还没给通知使用权",
            enabled = notifEnabled,
            onEnabledChange = {
                notifEnabled = it
                AutoSettings.setNotificationChannelEnabled(context, it)
            },
            onGrantClick = { openNotificationListenerSettings(context) },
            grantButtonText = "去给通知使用权",
            extraHint = null,
        )

        // ---------- 通知提醒授权（Android 13+） ----------
        if (!postNotifGranted) {
            Card(shape = RoundedCornerShape(16.dp)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("打开通知提醒", fontWeight = FontWeight.SemiBold)
                    Text(
                        "草稿提醒和预算警告要靠通知。没给通知权限时草稿仍会存进 App，只是不会响。",
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Button(
                        onClick = { postNotifLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS) },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("允许发通知") }
                    OutlinedButton(
                        onClick = { openAppNotificationSettings(context) },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("去系统通知设置") }
                }
            }
        } else {
            Card(shape = RoundedCornerShape(16.dp)) {
                Row(
                    Modifier.padding(16.dp).fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("通知提醒", fontWeight = FontWeight.SemiBold)
                        Text("通知权限已开", fontSize = 12.sp, color = IncomeGreen)
                    }
                    TextButton(onClick = { openAppNotificationSettings(context) }) { Text("系统通知设置") }
                }
            }
        }

        // ---------- 分类管理 ----------
        CategoryManageCard(
            categories = categories,
            onAdd = onAddCategory,
            onDelete = onDeleteCategory,
            onRename = onRenameCategory,
        )

        // ---------- 保活引导 ----------
        Card(shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("红米手机必做设置", fontWeight = FontWeight.SemiBold)
                Text(
                    "小米系统默认会掐掉后台应用。想让自动记账稳定工作，下面四步都要做一遍。",
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                HorizontalDivider()
                GuideStep("1", "允许受限制的设置", "应用信息 → 高级设置 → 允许受限制的设置。（HyperOS 3 在：应用信息 → 权限管理 → 右上角三个点）")
                GuideStep("2", "允许自启动", "应用信息 → 权限管理 → 自启动，打开。")
                GuideStep("3", "省电策略设为「无限制」", "应用信息 → 省电策略 → 选无限制。")
                GuideStep("4", "最近任务里给它加锁", "上滑打开最近任务，长按本 App 卡片 → 点锁图标。")
                OutlinedButton(
                    onClick = { openAppSettings(context) },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("打开本应用的系统设置页") }
            }
        }

        // ---------- 导出与备份 ----------
        DataPortCard(repo = repo, onMessage = onMessage)

        // ---------- 数据说明 ----------
        Card(shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("你的数据在哪", fontWeight = FontWeight.SemiBold)
                Text(
                    "全部存在这台手机的本地数据库里。这一版没有申请上网权限，账单不会离开手机。" +
                        "读屏抓到的文字也只在本机解析。系统云备份已排除账单数据——" +
                        "备份请用上面的导出功能。",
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
                    "OCR 与解析核心移植自开源项目拾账（MIT），见 THIRD_PARTY_NOTICES。",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        Spacer(Modifier.height(72.dp))
    }
}

@Composable
private fun ChannelCard(
    title: String,
    description: String,
    granted: Boolean,
    grantedLabel: String,
    missingLabel: String,
    enabled: Boolean,
    onEnabledChange: (Boolean) -> Unit,
    onGrantClick: () -> Unit,
    grantButtonText: String,
    extraHint: String?,
) {
    Card(shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(title, fontWeight = FontWeight.SemiBold)
                    Text(
                        if (granted) grantedLabel else missingLabel,
                        fontSize = 12.sp,
                        color = if (granted) IncomeGreen else ExpenseRed,
                    )
                }
                Switch(
                    checked = enabled,
                    onCheckedChange = onEnabledChange,
                    enabled = granted,
                )
            }
            Text(description, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (!granted) {
                Button(onClick = onGrantClick, modifier = Modifier.fillMaxWidth()) {
                    Text(grantButtonText)
                }
            }
            if (extraHint != null) {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    shape = RoundedCornerShape(10.dp),
                ) {
                    Text(
                        extraHint,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(10.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (granted && !enabled) {
                Text(
                    "系统权限已给，但 App 内开关是关的——打开右边开关才会工作。",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun GuideStep(index: String, title: String, detail: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(index, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary, fontSize = 15.sp)
        Column {
            Text(title, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Text(detail, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private fun openAppSettings(context: Context) {
    launch(context, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
        data = Uri.fromParts("package", context.packageName, null)
    })
}

private fun openAccessibilitySettings(context: Context) {
    launch(context, Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
}

private fun openNotificationListenerSettings(context: Context) {
    launch(context, Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
}

private fun openAppNotificationSettings(context: Context) {
    launch(context, Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
        putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
    })
}

/** 分类管理：增/删/改名。内置分类只能看，自定义分类可删可改名。 */
@Composable
private fun CategoryManageCard(
    categories: List<com.tiegongji88.data.db.CategoryEntity>,
    onAdd: (String, com.tiegongji88.data.model.TxnKind) -> Unit,
    onDelete: (Long) -> Unit,
    onRename: (Long, String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf("") }
    var newKind by remember { mutableStateOf(com.tiegongji88.data.model.TxnKind.EXPENSE) }
    var renaming by remember { mutableStateOf<com.tiegongji88.data.db.CategoryEntity?>(null) }
    var renameText by remember { mutableStateOf("") }
    var deleting by remember { mutableStateOf<com.tiegongji88.data.db.CategoryEntity?>(null) }

    Card(shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("分类管理", fontWeight = FontWeight.SemiBold)
                    Text(
                        "共 ${categories.size} 个分类，自定义的可删可改名",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                TextButton(onClick = { expanded = !expanded }) {
                    Text(if (expanded) "收起" else "管理")
                }
            }
            if (expanded) {
                // 新增
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    androidx.compose.material3.OutlinedTextField(
                        value = newName,
                        onValueChange = { newName = it.take(12) },
                        label = { Text("新分类名") },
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
                    ) { Text("加") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        com.tiegongji88.data.model.TxnKind.EXPENSE to "支出类",
                        com.tiegongji88.data.model.TxnKind.INCOME to "收入类",
                    ).forEach { (k, label) ->
                        androidx.compose.material3.FilterChip(
                            selected = newKind == k,
                            onClick = { newKind = k },
                            label = { Text(label) },
                        )
                    }
                }
                HorizontalDivider()
                // 列表：自定义的给改名/删除按钮
                categories.forEach { cat ->
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            cat.name + if (cat.kind == com.tiegongji88.data.model.TxnKind.INCOME) "（收入）" else "",
                            fontSize = 14.sp,
                            modifier = Modifier.weight(1f),
                        )
                        if (!cat.builtIn) {
                            TextButton(onClick = {
                                renaming = cat
                                renameText = cat.name
                            }) { Text("改名", fontSize = 12.sp) }
                            TextButton(onClick = { deleting = cat }) {
                                Text("删除", fontSize = 12.sp, color = ExpenseRed)
                            }
                        } else {
                            Text("内置", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }

    // 改名弹窗
    if (renaming != null) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text("分类改名") },
            text = {
                androidx.compose.material3.OutlinedTextField(
                    value = renameText,
                    onValueChange = { renameText = it.take(12) },
                    singleLine = true,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        renaming?.let { onRename(it.id, renameText.trim()) }
                        renaming = null
                    },
                    enabled = renameText.isNotBlank(),
                ) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { renaming = null }) { Text("取消") } },
        )
    }
    // 删除确认弹窗
    if (deleting != null) {
        androidx.compose.material3.AlertDialog(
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

private fun launch(context: Context, intent: Intent) {
    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        context.startActivity(intent)
    } catch (_: android.content.ActivityNotFoundException) {
        // 个别 ROM 没有这个设置页，用户可手动进系统设置找
    }
}