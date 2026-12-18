@file:OptIn(ExperimentalMaterial3Api::class)

package com.credguard.app

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ReceiptLong
import androidx.compose.material.icons.automirrored.rounded.ReceiptLong
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.credguard.app.data.MainTab
import com.credguard.app.notify.NotificationHelper
import com.credguard.app.ui.CredGuardViewModel
import com.credguard.app.ui.components.SplashOverlay
import com.credguard.app.ui.components.pressScale
import com.credguard.app.ui.screens.LogsScreen
import com.credguard.app.ui.screens.OverviewScreen
import com.credguard.app.ui.screens.PolicyScreen
import com.credguard.app.ui.screens.ScopeScreen
import com.credguard.app.ui.theme.CredGuardTheme

class MainActivity : ComponentActivity() {
    companion object {
        const val EXTRA_OPEN_TAB = "open_tab"
        const val EXTRA_ALERT_EVENT = "alert_event"
    }

    private val viewModel: CredGuardViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        splashScreen.setOnExitAnimationListener { it.remove() }
        enableEdgeToEdge()
        handleDeepLink(intent, fromLaunch = true)

        setContent {
            val state by viewModel.uiState.collectAsStateWithLifecycle()
            val snackbarHostState = remember { SnackbarHostState() }

            val notifLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.RequestPermission(),
            ) {
                viewModel.refreshNotificationPermission()
            }

