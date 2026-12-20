package com.credguard.app.ui

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import androidx.annotation.StringRes
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.credguard.app.R
import com.credguard.app.data.AppInfoResolver
import com.credguard.app.data.AutoAllowEntry
import com.credguard.app.data.CredGuardConfig
import com.credguard.app.data.CredGuardRepository
import com.credguard.app.data.DaemonStatus
import com.credguard.app.data.EventRecord
import com.credguard.app.data.InstalledAppItem
import com.credguard.app.data.MainTab
import com.credguard.app.data.PresetId
import com.credguard.app.data.ResolvedAppInfo
import com.credguard.app.data.RootShell
import com.credguard.app.data.applyPreset
import com.credguard.app.notify.NotificationHelper
import com.credguard.app.util.AppPreferences
import com.credguard.app.util.AppUiPreferences
import com.credguard.app.util.LocaleHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class EventFilter(@StringRes val labelRes: Int) {
    ALL(R.string.filter_all),
    CRITICAL(R.string.filter_critical),
    INFO(R.string.filter_info),
    SUPPRESSED(R.string.filter_suppressed),
}

enum class LogSourceTab(@StringRes val labelRes: Int) {
    EVENTS(R.string.log_tab_events),
    BY_APP(R.string.log_tab_by_app),
    DAEMON(R.string.log_tab_daemon),
}

enum class ExportFormat {
    FULL_ZIP,
    FILTERED_JSONL,
}

data class SnackbarNotice(
    val message: String,
    val actionLabel: String? = null,
    val undoUid: Int? = null,
)

data class CredGuardUiState(
    val selectedTab: MainTab = MainTab.OVERVIEW,
    val logSource: LogSourceTab = LogSourceTab.EVENTS,
    val appPrefs: AppUiPreferences = AppUiPreferences(),
    val showSplash: Boolean = true,
    val showSettings: Boolean = false,
    val showProjectAbout: Boolean = false,
    val showClearEventsDialog: Boolean = false,
    val showStopDaemonDialog: Boolean = false,
    val showExportSheet: Boolean = false,
    val rootGranted: Boolean? = null,
    val notificationsGranted: Boolean = true,
    val loading: Boolean = true,
    val refreshingLogs: Boolean = false,
    val busyMessage: String? = null,
    val status: DaemonStatus = DaemonStatus(),
    val savedConfig: CredGuardConfig = CredGuardConfig(),
    val draftConfig: CredGuardConfig = CredGuardConfig(),
    val autoAllowedEntries: List<AutoAllowEntry> = emptyList(),
    val rootPackageHints: Map<Int, String> = emptyMap(),
    val installedApps: List<InstalledAppItem> = emptyList(),
    val loadingInstalledApps: Boolean = false,
    val events: List<EventRecord> = emptyList(),
    val resolvedApps: Map<Int, ResolvedAppInfo> = emptyMap(),
    val daemonLog: String = "",
    val eventFilter: EventFilter = EventFilter.ALL,
    val hideSuppressed: Boolean = false,
    val searchQuery: String = "",
    val snackbar: SnackbarNotice? = null,
) {
    val isDirty: Boolean
        get() = savedConfig != draftConfig
}

class CredGuardViewModel(application: Application) : AndroidViewModel(application) {
    private val initialPrefs = AppPreferences.load(application)
    private val _uiState = MutableStateFlow(
        CredGuardUiState(
            appPrefs = initialPrefs,
            showSplash = initialPrefs.showSplashAnimation,
            hideSuppressed = initialPrefs.defaultHideSuppressed,
        ),
    )
    val uiState: StateFlow<CredGuardUiState> = _uiState.asStateFlow()
    private var hasCompletedInitialLoad = false

    init {
        NotificationHelper.ensureChannels(application)
        refreshNotificationPermission()
        refreshAll()
    }

    private fun localizedContext(): Context = LocaleHelper.wrapContext(getApplication())

    private fun str(@StringRes resId: Int, vararg args: Any): String =
        localizedContext().getString(resId, *args)

    fun dismissSplash() {
        _uiState.update { it.copy(showSplash = false) }
    }

    fun openSettings() {
        _uiState.update { it.copy(showSettings = true, showProjectAbout = false) }
    }

