package com.tiegongji88.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.tiegongji88.autobook.runtime.AutoBookPermissions
import com.tiegongji88.autobook.runtime.AutoBookPrefs
import com.tiegongji88.autobook.service.PaymentAutoBookService
import com.tiegongji88.ui.theme.ExpenseRed
import com.tiegongji88.ui.theme.IncomeGreen

/**
 * 设置页的「自动记账（无障碍）」卡片：总开关 + 首次说明页 + 两个权限的引导。
 *
 * 设计底线：
 * - 总开关默认关闭，开之前必须看一次说明页（会读什么、不会做什么、怎么关）；
 * - 只有用户亲手打开开关、并在系统里授权无障碍+悬浮窗后才开始工作；
 * - 只读文字、只在本机解析、只弹草稿窗，确认才入账。
 */
@Composable
fun AutoBookCard(onMessage: (String) -> Unit) {
    val context = LocalContext.current
    val prefs = remember { AutoBookPrefs.get(context) }
    var tick by remember { mutableStateOf(0) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) tick++
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val enabled = remember(tick) { prefs.enabled }
    val accessibilityOn = remember(tick) { AutoBookPermissions.isAccessibilityEnabled(context) }
    val overlayOn = remember(tick) { AutoBookPermissions.canDrawOverlays(context) }
    val autoConfirm = remember(tick) { prefs.autoConfirm }
    var showOnboarding by remember { mutableStateOf(false) }
    var showAutoConfirmDialog by remember { mutableStateOf(false) }

    fun activate() {
        prefs.enabled = true
        tick++
        // 立刻把无障碍服务抬成前台（常驻通知），避免退到微信/支付宝后被系统冻结
        PaymentAutoBookService.requestSync()
        when {
            !AutoBookPermissions.isAccessibilityEnabled(context) ->
                onMessage("自动记账已打开：还要到系统「无障碍」里开启「88铁公鸡 自动记账」")
            !AutoBookPermissions.canDrawOverlays(context) ->
                onMessage("自动记账已打开：还差悬浮窗权限")
            else -> onMessage("自动记账已打开")
        }
    }

    Card(shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("自动记账（无障碍）", fontWeight = FontWeight.SemiBold)
                    Text(
                        when {
                            !enabled -> "已关闭"
                            accessibilityOn && overlayOn -> "已打开 · 只读识别微信/支付宝支付成功页"
                            else -> "已打开但还缺权限，暂不生效"
                        },
                        fontSize = 12.sp,
                        color = when {
                            !enabled -> MaterialTheme.colorScheme.onSurfaceVariant
                            accessibilityOn && overlayOn -> IncomeGreen
                            else -> ExpenseRed
                        },
                    )
                }
                Switch(
                    checked = enabled,
                    onCheckedChange = { on ->
                        if (on) {
                            if (prefs.onboardingAccepted) activate() else showOnboarding = true
                        } else {
                            prefs.enabled = false
                            tick++
                            PaymentAutoBookService.requestSync()
                            onMessage("自动记账已关闭")
                        }
                    },
                )
            }
            Text(
                "开启并授权后：微信/支付宝出现支付成功页面 → 本机识别金额 → 弹小窗等你确认 → " +
                    "点「确认入账」才写账本。只读文字，不点击、不滑动、不自动入账；不联网、不上传。",
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            HorizontalDivider()
            PermissionRow(
                title = "无障碍服务",
                ok = accessibilityOn,
                okText = "已开启",
                failText = "未开启",
                actionText = if (accessibilityOn) "去查看" else "去开启",
                onAction = {
                    runCatching { context.startActivity(AutoBookPermissions.accessibilitySettingsIntent()) }
                        .onFailure { onMessage("打不开系统设置，请手动到 设置 → 无障碍 里开启") }
                },
            )
            PermissionRow(
                title = "悬浮窗权限",
                ok = overlayOn,
                okText = "已授权",
                failText = "未授权",
                actionText = if (overlayOn) "去查看" else "去授权",
                onAction = {
                    runCatching { context.startActivity(AutoBookPermissions.overlaySettingsIntent(context)) }
                        .onFailure { onMessage("打不开系统设置，请手动给本 App 开启「显示在其他应用上层」") }
                },
            )
            HorizontalDivider()
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("无需弹窗自动记账入账", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    Text(
                        if (autoConfirm) "已开启：识别成功直接入账，不再弹悬浮窗"
                        else "已关闭：付款后弹悬浮窗，点「确认入账」才写账本",
                        fontSize = 11.sp,
                        color = if (autoConfirm) IncomeGreen else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = autoConfirm,
                    onCheckedChange = { on ->
                        if (on) {
                            showAutoConfirmDialog = true
                        } else {
                            prefs.autoConfirm = false
                            tick++
                            onMessage("已关闭自动入账：恢复「付款后弹窗确认」")
                        }
                    },
                )
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("电池与后台", fontSize = 13.sp)
                    Text(
                        "如果锁屏后不触发，可到应用详情把省电策略设为「无限制」",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                TextButton(onClick = {
                    runCatching { context.startActivity(AutoBookPermissions.appDetailsIntent(context)) }
                }) { Text("去设置") }
            }
            if (enabled && (!accessibilityOn || !overlayOn)) {
                val missing = buildList {
                    if (!accessibilityOn) add("无障碍服务")
                    if (!overlayOn) add("悬浮窗权限")
                }.joinToString("、")
                Text(
                    "现在还不能自动记账：还差 $missing。",
                    fontSize = 12.sp,
                    color = ExpenseRed,
                )
            }
            Text(
                "提示：小米/澎湃系统若提示「受限设置」，请先到 应用信息 → 右上角菜单 → 允许受限设置，再回来开启无障碍服务；" +
                    "并把省电策略设为「无限制」、允许「自启动」、在最近任务里锁定本 App——否则系统会把后台进程冻结，收不到付款事件。" +
                    "开启期间顶部会有一条「自动记账运行中」的常驻通知（用来防止冻结，关掉开关就消失）。" +
                    "没有悬浮窗权限时不会弹窗，草稿会留在首页「待确认」里等你确认。",
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    if (showOnboarding) {
        AlertDialog(
            onDismissRequest = { showOnboarding = false },
            title = { Text("开启前先说明：会自动读什么") },
            text = {
                Text(
                    "开启后，88铁公鸡会在微信、支付宝出现支付成功页面时读取该页面文字，" +
                        "在本机识别金额并弹出确认小窗。\n\n" +
                        "· 只读文字：不点击、不滑动、不接管任何操作\n" +
                        "· 只在本机解析：App 没有联网权限，文字不会上传\n" +
                        "· 不会自动入账：每次都要你点「确认入账」\n" +
                        "· 随时能关：这里和系统无障碍设置里都能关\n\n" +
                        "还需要在系统设置里开启「88铁公鸡 自动记账」无障碍服务，并允许悬浮窗。",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showOnboarding = false
                    prefs.onboardingAccepted = true
                    activate()
                }) { Text("同意并开启") }
            },
            dismissButton = {
                TextButton(onClick = { showOnboarding = false }) { Text("先不开启") }
            },
        )
    }

    if (showAutoConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showAutoConfirmDialog = false },
            title = { Text("开启「无需弹窗自动记账入账」？") },
            text = {
                Text(
                    "开启后：识别到支付成功页面就直接写入账本，不再弹悬浮窗让你确认。" +
                        "金额 / 分类 / 商户 / 付款方式取自本机解析结果（入账后仍可在账本里修改或删除）。\n\n" +
                        "· 已做幂等保护：指纹去重、同金额同方向 10 分钟软去重、草稿唯一约束——同一笔不会重复入账\n" +
                        "· 想恢复「付款后弹窗确认」：把这个开关关掉即可\n\n" +
                        "建议：确认自动识别已经准确后再开启。",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showAutoConfirmDialog = false
                    prefs.autoConfirm = true
                    tick++
                    onMessage("已开启「无需弹窗自动记账入账」：识别成功直接入账")
                }) { Text("同意并开启") }
            },
            dismissButton = {
                TextButton(onClick = { showAutoConfirmDialog = false }) { Text("先不开启") }
            },
        )
    }
}

@Composable
private fun PermissionRow(
    title: String,
    ok: Boolean,
    okText: String,
    failText: String,
    actionText: String,
    onAction: () -> Unit,
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 13.sp)
            Text(
                if (ok) okText else failText,
                fontSize = 11.sp,
                color = if (ok) IncomeGreen else ExpenseRed,
            )
        }
        TextButton(onClick = onAction) { Text(actionText) }
    }
}