package com.tiegongji.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tiegongji.AppContainer
import com.tiegongji.MainActivity
import com.tiegongji.feature.debug.DebugScreen
import com.tiegongji.feature.entry.EntryScreen
import com.tiegongji.feature.home.HomeScreen
import com.tiegongji.feature.review.ReviewScreen
import com.tiegongji.feature.settings.SettingsScreen
import com.tiegongji.feature.stats.StatsScreen

enum class Tab(val label: String, val symbol: String) {
    HOME("账本", "账"),
    REVIEW("待确认", "待"),
    STATS("统计", "统"),
    SETTINGS("设置", "设"),
}

sealed interface Overlay {
    data object Entry : Overlay
    data object Debug : Overlay
}

/**
 * 单 Activity 自研导航：4 个 tab + 2 个全屏覆盖页。
 * 不用 Navigation 库（省依赖、省 KSP），返回栈只是"覆盖页是否打开"这么简单。
 */
@Composable
fun TjRoot(container: AppContainer, initialScreen: String?) {
    var tab by rememberSaveable { mutableStateOf(Tab.HOME) }
    var overlay by remember { mutableStateOf<Overlay?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    var draftCount by remember { mutableIntStateOf(0) }
    val snackbar = remember { SnackbarHostState() }

    LaunchedEffect(refresh) {
        draftCount = runCatching { container.txns.draftCount() }.getOrDefault(0)
    }
    LaunchedEffect(initialScreen) {
        if (initialScreen == MainActivity.SCREEN_REVIEW) tab = Tab.REVIEW
    }

    BackHandler(enabled = overlay != null) { overlay = null }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            if (overlay == null) {
                TjBottomBar(tab, draftCount) { tab = it }
            }
        },
    ) { padding ->
        Box(modifier = Modifier.fillMaxSize().padding(padding)) {
            when (val current = overlay) {
                Overlay.Entry -> EntryScreen(
                    container = container,
                    onCancel = { overlay = null },
                    onSaved = {
                        overlay = null
                        refresh++
                    },
                )

                Overlay.Debug -> DebugScreen(container = container, onBack = { overlay = null })
                null -> when (tab) {
                    Tab.HOME -> HomeScreen(
                        container = container,
                        refresh = refresh,
                        snackbar = snackbar,
                        onAdd = { overlay = Overlay.Entry },
                        onChanged = { refresh++ },
                    )

                    Tab.REVIEW -> ReviewScreen(
                        container = container,
                        refresh = refresh,
                        onChanged = { refresh++ },
                    )

                    Tab.STATS -> StatsScreen(container = container, refresh = refresh)

                    Tab.SETTINGS -> SettingsScreen(
                        container = container,
                        onDebug = { overlay = Overlay.Debug },
                        onDataChanged = { refresh++ },
                    )
                }
            }
        }
    }
}

@Composable
private fun TjBottomBar(selected: Tab, draftCount: Int, onSelect: (Tab) -> Unit) {
    NavigationBar {
        Tab.entries.forEach { tab ->
            NavigationBarItem(
                selected = selected == tab,
                onClick = { onSelect(tab) },
                icon = {
                    Text(
                        text = if (tab == Tab.REVIEW && draftCount > 0) draftCount.toString() else tab.symbol,
                        fontSize = 15.sp,
                    )
                },
                label = { Text(text = tab.label, fontSize = 11.sp) },
            )
        }
    }
}
