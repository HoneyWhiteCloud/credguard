@file:OptIn(ExperimentalMaterial3Api::class)

package com.credguard.app

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.ActivityResultLauncher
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
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.CompositionLocalProvider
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
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.content.edit
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.credguard.app.data.AppInfoResolver
import com.credguard.app.data.MainTab
import com.credguard.app.notify.NotificationHelper
import com.credguard.app.ui.ConfirmRequest
import com.credguard.app.ui.CredGuardViewModel
import com.credguard.app.ui.ExportFormat
import com.credguard.app.ui.components.BusyStatusBar
import com.credguard.app.ui.components.ConfirmDialogHost
import com.credguard.app.ui.components.CredGuardSnackbarHost
import com.credguard.app.ui.components.ExportLogsBottomSheet
import com.credguard.app.ui.components.InputValidityTracker
import com.credguard.app.ui.components.LocalInputValidity
import com.credguard.app.ui.components.SplashOverlay
import com.credguard.app.ui.components.TestNotifyChoiceDialog
import com.credguard.app.ui.components.pressScale
import com.credguard.app.ui.components.toVisuals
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
        const val EXTRA_EVENT_ID = "event_id"
        private const val UI_PREFS = "credguard_ui_prefs"
        private const val KEY_NOTIF_ASKED = "notif_permission_asked"
    }

    private val viewModel: CredGuardViewModel by viewModels()

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocaleHelper.wrapContext(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        splashScreen.setOnExitAnimationListener { it.remove() }
        enableEdgeToEdge()
        if (savedInstanceState == null) {
            handleDeepLink(intent, fromLaunch = true)
        }

        setContent {
            val state by viewModel.uiState.collectAsStateWithLifecycle()
            val snackbarHostState = remember { SnackbarHostState() }
            var pendingExportFormat by remember { mutableStateOf(ExportFormat.FULL_ZIP) }
            val currentLanguage = remember { LocaleHelper.getSelectedLanguage(this@MainActivity) }
            val inputValidity = remember { InputValidityTracker() }

            // Per-tab scroll state survives tab switches (AnimatedContent recreates the lists).
            val overviewList = rememberLazyListState()
            val scopeList = rememberLazyListState()
            val policyList = rememberLazyListState()
            val logsList = rememberLazyListState()

            val notifLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.RequestPermission(),
            ) {
                viewModel.refreshNotificationPermission()
            }

            val createZipLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.CreateDocument("application/zip"),
            ) { uri ->
                if (uri != null) viewModel.exportToUri(uri, ExportFormat.FULL_ZIP)
            }

            val createJsonlLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.CreateDocument("application/x-ndjson"),
            ) { uri ->
                if (uri != null) viewModel.exportToUri(uri, ExportFormat.FILTERED_JSONL)
            }

            // Ask for the notification permission automatically only once; afterwards the
            // banner / env pill decides between the system prompt and the settings page.
            LaunchedEffect(state.showSplash) {
                if (!state.showSplash && !notificationPermissionAsked() && canRequestNotificationPermission()) {
                    markNotificationPermissionAsked()
                    notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            }

            // Queued snackbars: each message is shown to completion, so an "Undo" can no longer
            // be swallowed by the next notice.
            LaunchedEffect(Unit) {
                viewModel.snackbars.collect { notice ->
                    val res = snackbarHostState.showSnackbar(notice.toVisuals())
                    if (res == SnackbarResult.ActionPerformed) notice.onAction?.invoke()
                }
            }

            // Back: non-overview tab -> overview; unsaved draft -> confirm instead of exiting.
            BackHandler(
                enabled = !state.showSettings && !state.showSplash &&
                    (state.selectedTab != MainTab.OVERVIEW || state.isDirty),
            ) {
                if (state.selectedTab != MainTab.OVERVIEW) {
                    viewModel.selectTab(MainTab.OVERVIEW)
                } else {
                    viewModel.requestLeaveIfDirty()
                }
            }

            CredGuardTheme {
                CompositionLocalProvider(LocalInputValidity provides inputValidity) {
                Box(modifier = Modifier.fillMaxSize()) {
                    Scaffold(
                        modifier = Modifier.fillMaxSize(),
                        topBar = {
                            Column {
                                TopAppBar(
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
                                            enabled = state.busyMessage == null && !state.loading,
                                        ) {
                                            Icon(
                                                Icons.Rounded.Refresh,
                                                contentDescription = stringResource(R.string.action_refresh),
                                            )
                                        }
                                        // Settings moved from the navigation-icon slot (reserved
                                        // for back/drawer) to the trailing actions.
                                        IconButton(onClick = { viewModel.openSettings() }) {
                                            Icon(
                                                imageVector = Icons.Rounded.Settings,
                                                contentDescription = stringResource(R.string.action_settings),
                                            )
                                        }
                                    },
                                )
                                BusyStatusBar(loading = state.loading, busyMessage = state.busyMessage)
                            }
                        },
                        bottomBar = {
                            Column {
                                UnsavedChangesBar(
                                    visible = state.isDirty,
                                    changedCount = state.dirtyCount,
                                    issue = state.validationIssues.firstOrNull()?.let { issue ->
                                        stringResource(issue.messageRes, *issue.args.toTypedArray())
                                    } ?: inputValidity.invalid.values.takeIf { it.isNotEmpty() }?.let { labels ->
                                        stringResource(R.string.rd_err_fields_invalid, labels.distinct().joinToString("、"))
                                    },
                                    busy = state.busyMessage != null,
                                    onDiscard = { viewModel.discardDraft() },
                                    onSave = { viewModel.saveDraft() },
                                )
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
                                            icon = { Icon(icon, contentDescription = null) },
                                            label = { Text(label) },
                                        )
                                    }
                                }
                            }
                        },
                        snackbarHost = {
                            if (!state.showSettings && !state.showProjectAbout) {
                                CredGuardSnackbarHost(hostState = snackbarHostState)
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
                                    listState = overviewList,
                                    onFixNotifications = { fixNotifications(notifLauncher) },
                                    onRetryRoot = { viewModel.refreshAll() },
                                    onStartOrRestart = { viewModel.startOrRestartDaemon() },
                                    onRequestStop = { viewModel.requestStopDaemon() },
                                    onTestNotify = { viewModel.requestTestNotification() },
                                    onResetBaseline = { viewModel.requestResetBaseline() },
                                    onOptimizeWakeWhitelist = { viewModel.optimizeWakeWhitelist() },
                                    onOpenExportSheet = { viewModel.setShowExportSheet(true) },
                                    onOpenLogs = { filter -> viewModel.openLogsWithFilter(filter) },
                                    onOpenEvent = { key -> viewModel.focusEvent(key) },
                                    onOpenPolicy = { viewModel.selectTab(MainTab.POLICY) },
                                    onOpenScope = { viewModel.selectTab(MainTab.SCOPE) },
                                )

                                MainTab.SCOPE -> ScopeScreen(
                                    state = state,
                                    listState = scopeList,
                                    onApplyPreset = { viewModel.applyPreset(it) },
                                    onUpdateDraft = { viewModel.updateDraft(it) },
                                    onToggleHardening = { viewModel.toggleHardening(it) },
                                )

                                MainTab.POLICY -> PolicyScreen(
                                    state = state,
                                    listState = policyList,
                                    onUpdateDraft = { viewModel.updateDraft(it) },
                                    onUpdateDraftWithUndo = { msg, apply, revert ->
                                        viewModel.updateDraftWithUndo(msg, apply, revert)
                                    },
                                    onTestNotify = { viewModel.requestTestNotification() },
                                    onOptimizeWakeWhitelist = { viewModel.optimizeWakeWhitelist() },
                                    onLoadInstalledApps = { viewModel.loadInstalledAppsIfNeeded() },
                                )

                                MainTab.LOGS -> LogsScreen(
                                    state = state,
                                    listState = logsList,
                                    onSelectLogSource = { viewModel.selectLogSource(it) },
                                    onSetFilter = { viewModel.setEventFilter(it) },
                                    onToggleHideSuppressed = { viewModel.setHideSuppressed(it) },
                                    onSearchChange = { viewModel.setSearchQuery(it) },
                                    onClearFilters = { viewModel.clearLogFilters() },
                                    onRefresh = { viewModel.refreshLogsOnly() },
                                    onOpenExportSheet = { viewModel.setShowExportSheet(true) },
                                    onOpenSettings = { viewModel.openSettings() },
                                    onRequestClearEvents = { viewModel.requestClearEvents() },
                                    onCopyText = { label, text -> viewModel.copyToClipboard(label, text) },
                                    onAllowUidNow = { uid -> viewModel.requestAllowUid(uid) },
                                    onShowAllForApp = { uid, pkg -> viewModel.showAllEventsForApp(uid, pkg) },
                                    onFocusHandled = { found -> viewModel.onFocusEventHandled(found) },
                                )
                            }
                        }
                    }

                    state.confirm?.let { request ->
                        ConfirmDialogHost(
                            request = request,
                            resolvedApps = state.resolvedApps,
                            onConfirm = { viewModel.confirmPending() },
                            onDismiss = { viewModel.dismissConfirm() },
                            onExportFirst = {
                                viewModel.dismissConfirm()
                                viewModel.setShowExportSheet(true)
                            },
                            onDiscardAndExit = {
                                viewModel.dismissConfirm()
                                viewModel.discardDraft()
                                finish()
                            },
                        )
                    }

                    if (state.showTestNotifyChoice) {
                        TestNotifyChoiceDialog(
                            changedCount = state.dirtyCount,
                            onSaveAndTest = { viewModel.sendTestNotification(saveFirst = true) },
                            onTestSaved = { viewModel.sendTestNotification(saveFirst = false) },
                            onDismiss = { viewModel.dismissTestNotifyChoice() },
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
                        enter = fadeIn(tween(180)) + slideInHorizontally(tween(200)) { it / 6 },
                        exit = fadeOut(tween(140)) + slideOutHorizontally(tween(160)) { it / 6 },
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
                            onPruneAllowlistedHistory = { viewModel.requestPruneHistory() },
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
    }

    // -------------------------------------------------------------------------------------------
    // Notification permission: system prompt when it can still be shown, settings page otherwise
    // (previously both were launched at once, stacking two screens).
    // -------------------------------------------------------------------------------------------

    private fun uiPrefs() = getSharedPreferences(UI_PREFS, MODE_PRIVATE)

    private fun notificationPermissionAsked(): Boolean = uiPrefs().getBoolean(KEY_NOTIF_ASKED, false)

    private fun markNotificationPermissionAsked() {
        uiPrefs().edit { putBoolean(KEY_NOTIF_ASKED, true) }
    }

    private fun canRequestNotificationPermission(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED

    private fun fixNotifications(launcher: ActivityResultLauncher<String>) {
        val promptAvailable = canRequestNotificationPermission() &&
            (!notificationPermissionAsked() || shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS))
        if (promptAvailable) {
            markNotificationPermissionAsked()
            launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }
        val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
            putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
        }
        runCatching { startActivity(intent) }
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
            viewModel.showSnackbar(getString(R.string.msg_export_failed, err.message ?: err.toString()), isError = true)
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
        if (intent?.getStringExtra(EXTRA_OPEN_TAB) != "logs") return
        if (fromLaunch) viewModel.dismissSplash()
        // Focus the exact event the notification was about (event_id from the redesign daemon).
        viewModel.openFromNotification(intent.getStringExtra(EXTRA_EVENT_ID))
        // Consume so a configuration change / re-delivery doesn't re-trigger the jump.
        intent.removeExtra(EXTRA_OPEN_TAB)
        intent.removeExtra(EXTRA_EVENT_ID)
    }
}