            LaunchedEffect(state.showSplash) {
                if (!state.showSplash &&
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    !NotificationHelper.hasPostNotificationPermission(this@MainActivity)
                ) {
                    notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            }

            LaunchedEffect(state.snackbarMessage) {
                val msg = state.snackbarMessage ?: return@LaunchedEffect
                snackbarHostState.showSnackbar(msg)
                viewModel.consumeSnackbar()
            }

            CredGuardTheme {
                Box(modifier = Modifier.fillMaxSize()) {
                    Scaffold(
                        modifier = Modifier.fillMaxSize(),
                        topBar = {
                            Column {
                                TopAppBar(
                                    title = {
                                        Column {
                                            Text("CredGuard", style = MaterialTheme.typography.titleLarge)
                                            Text(
                                                text = state.status.moduleVersion ?: "v0.4.0-beta.1 [D] · eBPF 特权监控控制端",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                    },
                                    colors = TopAppBarDefaults.topAppBarColors(
                                        containerColor = MaterialTheme.colorScheme.surface,
                                    ),
                                    actions = {
                                        IconButton(
                                            onClick = { viewModel.refreshAll() },
                                            enabled = state.busyMessage == null,
                                        ) {
                                            Icon(Icons.Rounded.Refresh, contentDescription = "刷新状态")
                                        }
                                    },
                                )
                                if (state.loading || state.busyMessage != null) {
                                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                                }
                            }
                        },
                        bottomBar = {
                            NavigationBar {
                                for (tab in MainTab.entries) {
                                    val selected = state.selectedTab == tab
                                    val icon = when (tab) {
                                        MainTab.OVERVIEW -> if (selected) Icons.Rounded.Shield else Icons.Outlined.Shield
                                        MainTab.SCOPE -> if (selected) Icons.Rounded.Tune else Icons.Outlined.Tune
                                        MainTab.POLICY -> if (selected) Icons.Rounded.Security else Icons.Outlined.Security
                                        MainTab.LOGS -> if (selected) Icons.AutoMirrored.Rounded.ReceiptLong else Icons.AutoMirrored.Outlined.ReceiptLong
                                    }
                                    NavigationBarItem(
                                        selected = selected,
                                        onClick = { viewModel.selectTab(tab) },
                                        icon = { Icon(icon, contentDescription = tab.label) },
                                        label = { Text(tab.label) },
                                    )
                                }
                            }
                        },
                        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
                        floatingActionButton = {
                            AnimatedVisibility(
                                visible = state.isDirty && state.selectedTab != MainTab.OVERVIEW,
                                enter = scaleIn(tween(180)) + fadeIn(tween(180)),
                                exit = scaleOut(tween(130)) + fadeOut(tween(130)),
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    SmallFloatingActionButton(
                                        onClick = { viewModel.discardDraft() },
                                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                        modifier = Modifier.pressScale(),
                                    ) {
                                        Icon(Icons.AutoMirrored.Rounded.Undo, contentDescription = "撤销更改")
                                    }
                                    Spacer(modifier = Modifier.width(10.dp))
                                    ExtendedFloatingActionButton(
                                        onClick = { viewModel.saveDraft() },
                                        icon = { Icon(Icons.Rounded.Save, contentDescription = null) },
                                        text = { Text("保存并重载") },
                                        modifier = Modifier.pressScale(),
                                    )
                                }
                            }
                        },
                    ) { innerPadding ->
                        AnimatedContent(
                            targetState = state.selectedTab,
                            transitionSpec = {
                                (fadeIn(tween(200)) + slideInVertically(tween(200)) { it / 36 }) togetherWith
                                    fadeOut(tween(130))
                            },
                            label = "tab_transition",
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(innerPadding),
                        ) { targetTab ->
                            when (targetTab) {
                                MainTab.OVERVIEW -> OverviewScreen(
                                    state = state,
                                    onRequestNotificationPermission = {
                                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                            notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                        }
                                    },
                                    onStartOrRestart = { viewModel.startOrRestartDaemon() },
                                    onStop = { viewModel.stopDaemon() },
                                    onTestNotify = { viewModel.sendTestNotification() },
                                    onResetBaseline = { viewModel.resetBaseline() },
                                    onOptimizeWakeWhitelist = { viewModel.optimizeWakeWhitelist() },
                                    onOpenLogs = {
                                        viewModel.selectTab(MainTab.LOGS)
                                        viewModel.refreshLogsOnly()
                                    },
                                )

                                MainTab.SCOPE -> ScopeScreen(
                                    state = state,
                                    onApplyPreset = { viewModel.applyPreset(it) },
                                    onUpdateDraft = { viewModel.updateDraft(it) },
                                    onToggleHardening = { viewModel.toggleHardening(it) },
                                )

                                MainTab.POLICY -> PolicyScreen(
                                    state = state,
                                    onUpdateDraft = { viewModel.updateDraft(it) },
                                    onTestNotify = { viewModel.sendTestNotification() },
                                    onOptimizeWakeWhitelist = { viewModel.optimizeWakeWhitelist() },
                                )

                                MainTab.LOGS -> LogsScreen(
                                    state = state,
                                    onSelectLogSource = { viewModel.selectLogSource(it) },
                                    onSetFilter = { viewModel.setEventFilter(it) },
                                    onToggleHideSuppressed = { viewModel.setHideSuppressed(it) },
                                    onSearchChange = { viewModel.setSearchQuery(it) },
                                    onRefresh = { viewModel.refreshLogsOnly() },
                                    onRequestClearEvents = { viewModel.setShowClearEventsDialog(true) },
                                    onCopyText = { label, text -> viewModel.copyToClipboard(label, text) },
                                    onQuickAllowUid = { uid -> viewModel.quickAllowUid(uid) },
                                )
                            }
                        }
                    }

                    if (state.showClearEventsDialog) {
                        AlertDialog(
                            onDismissRequest = { viewModel.setShowClearEventsDialog(false) },
                            title = { Text("清空事件日志") },
                            text = { Text("确定要清空 /data/adb/credguard/events.jsonl 及其轮转备份 events.jsonl.1 吗？") },
                            confirmButton = {
                                TextButton(onClick = { viewModel.clearEvents() }) {
                                    Text("确认清空", color = MaterialTheme.colorScheme.error)
                                }
                            },
                            dismissButton = {
                                TextButton(onClick = { viewModel.setShowClearEventsDialog(false) }) {
                                    Text("取消")
                                }
                            },
                        )
                    }

                    AnimatedVisibility(
                        visible = state.showSplash,
                        exit = fadeOut(tween(240)) + scaleOut(targetScale = 1.04f, animationSpec = tween(240)),
                    ) {
                        SplashOverlay(onFinished = { viewModel.dismissSplash() })
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshNotificationPermission()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleDeepLink(intent, fromLaunch = false)
    }

    private fun handleDeepLink(intent: Intent?, fromLaunch: Boolean) {
        if (intent?.getStringExtra(EXTRA_OPEN_TAB) == "logs") {
            if (fromLaunch) {
                viewModel.dismissSplash()
            }
            viewModel.selectTab(MainTab.LOGS)
            viewModel.refreshLogsOnly()
        }
    }
}