    fun closeSettings() {
        _uiState.update { it.copy(showSettings = false, showProjectAbout = false) }
    }

    fun openProjectAbout() {
        _uiState.update { it.copy(showSettings = true, showProjectAbout = true) }
    }

    fun closeProjectAbout() {
        _uiState.update { it.copy(showProjectAbout = false) }
    }

    fun onAppResumed() {
        refreshNotificationPermission()
        if (hasCompletedInitialLoad && _uiState.value.appPrefs.autoRefreshOnResume && _uiState.value.busyMessage == null) {
            refreshLogsOnly()
        }
    }

    private fun updateAppPrefs(transform: (AppUiPreferences) -> AppUiPreferences): AppUiPreferences {
        val next = transform(_uiState.value.appPrefs)
        AppPreferences.save(getApplication(), next)
        _uiState.update { it.copy(appPrefs = next) }
        return next
    }

    fun updateEventBufferSize(size: Int) {
        val safe = size.coerceIn(AppUiPreferences.MIN_EVENT_BUFFER_SIZE, AppUiPreferences.MAX_EVENT_BUFFER_SIZE)
        if (safe == _uiState.value.appPrefs.eventBufferSize) return
        updateAppPrefs { it.copy(eventBufferSize = safe) }
        refreshLogsOnly()
    }

    fun updateDaemonLogLines(lines: Int) {
        val safe = lines.coerceIn(AppUiPreferences.MIN_DAEMON_LOG_LINES, AppUiPreferences.MAX_DAEMON_LOG_LINES)
        if (safe == _uiState.value.appPrefs.daemonLogLines) return
        updateAppPrefs { it.copy(daemonLogLines = safe) }
        refreshLogsOnly()
    }

    fun updateDefaultHideSuppressed(enabled: Boolean) {
        updateAppPrefs { it.copy(defaultHideSuppressed = enabled) }
        _uiState.update { it.copy(hideSuppressed = enabled) }
    }

    fun updateReconcileHistoricalAllowlist(enabled: Boolean) {
        updateAppPrefs { it.copy(reconcileHistoricalAllowlist = enabled) }
        refreshLogsOnly()
    }

    fun updateShowSplashAnimation(enabled: Boolean) {
        updateAppPrefs { it.copy(showSplashAnimation = enabled) }
    }

    fun updateAutoRefreshOnResume(enabled: Boolean) {
        updateAppPrefs { it.copy(autoRefreshOnResume = enabled) }
    }

    fun setShowClearEventsDialog(show: Boolean) {
        _uiState.update { it.copy(showClearEventsDialog = show) }
    }

    fun setShowStopDaemonDialog(show: Boolean) {
        _uiState.update { it.copy(showStopDaemonDialog = show) }
    }

    fun setShowExportSheet(show: Boolean) {
        _uiState.update { it.copy(showExportSheet = show) }
    }

    fun selectTab(tab: MainTab) {
        _uiState.update { it.copy(selectedTab = tab) }
    }

    fun openLogsWithFilter(filter: EventFilter) {
        _uiState.update {
            it.copy(
                selectedTab = MainTab.LOGS,
                logSource = LogSourceTab.EVENTS,
                eventFilter = filter,
            )
        }
        refreshLogsOnly()
    }

    fun selectLogSource(source: LogSourceTab) {
        _uiState.update { it.copy(logSource = source) }
    }

    fun setEventFilter(filter: EventFilter) {
        _uiState.update { it.copy(eventFilter = filter) }
    }

    fun setHideSuppressed(hide: Boolean) {
        _uiState.update { it.copy(hideSuppressed = hide) }
    }

    fun setSearchQuery(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
    }

    fun consumeSnackbar() {
        _uiState.update { it.copy(snackbar = null) }
    }

    fun refreshNotificationPermission() {
        val granted = NotificationHelper.hasPostNotificationPermission(getApplication())
        _uiState.update { it.copy(notificationsGranted = granted) }
    }