@androidx.compose.runtime.Composable
private fun UnsavedChangesBar(
    visible: Boolean,
    changedCount: Int,
    issue: String?,
    busy: Boolean,
    onDiscard: () -> Unit,
    onSave: () -> Unit,
) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(180)) + expandVertically(),
        exit = fadeOut(tween(140)) + shrinkVertically(),
    ) {
        Surface(
            color = if (issue != null) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.primaryContainer,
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
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = issue ?: stringResource(R.string.rd_unsaved_count, changedCount),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Medium,
                        color = if (issue != null) {
                            MaterialTheme.colorScheme.onErrorContainer
                        } else {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        },
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (issue == null) {
                        Text(
                            text = stringResource(R.string.rd_unsaved_restart_hint),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.75f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    TextButton(onClick = onDiscard, enabled = !busy) {
                        Text(stringResource(R.string.action_discard))
                    }
                    val canSave = !busy && issue == null
                    FilledTonalButton(
                        onClick = onSave,
                        enabled = canSave,
                        modifier = Modifier.pressScale(canSave),
                    ) {
                        Icon(Icons.Rounded.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(stringResource(R.string.action_save_reload))
                    }
                }
            }
        }
    }
}

// -------------------------------------------------------------------------------------------
// Previews
// -------------------------------------------------------------------------------------------

@Preview(showBackground = true, name = "Unsaved Changes Bar")
@Composable
fun UnsavedChangesBarPreview() {
    CredGuardTheme(dynamicColor = false) {
        Column {
            UnsavedChangesBar(
                visible = true,
                changedCount = 2,
                issue = null,
                busy = false,
                onDiscard = {},
                onSave = {},
            )
        }
    }
}

