@file:OptIn(ExperimentalMaterial3Api::class)

package com.credguard.app

import android.Manifest
import android.content.Context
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
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ReceiptLong
import androidx.compose.material.icons.automirrored.rounded.ReceiptLong
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.credguard.app.data.AppInfoResolver
import com.credguard.app.data.MainTab
import com.credguard.app.notify.NotificationHelper
import com.credguard.app.ui.CredGuardViewModel
import com.credguard.app.ui.ExportFormat
import com.credguard.app.ui.components.ExportLogsBottomSheet
import com.credguard.app.ui.components.SplashOverlay
import com.credguard.app.ui.components.pressScale
import com.credguard.app.ui.screens.LogsScreen
import com.credguard.app.ui.screens.OverviewScreen
import com.credguard.app.ui.screens.PolicyScreen
import com.credguard.app.ui.screens.ProjectAboutScreen
import com.credguard.app.ui.screens.ScopeScreen
import com.credguard.app.ui.screens.SettingsScreen
import com.credguard.app.ui.theme.CredGuardTheme
import com.credguard.app.util.LocaleHelper
import java.io.File

class MainActivity : ComponentActivity() {
    companion object {
        const val EXTRA_OPEN_TAB = "open_tab"
        const val EXTRA_ALERT_EVENT = "alert_event"
    }

    private val viewModel: CredGuardViewModel by viewModels()

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocaleHelper.wrapContext(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        splashScreen.setOnExitAnimationListener { it.remove() }
        enableEdgeToEdge()
        handleDeepLink(intent, fromLaunch = true)

        setContent {
            val state by viewModel.uiState.collectAsStateWithLifecycle()
            val snackbarHostState = remember { SnackbarHostState() }
            var pendingExportFormat by remember { mutableStateOf(ExportFormat.FULL_ZIP) }
            val currentLanguage = remember { LocaleHelper.getSelectedLanguage(this@MainActivity) }

            val notifLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.RequestPermission(),
            ) {
                viewModel.refreshNotificationPermission()
            }

            val createZipLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.CreateDocument("application/zip"),
            ) { uri ->
                if (uri != null) {
                    viewModel.exportToUri(uri, ExportFormat.FULL_ZIP)
                }
            }