    fun loadInstalledAppsIfNeeded() {
        if (_uiState.value.installedApps.isNotEmpty() || _uiState.value.loadingInstalledApps) return
        viewModelScope.launch {
            _uiState.update { it.copy(loadingInstalledApps = true) }
            val hints = _uiState.value.rootPackageHints.ifEmpty {
                runCatching { CredGuardRepository.fetchRootPackagesMap() }.getOrDefault(emptyMap())
            }
            val apps = runCatching { AppInfoResolver.listInstalledApps(localizedContext(), hints) }
                .getOrDefault(emptyList())
            _uiState.update { it.copy(installedApps = apps, loadingInstalledApps = false) }
        }
    }

    private fun reconcileHistoricalEvents(
        rawEvents: List<EventRecord>,
        autoAllowed: List<AutoAllowEntry>,
        cfg: CredGuardConfig,
        enabled: Boolean,
    ): List<EventRecord> {
        if (!enabled) return rawEvents
        val trustedMap = buildMap<Int, String> {
            for (entry in autoAllowed) {
                put(entry.appId % 100_000, entry.source)
            }
            for (uid in cfg.allowedEscalationUids) {
                putIfAbsent(uid % 100_000, "manual_whitelist")
            }
        }
        if (trustedMap.isEmpty()) return rawEvents
        return rawEvents.map { ev ->
            if (ev.suppressed) return@map ev
            if (isLegacyProtectedDaemonRestore(ev)) {
                return@map ev.copy(
                    severity = "info",
                    suppressed = true,
                    allowSource = "cred_restoration_policy",
                )
            }
            val oldUid = ev.oldUid ?: return@map ev
            val src = trustedMap[oldUid % 100_000] ?: return@map ev
            val isEsc = ev.event == "commit_creds_escalation" || ev.event == "uid_escalation"
            when {
                isEsc -> ev.copy(severity = "info", suppressed = true, allowSource = src)
                src in setOf("self_app", "root_manager", "dynamic_manager") && ev.severity != "critical" ->
                    ev.copy(suppressed = true, allowSource = src)
                else -> ev
            }
        }
    }

    private fun isLegacyProtectedDaemonRestore(ev: EventRecord): Boolean {
        if (ev.event != "uid_escalation" || ev.newUid != 0) return false
        val proc = ev.proc ?: return false
        if (proc.ppid != 1) return false
        val exe = proc.exe ?: return false
        if (exe.endsWith(" (deleted)")) return false
        val roPrefix = listOf("/system/bin/", "/vendor/bin/", "/odm/bin/", "/system_ext/bin/", "/apex/")
            .any { exe.startsWith(it) }
        if (!roPrefix) return false
        val ctx = proc.selinux ?: return false
        val blocked = listOf("_app:", "isolated_app", "ephemeral_app", "u:r:shell:", "u:r:su:", "u:r:magisk:", "u:r:ksu:")
        return ctx.startsWith("u:r:") && blocked.none { ctx.contains(it) }
    }

    private fun effectiveStatus(
        rawStatus: DaemonStatus,
        rawEvents: List<EventRecord>,
        reconciledEvents: List<EventRecord>,
        reconcileEnabled: Boolean,
    ): DaemonStatus {
        if (!reconcileEnabled) return rawStatus
        val rawCritInBuf = rawEvents.count { it.severity == "critical" && !it.suppressed }
        val recCritInBuf = reconciledEvents.count { it.severity == "critical" && !it.suppressed }
        val downgraded = (rawCritInBuf - recCritInBuf).coerceAtLeast(0)
        val adjustedCrit = if (rawStatus.totalEvents <= rawEvents.size) {
            recCritInBuf
        } else {
            (rawStatus.criticalEvents - downgraded).coerceAtLeast(recCritInBuf)
        }
        return rawStatus.copy(criticalEvents = adjustedCrit)
    }

