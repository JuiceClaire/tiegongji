package com.tiegongji88

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.filled.AddCircle
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.Savings
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tiegongji88.data.model.TxnKind
import com.tiegongji88.ui.LedgerViewModel
import com.tiegongji88.ui.add.AddScreen
import com.tiegongji88.ui.add.DraftsScreen
import com.tiegongji88.ui.budget.BudgetScreen
import com.tiegongji88.ui.home.HomeScreen
import com.tiegongji88.ui.settings.SettingsScreen
import com.tiegongji88.ui.stats.StatsScreen
import com.tiegongji88.ui.theme.TiegongjiTheme

class MainActivity : ComponentActivity() {

    /** 点通知进来时 +1，界面据此切到草稿页。 */
    private val draftsSignal = kotlinx.coroutines.flow.MutableStateFlow(0)

    /** 点预算警告通知进来时 +1，界面据此切到预算页。 */
    private val budgetSignal = kotlinx.coroutines.flow.MutableStateFlow(0)
    private val sharedImage = kotlinx.coroutines.flow.MutableStateFlow<android.net.Uri?>(null)

    /** Android 13+ 发通知要运行时授权；启动时申请一次（拒绝也不拦使用）。 */
    private val notificationPermissionLauncher =
        registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val repo = (application as TiegongjiApp).repository
        if (intent?.action == ACTION_OPEN_DRAFTS) draftsSignal.value++
        if (intent?.action == ACTION_OPEN_BUDGET) budgetSignal.value++
        extractSharedImage(intent)?.let { sharedImage.value = it }
        requestNotificationPermissionIfNeeded()
        setContent {
            TiegongjiTheme {
                AppRoot(repo, draftsSignal, budgetSignal, sharedImage)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.action == ACTION_OPEN_DRAFTS) draftsSignal.value++
        if (intent.action == ACTION_OPEN_BUDGET) budgetSignal.value++
        extractSharedImage(intent)?.let { sharedImage.value = it }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (android.os.Build.VERSION.SDK_INT < 33) return
        val granted = androidx.core.content.ContextCompat.checkSelfPermission(
            this, android.Manifest.permission.POST_NOTIFICATIONS,
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        if (!granted) {
            notificationPermissionLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    @Suppress("DEPRECATION")
    private fun extractSharedImage(intent: Intent?): android.net.Uri? {
        if (intent?.action != Intent.ACTION_SEND) return null
        val type = intent.type.orEmpty()
        if (!type.startsWith("image/")) return null
        return if (android.os.Build.VERSION.SDK_INT >= 33) {
            intent.getParcelableExtra(Intent.EXTRA_STREAM, android.net.Uri::class.java)
        } else {
            intent.getParcelableExtra(Intent.EXTRA_STREAM)
        }
    }

    companion object {
        const val ACTION_OPEN_DRAFTS = "com.tiegongji88.OPEN_DRAFTS"
        const val ACTION_OPEN_BUDGET = "com.tiegongji88.OPEN_BUDGET"
    }
}

private enum class Tab(val label: String, val icon: ImageVector) {
    HOME("账本", Icons.AutoMirrored.Filled.ReceiptLong),
    ADD("记一笔", Icons.Filled.AddCircle),
    STATS("统计", Icons.Filled.BarChart),
    BUDGET("预算", Icons.Filled.Savings),
    SETTINGS("设置", Icons.Filled.Settings),
}

@Composable
private fun AppRoot(
    repo: com.tiegongji88.data.LedgerRepository,
    draftsSignal: kotlinx.coroutines.flow.Flow<Int>,
    budgetSignal: kotlinx.coroutines.flow.Flow<Int>,
    sharedImage: kotlinx.coroutines.flow.MutableStateFlow<android.net.Uri?>,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val vm: LedgerViewModel = viewModel(factory = LedgerViewModel.Factory(repo, context.applicationContext))
    var tab by remember { mutableStateOf(Tab.HOME) }
    var showDrafts by remember { mutableStateOf(false) }
    var editingTxn by remember { mutableStateOf<com.tiegongji88.data.db.TxnEntity?>(null) }
    val sharedUri by sharedImage.collectAsStateWithLifecycle()

    // 从相册分享图片进来 → 落到「记一笔」页，那里会自动识别
    LaunchedEffect(sharedUri) {
        if (sharedUri != null) {
            tab = Tab.ADD
            showDrafts = false
        }
    }

    // 点通知栏的草稿提醒进来，直接落到待确认页
    LaunchedEffect(draftsSignal) {
        draftsSignal.collect { tick ->
            if (tick > 0) {
                tab = Tab.HOME
                showDrafts = true
            }
        }
    }

    // 点预算警告通知进来，直接落到预算页
    LaunchedEffect(budgetSignal) {
        budgetSignal.collect { tick ->
            if (tick > 0) {
                tab = Tab.BUDGET
                showDrafts = false
            }
        }
    }

    val month by vm.month.collectAsStateWithLifecycle()
    val overview by vm.overview.collectAsStateWithLifecycle()
    val grouped by vm.groupedTxns.collectAsStateWithLifecycle()
    val categories by vm.categories.collectAsStateWithLifecycle()
    val drafts by vm.drafts.collectAsStateWithLifecycle()
    val budgets by vm.budgetProgress.collectAsStateWithLifecycle()
    val ranks by vm.ranks.collectAsStateWithLifecycle()
    val rankKind by vm.rankKind.collectAsStateWithLifecycle()
    val toast by vm.toast.collectAsStateWithLifecycle()

    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(toast) {
        toast?.let {
            snackbar.showSnackbar(it)
            vm.consumeToast()
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            NavigationBar {
                Tab.entries.forEach { item ->
                    NavigationBarItem(
                        selected = tab == item,
                        onClick = {
                            tab = item
                            showDrafts = false
                        },
                        icon = {
                            if (item == Tab.HOME && drafts.isNotEmpty()) {
                                BadgedBox(badge = { Badge { Text(drafts.size.toString()) } }) {
                                    Icon(item.icon, contentDescription = item.label)
                                }
                            } else {
                                Icon(item.icon, contentDescription = item.label)
                            }
                        },
                        label = { Text(item.label) },
                    )
                }
            }
        },
    ) { padding ->
        Box(
            Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            when {
                showDrafts -> DraftsScreen(
                    drafts = drafts,
                    categories = categories,
                    onConfirm = { draft, catId, kind, cents, note, merchant, merchantLegal ->
                        vm.confirmDraft(draft, catId, kind, cents, note, merchant, merchantLegal)
                    },
                    onDismiss = { vm.dismissDraft(it) },
                    onClearAll = vm::clearDrafts,
                )

                editingTxn != null -> com.tiegongji88.ui.home.EditTxnScreen(
                    txn = editingTxn!!,
                    categories = categories,
                    onSave = { updated ->
                        vm.updateTxn(updated)
                        editingTxn = null
                    },
                    onCancel = { editingTxn = null },
                )

                tab == Tab.HOME -> HomeScreen(
                    month = month,
                    overview = overview,
                    grouped = grouped,
                    categories = categories,
                    drafts = drafts,
                    budgets = budgets,
                    roosterLine = vm.roosterLine(overview, budgets),
                    onPrevMonth = vm::previousMonth,
                    onNextMonth = vm::nextMonth,
                    onOpenDrafts = { showDrafts = true },
                    onEditTxn = { editingTxn = it },
                    onDeleteTxn = vm::deleteTxn,
                )

                tab == Tab.ADD -> AddScreen(
                    categories = categories,
                    onSave = { kind, cents, catId, date, note ->
                        vm.addManual(kind, cents, catId, date, note)
                    },
                    repo = repo,
                    onMessage = vm::notify,
                    onDraftCreated = { showDrafts = true },
                    sharedImageUri = sharedUri,
                    onSharedConsumed = { sharedImage.value = null },
                )

                tab == Tab.STATS -> StatsScreen(
                    month = month,
                    overview = overview,
                    ranks = ranks,
                    rankKind = rankKind,
                    onKindChange = vm::setRankKind,
                )

                tab == Tab.BUDGET -> BudgetScreen(
                    month = month,
                    progress = budgets,
                    categories = categories,
                    onSetBudget = vm::setBudget,
                )

                else -> SettingsScreen(
                    repo = repo,
                    onMessage = vm::notify,
                    onAddCategory = vm::addCategory,
                    onDeleteCategory = vm::deleteCustomCategory,
                    onRenameCategory = vm::renameCategory,
                )
            }
        }
    }
}