            val createJsonlLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.CreateDocument("application/x-ndjson"),
            ) { uri ->
                if (uri != null) {
                    viewModel.exportToUri(uri, ExportFormat.FILTERED_JSONL)
                }
            }

            LaunchedEffect(state.showSplash) {
                if (!state.showSplash &&
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    !NotificationHelper.hasPostNotificationPermission(this@MainActivity)
                ) {
                    notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            }

            LaunchedEffect(state.snackbar) {
                val notice = state.snackbar ?: return@LaunchedEffect
                val res = snackbarHostState.showSnackbar(
                    message = notice.message,
                    actionLabel = notice.actionLabel,
                    duration = if (notice.actionLabel != null) SnackbarDuration.Long else SnackbarDuration.Short,
                )
                viewModel.consumeSnackbar()
                if (res == SnackbarResult.ActionPerformed && notice.undoUid != null) {
                    viewModel.revertAllowedUid(notice.undoUid)
                }
            }

            CredGuardTheme {
                Box(modifier = Modifier.fillMaxSize()) {
                    Scaffold(
                        modifier = Modifier.fillMaxSize(),
                        topBar = {
                            Column {
                                TopAppBar(
                                    navigationIcon = {
                                        IconButton(onClick = { viewModel.openSettings() }) {
                                            Icon(
                                                imageVector = Icons.Rounded.Settings,
                                                contentDescription = stringResource(R.string.action_settings),
                                            )
                                        }
                                    },
                                    title = {
                                        Column {
                                            Text(
                                                text = stringResource(R.string.app_name),
                                                style = MaterialTheme.typography.titleLarge,
                                            )
                                            Text(
                                                text = state.status.moduleVersion
                                                    ?: stringResource(
                                                        R.string.app_subtitle_fallback,
                                                        stringResource(R.string.app_version_badge),
                                                    ),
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
                                            Icon(
                                                Icons.Rounded.Refresh,
                                                contentDescription = stringResource(R.string.action_refresh),
                                            )
                                        }
                                    },
                                )

                                // Persistent cross-tab unsaved configuration bar
                                AnimatedVisibility(
                                    visible = state.isDirty,
                                    enter = fadeIn(tween(180)) + expandVertically(),
                                    exit = fadeOut(tween(140)) + shrinkVertically(),
                                ) {
                                    Surface(
                                        color = MaterialTheme.colorScheme.primaryContainer,
                                        tonalElevation = 2.dp,
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 16.dp, vertical = 6.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                        ) {
                                            Text(
                                                text = stringResource(R.string.unsaved_changes_hint),
                                                style = MaterialTheme.typography.labelLarge,
                                                fontWeight = FontWeight.Medium,
                                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f),
                                            )
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                            ) {
                                                TextButton(
                                                    onClick = { viewModel.discardDraft() },
                                                    enabled = state.busyMessage == null,
                                                ) {
                                                    Text(stringResource(R.string.action_discard))
                                                }
                                                FilledTonalButton(
                                                    onClick = { viewModel.saveDraft() },
                                                    enabled = state.busyMessage == null,
                                                    modifier = Modifier.pressScale(state.busyMessage == null),
                                                ) {
                                                    Icon(
                                                        Icons.Rounded.Save,
                                                        contentDescription = null,
                                                        modifier = Modifier.size(16.dp),
                                                    )
                                                    Spacer(modifier = Modifier.width(4.dp))
                                                    Text(stringResource(R.string.action_save_reload))
                                                }
                                            }
                                        }
                                    }
                                }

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
                                    val label = stringResource(tab.labelRes)
                                    NavigationBarItem(
                                        selected = selected,
                                        onClick = { viewModel.selectTab(tab) },
                                        icon = { Icon(icon, contentDescription = label) },
                                        label = { Text(label) },
                                    )
                                }
                            }
                        },
                        snackbarHost = {
                            if (!state.showSettings && !state.showProjectAbout) {
                                SnackbarHost(hostState = snackbarHostState)
                            }
                        },
                    ) { innerPadding ->
                        AnimatedContent(
                            targetState = state.selectedTab,
                            transitionSpec = {
                                (fadeIn(tween(180)) + slideInVertically(tween(180)) { it / 40 }) togetherWith
                                    fadeOut(tween(120))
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
                                    onRequestStop = { viewModel.setShowStopDaemonDialog(true) },
                                    onTestNotify = { viewModel.sendTestNotification() },
                                    onResetBaseline = { viewModel.resetBaseline() },
                                    onOptimizeWakeWhitelist = { viewModel.optimizeWakeWhitelist() },
                                    onOpenExportSheet = { viewModel.setShowExportSheet(true) },
                                    onOpenLogs = { filter -> viewModel.openLogsWithFilter(filter) },
                                    onOpenPolicy = { viewModel.selectTab(MainTab.POLICY) },
                                    onOpenScope = { viewModel.selectTab(MainTab.SCOPE) },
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
                                    onLoadInstalledApps = { viewModel.loadInstalledAppsIfNeeded() },
                                )

                                MainTab.LOGS -> LogsScreen(
                                    state = state,
                                    onSelectLogSource = { viewModel.selectLogSource(it) },
                                    onSetFilter = { viewModel.setEventFilter(it) },
                                    onToggleHideSuppressed = { viewModel.setHideSuppressed(it) },
                                    onSearchChange = { viewModel.setSearchQuery(it) },
                                    onRefresh = { viewModel.refreshLogsOnly() },
                                    onOpenExportSheet = { viewModel.setShowExportSheet(true) },
                                    onOpenSettings = { viewModel.openSettings() },
                                    onRequestClearEvents = { viewModel.setShowClearEventsDialog(true) },
                                    onCopyText = { label, text -> viewModel.copyToClipboard(label, text) },
                                    onAllowUidNow = { uid -> viewModel.allowUidImmediately(uid) },
                                )
                            }
                        }
                    }

                    if (state.showClearEventsDialog) {
                        AlertDialog(
                            onDismissRequest = { viewModel.setShowClearEventsDialog(false) },
                            title = { Text(stringResource(R.string.dialog_clear_events_title)) },
                            text = { Text(stringResource(R.string.dialog_clear_events_body)) },
                            confirmButton = {
                                TextButton(onClick = { viewModel.clearEvents() }) {
                                    Text(
                                        stringResource(R.string.dialog_clear_events_confirm),
                                        color = MaterialTheme.colorScheme.error,
                                    )
                                }
                            },
                            dismissButton = {
                                TextButton(onClick = { viewModel.setShowClearEventsDialog(false) }) {
                                    Text(stringResource(R.string.action_cancel))
                                }
                            },
                        )
                    }

                    if (state.showStopDaemonDialog) {
                        AlertDialog(
                            onDismissRequest = { viewModel.setShowStopDaemonDialog(false) },
                            title = { Text(stringResource(R.string.dialog_stop_title)) },
                            text = { Text(stringResource(R.string.dialog_stop_body)) },
                            confirmButton = {
                                TextButton(onClick = { viewModel.stopDaemon() }) {
                                    Text(
                                        stringResource(R.string.dialog_stop_confirm),
                                        color = MaterialTheme.colorScheme.error,
                                    )
                                }
                            },
                            dismissButton = {
                                TextButton(onClick = { viewModel.setShowStopDaemonDialog(false) }) {
                                    Text(stringResource(R.string.action_cancel))
                                }
                            },
                        )
                    }

                    if (state.showExportSheet) {
                        val filteredCount = remember(
                            state.events,
                            state.eventFilter,
                            state.hideSuppressed,
                            state.searchQuery,
                        ) {
                            viewModel.filteredEventsForCurrentState().size
                        }
                        ExportLogsBottomSheet(
                            filteredCount = filteredCount,
                            busy = state.busyMessage != null,
                            onDismiss = { viewModel.setShowExportSheet(false) },
                            onSaveToDevice = { format ->
                                pendingExportFormat = format
                                val fileName = viewModel.suggestedExportFileName(format)
                                when (pendingExportFormat) {
                                    ExportFormat.FULL_ZIP -> createZipLauncher.launch(fileName)
                                    ExportFormat.FILTERED_JSONL -> createJsonlLauncher.launch(fileName)
                                }
                            },
                            onShare = { format ->
                                viewModel.prepareShareFile(format) { file, mimeType ->
                                    shareExportFile(file, mimeType)
                                }
                            },
                        )
                    }

                    AnimatedVisibility(
                        visible = state.showSettings,
                        enter = fadeIn(tween(180)) + slideInHorizontally(tween(200)) { -it / 6 },
                        exit = fadeOut(tween(140)) + slideOutHorizontally(tween(160)) { -it / 6 },
                    ) {
                        SettingsScreen(
                            state = state,
                            currentLanguage = currentLanguage,
                            snackbarHostState = if (!state.showProjectAbout) snackbarHostState else null,
                            onBack = { viewModel.closeSettings() },
                            onUpdateEventBufferSize = { viewModel.updateEventBufferSize(it) },
                            onUpdateDaemonLogLines = { viewModel.updateDaemonLogLines(it) },
                            onToggleDefaultHideSuppressed = { viewModel.updateDefaultHideSuppressed(it) },
                            onToggleReconcileHistorical = { viewModel.updateReconcileHistoricalAllowlist(it) },
                            onPruneAllowlistedHistory = { viewModel.pruneAllowlistedHistory() },
                            onSelectLanguage = { lang ->
                                AppInfoResolver.clearLabelCache()
                                viewModel.syncLanguageToConfig(lang.toDaemonLanguage())
                                LocaleHelper.applyLanguage(this@MainActivity, lang)
                            },
                            onToggleSplashAnimation = { viewModel.updateShowSplashAnimation(it) },
                            onToggleAutoRefreshOnResume = { viewModel.updateAutoRefreshOnResume(it) },
                            onOpenProjectAbout = { viewModel.openProjectAbout() },
                        )
                    }

                    AnimatedVisibility(
                        visible = state.showProjectAbout,
                        enter = fadeIn(tween(180)) + slideInHorizontally(tween(200)) { it / 5 },
                        exit = fadeOut(tween(140)) + slideOutHorizontally(tween(160)) { it / 5 },
                    ) {
                        ProjectAboutScreen(
                            state = state,
                            snackbarHostState = snackbarHostState,
                            onBack = { viewModel.closeProjectAbout() },
                            onCopyText = { label, text -> viewModel.copyToClipboard(label, text) },
                            onShowMessage = { msg -> viewModel.showSnackbar(msg) },
                        )
                    }

                    AnimatedVisibility(
                        visible = state.showSplash,
                        exit = fadeOut(tween(180)),
                    ) {
                        SplashOverlay(onFinished = { viewModel.dismissSplash() })
                    }
                }
            }
        }
    }

    private fun shareExportFile(file: File, mimeType: String) {
        runCatching {
            val uri = FileProvider.getUriForFile(this, "${packageName}.fileprovider", file)
            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                type = mimeType
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(sendIntent, getString(R.string.export_share_chooser)))
        }.onFailure { err ->
            viewModel.showSnackbar(getString(R.string.msg_export_failed, err.message ?: err.toString()))
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.onAppResumed()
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
            viewModel.closeSettings()
            viewModel.selectTab(MainTab.LOGS)
            viewModel.refreshLogsOnly()
        }
    }
}