    fun refreshAll(preserveDraftIfDirty: Boolean = true) {
        viewModelScope.launch {
            _uiState.update { it.copy(loading = true) }
            refreshNotificationPermission()
            val rootOk = RootShell.hasRoot()
            if (!rootOk) {
                hasCompletedInitialLoad = true
                _uiState.update {
                    it.copy(
                        rootGranted = false,
                        loading = false,
                        snackbar = SnackbarNotice(str(R.string.msg_no_root)),
                    )
                }
                return@launch
            }

            runCatching {
                val prefs = _uiState.value.appPrefs
                val rawStatus = CredGuardRepository.fetchStatus()
                val cfg = if (rawStatus.moduleInstalled) {
                    runCatching { CredGuardRepository.fetchConfig() }.getOrDefault(CredGuardConfig())
                } else {
                    CredGuardConfig()
                }
                val autoAllowed = if (rawStatus.moduleInstalled) {
                    runCatching { CredGuardRepository.fetchAutoAllowedEntries() }.getOrDefault(emptyList())
                } else {
                    emptyList()
                }
                val rootHints = buildMap {
                    putAll(runCatching { CredGuardRepository.fetchRootPackagesMap() }.getOrDefault(emptyMap()))
                    for (entry in autoAllowed) {
                        if (entry.packageName.isNotBlank()) put(entry.appId % 100_000, entry.packageName)
                    }
                }
                val rawEvents = CredGuardRepository.fetchEvents(limit = prefs.eventBufferSize)
                val events = reconcileHistoricalEvents(rawEvents, autoAllowed, cfg, prefs.reconcileHistoricalAllowlist)
                val status = effectiveStatus(rawStatus, rawEvents, events, prefs.reconcileHistoricalAllowlist)
                val allUids = buildSet {
                    events.mapNotNullTo(this) { it.oldUid }
                    addAll(cfg.allowedEscalationUids)
                    autoAllowed.mapTo(this) { it.appId }
                }
                val apps = AppInfoResolver.resolveAll(localizedContext(), allUids, rootHints)
                val daemonLog = CredGuardRepository.fetchDaemonLog(lines = prefs.daemonLogLines)
                RefreshBundle(status, cfg, autoAllowed, rootHints, events, apps, daemonLog)
            }.onSuccess { bundle ->
                hasCompletedInitialLoad = true
                _uiState.update { prev ->
                    val nextDraft = if (preserveDraftIfDirty && prev.isDirty) prev.draftConfig else bundle.cfg
                    prev.copy(
                        rootGranted = true,
                        loading = false,
                        status = bundle.status,
                        savedConfig = bundle.cfg,
                        draftConfig = nextDraft,
                        autoAllowedEntries = bundle.autoAllowed,
                        rootPackageHints = bundle.rootHints,
                        events = bundle.events,
                        resolvedApps = prev.resolvedApps + bundle.apps,
                        daemonLog = bundle.daemonLog,
                    )
                }
            }.onFailure { err ->
                hasCompletedInitialLoad = true
                _uiState.update {
                    it.copy(
                        rootGranted = true,
                        loading = false,
                        snackbar = SnackbarNotice(str(R.string.msg_refresh_failed, err.message ?: err.toString())),
                    )
                }
            }
        }
    }

    fun refreshLogsOnly() {
        viewModelScope.launch {
            _uiState.update { it.copy(refreshingLogs = true) }
            runCatching {
                val state = _uiState.value
                val prefs = state.appPrefs
                val rawStatus = CredGuardRepository.fetchStatus()
                val rawEvents = CredGuardRepository.fetchEvents(limit = prefs.eventBufferSize)
                val events = reconcileHistoricalEvents(
                    rawEvents,
                    state.autoAllowedEntries,
                    state.savedConfig,
                    prefs.reconcileHistoricalAllowlist,
                )
                val status = effectiveStatus(rawStatus, rawEvents, events, prefs.reconcileHistoricalAllowlist)
                val apps = AppInfoResolver.resolveAll(
                    localizedContext(),
                    events.mapNotNull { it.oldUid },
                    state.rootPackageHints,
                )
                val daemonLog = CredGuardRepository.fetchDaemonLog(lines = prefs.daemonLogLines)
                RefreshBundle(
                    status = status,
                    cfg = state.savedConfig,
                    autoAllowed = state.autoAllowedEntries,
                    rootHints = state.rootPackageHints,
                    events = events,
                    apps = apps,
                    daemonLog = daemonLog,
                )
            }.onSuccess { bundle ->
                _uiState.update { prev ->
                    prev.copy(
                        refreshingLogs = false,
                        status = bundle.status,
                        events = bundle.events,
                        resolvedApps = prev.resolvedApps + bundle.apps,
                        daemonLog = bundle.daemonLog,
                    )
                }
            }.onFailure { err ->
                _uiState.update { it.copy(refreshingLogs = false) }
                showSnackbar(str(R.string.msg_logs_refresh_failed, err.message ?: err.toString()))
            }
        }
    }

