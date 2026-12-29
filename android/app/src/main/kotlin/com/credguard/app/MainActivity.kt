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
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import com.credguard.app.ui.components.SectionCard
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import com.credguard.app.ui.SaveAction
import com.credguard.app.ui.components.DeviceGuide
import com.credguard.app.ui.designsystem.CgScaffold
import com.credguard.app.ui.designsystem.CgTopBar
import com.credguard.app.ui.designsystem.CgFloatingNavBar
import com.credguard.app.ui.designsystem.PredictivePane
import com.credguard.app.ui.designsystem.topBarTitleStyle
import com.credguard.app.data.RootShell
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
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.credguard.app.data.MainTab
import com.credguard.app.ui.rememberFilteredEvents
import com.credguard.app.ui.CredGuardUiState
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
    private var notificationNavigation by mutableIntStateOf(0)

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
            var currentLanguage by remember { mutableStateOf(LocaleHelper.getSelectedLanguage(this@MainActivity)) }
            val inputValidity = remember(state.invalidNumbers) {
                InputValidityTracker(state.invalidNumbers, viewModel::setInvalidNumber)
            }
            val issue = when {
                !state.configReady -> stringResource(R.string.edit_unavailable)
                state.invalidNumbers.isNotEmpty() -> stringResource(
                    R.string.rd_err_fields_invalid,
                    stringResource(state.invalidNumbers.keys.first()),
                )
                else -> state.validationIssues.firstOrNull()?.let {
                    stringResource(it.messageRes, *it.args.toTypedArray())
                }
            }
            val busy = state.busyMessage != null || state.loading
            val focus = LocalFocusManager.current
            val tabs = rememberSaveableStateHolder()
            val lists = MainTab.entries.associateWith { rememberLazyListState() }
            val traits = state.appPrefs.appearance
            var diagnostics by rememberSaveable { mutableStateOf(false) }
            var mergeImport by rememberSaveable { mutableStateOf(false) }
            val backupLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.CreateDocument("application/zip"),
            ) { uri -> uri?.let(viewModel::exportBackup) }
            val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
                if (uri != null) viewModel.importBackup(uri, mergeImport)
            }
            LaunchedEffect(state.showSettings) { if (!state.showSettings) diagnostics = false }
            var confirmDiscard by rememberSaveable(notificationNavigation) { mutableStateOf(false) }
            LaunchedEffect(state.selectedTab, state.showSettings) { focus.clearFocus() }
            LaunchedEffect(state.exitAfterSave) {
                if (state.exitAfterSave) finish()
            }

            val notifLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.RequestPermission(),
            ) {
                viewModel.refreshNotificationPermission()
            }

            val createZipLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.CreateDocument("application/zip"),
            ) { uri ->
                viewModel.completeExport(uri, ExportFormat.FULL_ZIP)
            }

            val createJsonlLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.CreateDocument("application/x-ndjson"),
            ) { uri ->
                viewModel.completeExport(uri, ExportFormat.FILTERED_JSONL)
            }

            LaunchedEffect(viewModel) {
                lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                    viewModel.shares.collect { (file, mimeType) -> shareExportFile(file, mimeType) }
                }
            }

            // Do not compete with the root manager prompt on first launch.
            LaunchedEffect(state.showSplash, state.loading, state.rootGranted) {
                if (!state.showSplash && !state.loading && state.rootGranted == true &&
                    !notificationPermissionAsked() && canRequestNotificationPermission()) {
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
                    (state.selectedTab != MainTab.OVERVIEW || state.hasEdits),
            ) {
                if (state.selectedTab != MainTab.OVERVIEW) {
                    viewModel.selectTab(MainTab.OVERVIEW)
                } else {
                    if (state.busyMessage == null) viewModel.requestLeaveIfDirty()
                }
            }

            CredGuardTheme(traits = traits) {
                CompositionLocalProvider(LocalInputValidity provides inputValidity) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        CgScaffold(
                            activeList = lists[state.selectedTab],
                            active = !state.showSettings && !state.showSplash,
                            critical = state.events.any { it.severity == "critical" && !it.suppressed },
                            modifier = Modifier.fillMaxSize().then(
                                if (state.showSettings || state.showSplash) Modifier.clearAndSetSemantics {} else Modifier,
                            ),
                            topBar = {
                                Column {
                                    CgTopBar(
                                        title = {
                                            Text(
                                                text = stringResource(
                                                    when {
                                                        state.selectedTab == MainTab.OVERVIEW -> R.string.app_name
                                                        !traits.expertMode && state.selectedTab == MainTab.SCOPE -> R.string.cg_protection
                                                        else -> state.selectedTab.labelRes
                                                    },
                                                ),
                                                style = topBarTitleStyle(),
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        },
                                        actions = {
                                            IconButton(
                                                onClick = { viewModel.refreshAll() },
                                                enabled = !busy && !state.refreshingLogs,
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
                                // Let the editor use the full area above the keyboard.
                                if (WindowInsets.ime.getBottom(LocalDensity.current) == 0) Column {
                                    UnsavedChangesBar(
                                        visible = state.hasEdits,
                                        changedCount = state.dirtyCount,
                                        action = state.saveAction,
                                        issue = issue,
                                        busy = busy,
                                        onDiscard = { confirmDiscard = true },
                                        onSave = { viewModel.saveDraft() },
                                    )
                                    CgFloatingNavBar(
                                        tabs = MainTab.entries.filter { traits.expertMode || it != MainTab.POLICY },
                                        selected = state.selectedTab,
                                        select = viewModel::selectTab,
                                    )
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
                                    .padding(innerPadding)
                                    .consumeWindowInsets(innerPadding)
                                    .imePadding(),
                                contentAlignment = Alignment.TopCenter,
                            ) { targetTab ->
                                tabs.SaveableStateProvider(targetTab.name) {
                                    TabContent(
                                        targetTab = targetTab,
                                        listState = lists.getValue(targetTab),
                                        state = state,
                                        viewModel = viewModel,
                                        onFixNotifications = { fixNotifications(notifLauncher) },
                                    )
                                }
                            }
                        }

                        if (confirmDiscard) {
                            androidx.compose.material3.AlertDialog(
                                onDismissRequest = { confirmDiscard = false },
                                title = { Text(stringResource(R.string.edit_discard_title)) },
                                text = { Text(stringResource(R.string.edit_discard_body)) },
                                confirmButton = {
                                    TextButton(onClick = {
                                        confirmDiscard = false
                                        viewModel.discardDraft()
                                    }) {
                                        Text(stringResource(R.string.action_discard), color = MaterialTheme.colorScheme.error)
                                    }
                                },
                                dismissButton = {
                                    TextButton(onClick = { confirmDiscard = false }) {
                                        Text(stringResource(R.string.rd_action_keep_editing))
                                    }
                                },
                            )
                        }

                        state.confirm?.let { request ->
                            ConfirmDialogHost(
                                request = request,
                                saveIssue = issue,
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
                                saveIssue = issue,
                                changedCount = state.dirtyCount,
                                onSaveAndTest = { viewModel.sendTestNotification(saveFirst = true) },
                                onTestSaved = { viewModel.sendTestNotification(saveFirst = false) },
                                onDismiss = { viewModel.dismissTestNotifyChoice() },
                            )
                        }

                        if (state.showExportSheet) {
                            val filtered = state.rememberFilteredEvents()
                            ExportLogsBottomSheet(
                                filteredCount = filtered.size,
                                busy = busy,
                                fullAvailable = state.rootGranted == true,
                                onDismiss = { viewModel.setShowExportSheet(false) },
                                onSaveToDevice = { format ->
                                    val fileName = viewModel.suggestedExportFileName(format)
                                    viewModel.beginExport(format, filtered)
                                    try {
                                        when (format) {
                                            ExportFormat.FULL_ZIP -> createZipLauncher.launch(fileName)
                                            ExportFormat.FILTERED_JSONL -> createJsonlLauncher.launch(fileName)
                                        }
                                    } catch (_: android.content.ActivityNotFoundException) {
                                        viewModel.completeExport(null, format)
                                        viewModel.showSnackbar(getString(R.string.export_no_picker), isError = true)
                                    }
                                },
                                onShare = { format -> viewModel.prepareShareFile(format, filtered) },
                            )
                        }

                        AnimatedVisibility(
                            visible = state.showSettings,
                            modifier = if (state.showProjectAbout || diagnostics) Modifier.clearAndSetSemantics {} else Modifier,
                            enter = fadeIn(tween(180)) + slideInHorizontally(tween(200)) { it / 6 },
                            exit = fadeOut(tween(140)) + slideOutHorizontally(tween(160)) { it / 6 },
                        ) {
                            PredictivePane(state.showSettings && !state.showProjectAbout && !diagnostics, viewModel::closeSettings) {
                                SettingsScreen(
                                    state = state,
                                    currentLanguage = currentLanguage,
                                    active = !state.showProjectAbout && !diagnostics,
                                    onAppearance = viewModel::setAppearance,
                                    onDiagnostics = { diagnostics = true },
                                    onExportBackup = { backupLauncher.launch("CredGuard-backup.zip") },
                                    onImportBackup = { merge ->
                                        mergeImport = merge
                                        importLauncher.launch(arrayOf("application/zip", "application/octet-stream"))
                                    },
                                    snackbarHostState = if (!state.showProjectAbout && !diagnostics) snackbarHostState else null,
                                    onBack = { viewModel.closeSettings() },
                                    onUpdateEventBufferSize = { viewModel.updateEventBufferSize(it) },
                                    onUpdateDaemonLogLines = { viewModel.updateDaemonLogLines(it) },
                                    onToggleDefaultHideSuppressed = { viewModel.updateDefaultHideSuppressed(it) },
                                    onToggleReconcileHistorical = { viewModel.updateReconcileHistoricalAllowlist(it) },
                                    onPruneAllowlistedHistory = { viewModel.requestPruneHistory() },
                                    onSelectLanguage = { lang ->
                                        viewModel.syncLanguageToConfig(lang.toDaemonLanguage())
                                        LocaleHelper.applyLanguage(this@MainActivity, lang)
                                        currentLanguage = lang
                                    },
                                    onToggleSplashAnimation = { viewModel.updateShowSplashAnimation(it) },
                                    onToggleAutoRefreshOnResume = { viewModel.updateAutoRefreshOnResume(it) },
                                    onOpenProjectAbout = { viewModel.openProjectAbout() },
                                )
                            }
                        }

                        AnimatedVisibility(
                            visible = state.showProjectAbout,
                            enter = fadeIn(tween(180)) + slideInHorizontally(tween(200)) { it / 5 },
                            exit = fadeOut(tween(140)) + slideOutHorizontally(tween(160)) { it / 5 },
                        ) {
                            PredictivePane(state.showProjectAbout, viewModel::closeProjectAbout) {
                                ProjectAboutScreen(
                                    state = state,
                                    snackbarHostState = snackbarHostState,
                                    onBack = { viewModel.closeProjectAbout() },
                                    onCopyText = { label, text -> viewModel.copyToClipboard(label, text) },
                                    onCopyFallback = { label, text ->
                                        viewModel.copyToClipboard(label, text, getString(R.string.msg_no_browser_copied))
                                    },
                                )
                            }
                        }

                        AnimatedVisibility(
                            visible = diagnostics && state.showSettings,
                            enter = fadeIn(),
                            exit = fadeOut(),
                        ) {
                            PredictivePane(diagnostics && state.showSettings, { diagnostics = false }) {
                                CgScaffold(
                                    topBar = {
                                        CgTopBar(
                                            title = { Text(stringResource(R.string.cg_diagnostics)) },
                                            navigationIcon = {
                                                TextButton(onClick = { diagnostics = false }) {
                                                    Text(stringResource(R.string.action_back))
                                                }
                                            },
                                        )
                                    },
                                    snackbarHost = { CredGuardSnackbarHost(hostState = snackbarHostState) },
                                ) { padding ->
                                    LazyColumn(
                                        contentPadding = padding,
                                        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
                                    ) {
                                        item { DeviceGuide(state.status, initiallyOpen = true) }
                                    }
                                }
                            }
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
        runCatching { startActivity(intent) }.onFailure {
            viewModel.showSnackbar(getString(R.string.cfg_settings_unavailable), isError = true)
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
            viewModel.showSnackbar(getString(R.string.msg_export_failed, err.message ?: err.toString()), isError = true)
        }
    }

    override fun onStart() {
        super.onStart()
        RootShell.setBackground(false)
    }

    override fun onStop() {
        RootShell.setBackground(true)
        super.onStop()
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
        notificationNavigation++
        if (fromLaunch) viewModel.dismissSplash()
        // Focus the exact event the notification was about (event_id from the redesign daemon).
        viewModel.openFromNotification(intent.getStringExtra(EXTRA_EVENT_ID))
        // Consume so a configuration change / re-delivery doesn't re-trigger the jump.
        intent.removeExtra(EXTRA_OPEN_TAB)
        intent.removeExtra(EXTRA_EVENT_ID)
    }
}

@Composable
private fun TabContent(
    targetTab: MainTab,
    listState: LazyListState,
    state: CredGuardUiState,
    viewModel: CredGuardViewModel,
    onFixNotifications: () -> Unit,
) {
    Box(Modifier.widthIn(max = 760.dp).fillMaxSize()) {
        if ((targetTab == MainTab.SCOPE || targetTab == MainTab.POLICY) && !state.configReady) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp)) {
                SectionCard(
                    title = stringResource(if (state.loading) R.string.overview_checking else R.string.edit_unavailable),
                ) {
                    if (!state.loading) {
                        Text(
                            stringResource(
                                when {
                                    state.rootGranted != true -> state.rootIssueBody
                                    !state.statusReadFailed && !state.status.moduleInstalled -> R.string.banner_no_module_body
                                    else -> R.string.edit_unavailable_body
                                },
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Spacer(Modifier.height(12.dp))
                        FilledTonalButton(onClick = { viewModel.refreshAll() }, enabled = state.busyMessage == null) {
                            Text(stringResource(R.string.rd_action_recheck))
                        }
                    }
                }
            }
        } else when (targetTab) {
            MainTab.OVERVIEW -> OverviewScreen(
                state = state,
                listState = listState,
                onFixNotifications = onFixNotifications,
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
                listState = listState,
                onApplyPreset = { viewModel.applyPreset(it) },
                onUpdateDraft = { viewModel.updateDraft(it) },
                onToggleHardening = { viewModel.toggleHardening(it) },
                onLoadInstalledApps = viewModel::loadInstalledAppsIfNeeded,
            )

            MainTab.POLICY -> PolicyScreen(
                state = state,
                listState = listState,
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
                listState = listState,
                onSelectLogSource = { viewModel.selectLogSource(it) },
                onSetFilter = { viewModel.setEventFilter(it) },
                onToggleHideSuppressed = { viewModel.setHideSuppressed(it) },
                onSearchChange = { viewModel.setSearchQuery(it) },
                onClearFilters = { viewModel.clearLogFilters() },
                onRefresh = {
                    if (state.rootGranted == true && state.status.moduleInstalled && !state.statusReadFailed) {
                        viewModel.refreshLogsOnly()
                    } else {
                        viewModel.refreshAll()
                    }
                },
                onOpenExportSheet = { viewModel.setShowExportSheet(true) },
                onOpenSettings = { viewModel.openSettings() },
                onRequestClearEvents = { viewModel.requestClearEvents() },
                onCopyText = { label, text -> viewModel.copyToClipboard(label, text) },
                onAllowUidNow = { uid -> viewModel.requestAllowUid(uid) },
                onShowAllForApp = viewModel::showAllEventsForApp,
                onFocusHandled = { found -> viewModel.onFocusEventHandled(found) },
            )
        }
    }
}

@Composable
private fun UnsavedChangesBar(
    visible: Boolean,
    changedCount: Int,
    action: SaveAction = SaveAction.HOT_RELOAD,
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
        val colors = MaterialTheme.colorScheme
        Surface(
            color = if (issue == null) colors.primaryContainer else colors.errorContainer,
            modifier = Modifier.fillMaxWidth(),
        ) {
            BoxWithConstraints(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                val compact = maxWidth < 440.dp * LocalDensity.current.fontScale
                val message: @Composable () -> Unit = {
                    Column {
                        Text(
                            issue ?: stringResource(R.string.rd_unsaved_count, changedCount),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (issue == null) Text(
                            stringResource(action.hint),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
                val actions: @Composable () -> Unit = {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = onDiscard, enabled = !busy) {
                            Text(stringResource(R.string.action_discard))
                        }
                        Button(
                            onClick = onSave,
                            enabled = !busy && issue == null,
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                            modifier = Modifier.pressScale(!busy && issue == null),
                        ) {
                            Icon(Icons.Rounded.Save, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(if (compact) R.string.edit_short_save else action.label))
                        }
                    }
                }
                if (compact) {
                    Column(Modifier.fillMaxWidth()) {
                        message()
                        Box(Modifier.align(Alignment.End)) { actions() }
                    }
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f).padding(end = 8.dp)) { message() }
                        actions()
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