    fun pruneAllowlistedHistory() {
        val state = _uiState.value
        val allowedAppIds = buildSet {
            state.autoAllowedEntries.mapTo(this) { it.appId % 100_000 }
            state.savedConfig.allowedEscalationUids.mapTo(this) { it % 100_000 }
        }
        runBusy(str(R.string.msg_pruning_history)) {
            val pruned = CredGuardRepository.pruneAllowlistedHistory(allowedAppIds)
            val prefs = _uiState.value.appPrefs
            val rawStatus = CredGuardRepository.fetchStatus()
            val rawEvents = CredGuardRepository.fetchEvents(limit = prefs.eventBufferSize)
            val events = reconcileHistoricalEvents(
                rawEvents,
                state.autoAllowedEntries,
                state.savedConfig,
                prefs.reconcileHistoricalAllowlist,
            )
            val status = effectiveStatus(rawStatus, rawEvents, events, prefs.reconcileHistoricalAllowlist)
            _uiState.update { prev ->
                prev.copy(
                    status = status,
                    events = events,
                    snackbar = SnackbarNotice(str(R.string.msg_history_pruned, pruned)),
                )
            }
        }
    }

    fun updateDraft(transform: (CredGuardConfig) -> CredGuardConfig) {
        _uiState.update { state ->
            state.copy(draftConfig = transform(state.draftConfig))
        }
    }

    fun applyPreset(preset: PresetId) {
        updateDraft { applyPreset(it, preset) }
    }

    fun discardDraft() {
        _uiState.update { it.copy(draftConfig = it.savedConfig) }
        showSnackbar(str(R.string.msg_draft_discarded))
    }

    fun saveDraft() {
        val draft = _uiState.value.draftConfig
        runBusy(str(R.string.msg_saving_config)) {
            val prefs = _uiState.value.appPrefs
            CredGuardRepository.saveConfigAndReload(draft)
            val saved = CredGuardRepository.fetchConfig()
            val rawStatus = CredGuardRepository.fetchStatus()
            val autoAllowed = runCatching { CredGuardRepository.fetchAutoAllowedEntries() }.getOrDefault(emptyList())
            val rawEvents = CredGuardRepository.fetchEvents(limit = prefs.eventBufferSize)
            val events = reconcileHistoricalEvents(rawEvents, autoAllowed, saved, prefs.reconcileHistoricalAllowlist)
            val status = effectiveStatus(rawStatus, rawEvents, events, prefs.reconcileHistoricalAllowlist)
            val daemonLog = CredGuardRepository.fetchDaemonLog(lines = prefs.daemonLogLines)
            val apps = AppInfoResolver.resolveAll(
                localizedContext(),
                saved.allowedEscalationUids + autoAllowed.map { it.appId },
                _uiState.value.rootPackageHints,
            )
            _uiState.update { prev ->
                prev.copy(
                    savedConfig = saved,
                    draftConfig = saved,
                    status = status,
                    autoAllowedEntries = autoAllowed,
                    events = events,
                    resolvedApps = prev.resolvedApps + apps,
                    daemonLog = daemonLog,
                    snackbar = SnackbarNotice(str(R.string.msg_config_saved)),
                )
            }
        }
    }

    fun syncLanguageToConfig(daemonLang: String) {
        val prev = _uiState.value
        if (prev.rootGranted != true || !prev.status.moduleInstalled) return
        if (prev.savedConfig.language == daemonLang) return
        viewModelScope.launch {
            runCatching {
                val updated = prev.savedConfig.copy(language = daemonLang)
                CredGuardRepository.saveConfigAndReload(updated)
                val saved = CredGuardRepository.fetchConfig()
                _uiState.update { s ->
                    s.copy(
                        savedConfig = saved,
                        draftConfig = if (s.isDirty) s.draftConfig.copy(language = daemonLang) else saved,
                    )
                }
            }
        }
    }

    fun allowUidImmediately(uid: Int) {
        val state = _uiState.value
        if (uid in state.savedConfig.allowedEscalationUids) {
            showSnackbar(str(R.string.msg_uid_already_allowed, uid))
            return
        }
        val label = state.resolvedApps[uid]?.label ?: "UID $uid"
        runBusy(str(R.string.msg_allowing_uid, uid)) {
            val nextSaved = state.savedConfig.copy(
                allowedEscalationUids = (state.savedConfig.allowedEscalationUids + uid).distinct(),
            )
            val prefs = _uiState.value.appPrefs
            CredGuardRepository.saveConfigAndReload(nextSaved)
            val saved = CredGuardRepository.fetchConfig()
            val rawStatus = CredGuardRepository.fetchStatus()
            val rawEvents = CredGuardRepository.fetchEvents(limit = prefs.eventBufferSize)
            val events = reconcileHistoricalEvents(
                rawEvents,
                state.autoAllowedEntries,
                saved,
                prefs.reconcileHistoricalAllowlist,
            )
            val status = effectiveStatus(rawStatus, rawEvents, events, prefs.reconcileHistoricalAllowlist)
            val daemonLog = CredGuardRepository.fetchDaemonLog(lines = prefs.daemonLogLines)
            _uiState.update { prev ->
                prev.copy(
                    savedConfig = saved,
                    draftConfig = if (prev.isDirty) {
                        prev.draftConfig.copy(
                            allowedEscalationUids = (prev.draftConfig.allowedEscalationUids + uid).distinct(),
                        )
                    } else {
                        saved
                    },
                    status = status,
                    events = events,
                    daemonLog = daemonLog,
                    snackbar = SnackbarNotice(
                        message = str(R.string.msg_uid_allowed_now, label, uid),
                        actionLabel = str(R.string.action_undo),
                        undoUid = uid,
                    ),
                )
            }
        }
    }

    fun revertAllowedUid(uid: Int) {
        val state = _uiState.value
        runBusy(str(R.string.msg_saving_config)) {
            val prefs = _uiState.value.appPrefs
            val nextSaved = state.savedConfig.copy(
                allowedEscalationUids = state.savedConfig.allowedEscalationUids - uid,
            )
            CredGuardRepository.saveConfigAndReload(nextSaved)
            val saved = CredGuardRepository.fetchConfig()
            val rawStatus = CredGuardRepository.fetchStatus()
            val rawEvents = CredGuardRepository.fetchEvents(limit = prefs.eventBufferSize)
            val events = reconcileHistoricalEvents(
                rawEvents,
                state.autoAllowedEntries,
                saved,
                prefs.reconcileHistoricalAllowlist,
            )
            val status = effectiveStatus(rawStatus, rawEvents, events, prefs.reconcileHistoricalAllowlist)
            _uiState.update { prev ->
                prev.copy(
                    savedConfig = saved,
                    draftConfig = if (prev.isDirty) {
                        prev.draftConfig.copy(
                            allowedEscalationUids = prev.draftConfig.allowedEscalationUids - uid,
                        )
                    } else {
                        saved
                    },
                    status = status,
                    events = events,
                    snackbar = SnackbarNotice(str(R.string.msg_uid_allow_reverted, uid)),
                )
            }
        }
    }

    fun startOrRestartDaemon() {
        runBusy(str(R.string.msg_starting_daemon)) {
            CredGuardRepository.startOrRestartDaemon()
            val status = CredGuardRepository.fetchStatus()
            val daemonLog = CredGuardRepository.fetchDaemonLog(lines = _uiState.value.appPrefs.daemonLogLines)
            _uiState.update {
                it.copy(
                    status = status,
                    daemonLog = daemonLog,
                    snackbar = SnackbarNotice(
                        if (status.running) {
                            str(R.string.msg_daemon_started, status.pid ?: 0)
                        } else {
                            str(R.string.msg_daemon_not_detected)
                        },
                    ),
                )
            }
        }
    }

    fun stopDaemon() {
        _uiState.update { it.copy(showStopDaemonDialog = false) }
        runBusy(str(R.string.msg_stopping_daemon)) {
            CredGuardRepository.stopDaemon()
            val status = CredGuardRepository.fetchStatus()
            val daemonLog = CredGuardRepository.fetchDaemonLog(lines = _uiState.value.appPrefs.daemonLogLines)
            _uiState.update {
                it.copy(
                    status = status,
                    daemonLog = daemonLog,
                    snackbar = SnackbarNotice(str(R.string.msg_daemon_stopped)),
                )
            }
        }
    }

    fun sendTestNotification() {
        val state = _uiState.value
        runBusy(str(R.string.msg_testing_notify)) {
            if (state.isDirty) {
                CredGuardRepository.saveConfigAndReload(state.draftConfig)
                val saved = CredGuardRepository.fetchConfig()
                val status = CredGuardRepository.fetchStatus()
                _uiState.update { it.copy(savedConfig = saved, draftConfig = saved, status = status) }
            }
            val detail = CredGuardRepository.sendTestNotification()
            showSnackbar(str(R.string.msg_test_notify_result, detail))
        }
    }

    fun resetBaseline() {
        runBusy(str(R.string.msg_rebuilding_baseline)) {
            CredGuardRepository.resetBaseline()
            val status = CredGuardRepository.fetchStatus()
            val daemonLog = CredGuardRepository.fetchDaemonLog(lines = _uiState.value.appPrefs.daemonLogLines)
            _uiState.update {
                it.copy(
                    status = status,
                    daemonLog = daemonLog,
                    snackbar = SnackbarNotice(str(R.string.msg_baseline_rebuilt, status.baselineCount)),
                )
            }
        }
    }

    fun optimizeWakeWhitelist() {
        val pkg = _uiState.value.savedConfig.notifyAppPackage.ifBlank { "com.credguard.app" }
        runBusy(str(R.string.msg_optimizing_wake)) {
            CredGuardRepository.optimizeWakeWhitelist(pkg)
            val status = CredGuardRepository.fetchStatus()
            _uiState.update {
                it.copy(
                    status = status,
                    snackbar = SnackbarNotice(
                        if (status.batteryWhitelisted) {
                            str(R.string.msg_wake_whitelisted)
                        } else {
                            str(R.string.msg_wake_appops_applied)
                        },
                    ),
                )
            }
        }
    }

    fun toggleHardening(enable: Boolean) {
        runBusy(str(if (enable) R.string.msg_enabling_hardening else R.string.msg_disabling_hardening)) {
            CredGuardRepository.toggleHardening(enable)
            val status = CredGuardRepository.fetchStatus()
            _uiState.update {
                it.copy(
                    status = status,
                    snackbar = SnackbarNotice(
                        str(if (enable) R.string.msg_hardening_enabled else R.string.msg_hardening_disabled),
                    ),
                )
            }
        }
    }

    fun clearEvents() {
        _uiState.update { it.copy(showClearEventsDialog = false) }
        runBusy(str(R.string.msg_clearing_events)) {
            CredGuardRepository.clearEvents()
            val status = CredGuardRepository.fetchStatus()
            _uiState.update {
                it.copy(
                    status = status,
                    events = emptyList(),
                    snackbar = SnackbarNotice(str(R.string.msg_events_cleared)),
                )
            }
        }
    }

    fun filteredEventsForCurrentState(): List<EventRecord> {
        val state = _uiState.value
        val q = state.searchQuery.trim().lowercase(Locale.getDefault())
        return state.events.filter { ev ->
            if (state.hideSuppressed && ev.suppressed) return@filter false
            when (state.eventFilter) {
                EventFilter.ALL -> {}
                EventFilter.CRITICAL -> if (ev.severity != "critical") return@filter false
                EventFilter.INFO -> if (ev.severity != "info" || ev.suppressed) return@filter false
                EventFilter.SUPPRESSED -> if (!ev.suppressed) return@filter false
            }
            if (q.isEmpty()) return@filter true
            val app = ev.oldUid?.let { state.resolvedApps[it] ?: AppInfoResolver.getCachedInfo(it) }
            ev.rawJson.lowercase(Locale.getDefault()).contains(q) ||
                app?.label?.lowercase(Locale.getDefault())?.contains(q) == true ||
                app?.packageName?.lowercase(Locale.getDefault())?.contains(q) == true
        }
    }

    fun suggestedExportFileName(format: ExportFormat): String {
        val ts = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        return when (format) {
            ExportFormat.FULL_ZIP -> "credguard-diag-$ts.zip"
            ExportFormat.FILTERED_JSONL -> "credguard-events-$ts.jsonl"
        }
    }

    fun exportToUri(uri: Uri, format: ExportFormat) {
        val state = _uiState.value
        val filtered = filteredEventsForCurrentState()
        _uiState.update { it.copy(showExportSheet = false) }
        runBusy(str(R.string.msg_exporting_logs)) {
            val ctx = localizedContext()
            val bytesWritten = withContext(Dispatchers.IO) {
                when (format) {
                    ExportFormat.FULL_ZIP -> {
                        val tmp = File(ctx.cacheDir, "exports/tmp_export.zip")
                        val size = CredGuardRepository.buildDiagnosticZip(
                            context = ctx,
                            targetFile = tmp,
                            status = state.status,
                            config = state.savedConfig,
                            autoAllowed = state.autoAllowedEntries,
                        )
                        ctx.contentResolver.openOutputStream(uri)?.use { os ->
                            tmp.inputStream().use { it.copyTo(os) }
                            os.flush()
                        } ?: error("Unable to open destination URI")
                        tmp.delete()
                        size
                    }
                    ExportFormat.FILTERED_JSONL -> {
                        ctx.contentResolver.openOutputStream(uri)?.use { os ->
                            CredGuardRepository.writeFilteredEventsJsonl(filtered, os)
                        } ?: error("Unable to open destination URI")
                    }
                }
            }
            showSnackbar(str(R.string.msg_export_saved, formatByteSize(bytesWritten)))
        }
    }

    fun prepareShareFile(format: ExportFormat, onReady: (File, String) -> Unit) {
        val state = _uiState.value
        val filtered = filteredEventsForCurrentState()
        _uiState.update { it.copy(showExportSheet = false) }
        runBusy(str(R.string.msg_exporting_logs)) {
            val ctx = localizedContext()
            val fileName = suggestedExportFileName(format)
            val exportDir = File(ctx.cacheDir, "exports").apply { mkdirs() }
            // Keep cache tidy by deleting stale exports older than 1 hour
            exportDir.listFiles()?.forEach { old ->
                if (System.currentTimeMillis() - old.lastModified() > 3_600_000L) {
                    old.delete()
                }
            }
            val outFile = File(exportDir, fileName)
            val mimeType = when (format) {
                ExportFormat.FULL_ZIP -> {
                    CredGuardRepository.buildDiagnosticZip(
                        context = ctx,
                        targetFile = outFile,
                        status = state.status,
                        config = state.savedConfig,
                        autoAllowed = state.autoAllowedEntries,
                    )
                    "application/zip"
                }
                ExportFormat.FILTERED_JSONL -> {
                    withContext(Dispatchers.IO) {
                        outFile.outputStream().use { os ->
                            CredGuardRepository.writeFilteredEventsJsonl(filtered, os)
                        }
                    }
                    "application/x-ndjson"
                }
            }
            onReady(outFile, mimeType)
        }
    }

    fun copyToClipboard(label: String, text: String) {
        val cm = getApplication<Application>().getSystemService(ClipboardManager::class.java)
        cm?.setPrimaryClip(ClipData.newPlainText(label, text))
        showSnackbar(str(R.string.msg_copied))
    }

    fun showSnackbar(msg: String) {
        _uiState.update { it.copy(snackbar = SnackbarNotice(msg)) }
    }

    private fun formatByteSize(bytes: Long): String = when {
        bytes >= 1024L * 1024L -> String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0))
        bytes >= 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
        else -> "$bytes B"
    }

    private fun runBusy(message: String, block: suspend () -> Unit) {
        viewModelScope.launch {
            _uiState.update { it.copy(busyMessage = message) }
            runCatching { block() }
                .onFailure { err ->
                    showSnackbar(err.message ?: str(R.string.msg_operation_failed))
                }
            _uiState.update { it.copy(busyMessage = null) }
        }
    }

    private data class RefreshBundle(
        val status: DaemonStatus,
        val cfg: CredGuardConfig,
        val autoAllowed: List<AutoAllowEntry>,
        val rootHints: Map<Int, String>,
        val events: List<EventRecord>,
        val apps: Map<Int, ResolvedAppInfo>,
        val daemonLog: String,
    )
}
