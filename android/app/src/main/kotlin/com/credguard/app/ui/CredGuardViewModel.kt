package com.credguard.app.ui

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.os.PersistableBundle
import androidx.annotation.StringRes
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.credguard.app.R
import com.credguard.app.data.AppInfoResolver
import com.credguard.app.data.AutoAllowEntry
import com.credguard.app.data.CredGuardConfig
import com.credguard.app.data.CredGuardRepository
import com.credguard.app.data.DaemonStatus
import com.credguard.app.data.EventRecord
import com.credguard.app.data.GRANULARITY_PRESETS
import com.credguard.app.data.InstalledAppItem
import com.credguard.app.data.MainTab
import com.credguard.app.data.PresetId
import com.credguard.app.data.ResolvedAppInfo
import com.credguard.app.data.RootCheck
import com.credguard.app.data.RootShell
import com.credguard.app.data.applyPreset
import com.credguard.app.data.changedKeyCount
import com.credguard.app.notify.NotificationHelper
import com.credguard.app.util.AppPreferences
import com.credguard.app.util.AppUiPreferences
import com.credguard.app.util.LocaleHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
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

/**
 * One-shot snackbar message. Delivered through a buffered [Channel] so consecutive messages are
 * queued instead of overwriting each other (the old single-slot state could drop an "Undo").
 */
data class SnackbarNotice(
    val message: String,
    val actionLabel: String? = null,
    val onAction: (() -> Unit)? = null,
    val isError: Boolean = false,
)

/** Pending confirmation for irreversible / security-sensitive actions. */
sealed interface ConfirmRequest {
    data object StopDaemon : ConfirmRequest
    data class ClearEvents(val total: Int, val critical: Int) : ConfirmRequest
    data class ResetBaseline(val tamperedPaths: List<String>) : ConfirmRequest
    data class PruneHistory(val estimated: Int) : ConfirmRequest
    data class AllowUid(
        val uid: Int,
        val label: String,
        val packageName: String?,
        val escalationCount: Int,
    ) : ConfirmRequest
    data class LeaveUnsaved(val changedCount: Int) : ConfirmRequest
}

data class ValidationIssue(@StringRes val messageRes: Int, val args: List<Any> = emptyList())

/** Cross-field validation that the per-field inputs cannot express. */
fun CredGuardConfig.validate(): List<ValidationIssue> = buildList {
    if (uidMin > uidMax) {
        add(ValidationIssue(R.string.rd_err_uid_range, listOf(uidMin, uidMax)))
    }
    // Only real filesystem lists are checked: suspicious_exec_prefixes legitimately contains
    // non-path prefixes such as "memfd:".
    (integrityFiles + allowedEscalationExes)
        .firstOrNull { !it.startsWith("/") }
        ?.let { add(ValidationIssue(R.string.rd_err_path_absolute, listOf(it))) }
}

data class CredGuardUiState(
    val selectedTab: MainTab = MainTab.OVERVIEW,
    val logSource: LogSourceTab = LogSourceTab.EVENTS,
    val appPrefs: AppUiPreferences = AppUiPreferences(),
    val showSplash: Boolean = true,
    val showSettings: Boolean = false,
    val showProjectAbout: Boolean = false,
    val confirm: ConfirmRequest? = null,
    val showTestNotifyChoice: Boolean = false,
    val showExportSheet: Boolean = false,
    val rootGranted: Boolean? = null,
    val rootCheck: RootCheck? = null,
    val rootChecking: Boolean = false,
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
    /** Event to scroll to + expand on the Logs tab (from a notification or the Overview). */
    val focusEventKey: String? = null,
) {
    val isDirty: Boolean
        get() = savedConfig != draftConfig

    val dirtyCount: Int by lazy {
        if (isDirty) draftConfig.changedKeyCount(savedConfig).coerceAtLeast(1) else 0
    }

    val validationIssues: List<ValidationIssue> by lazy { draftConfig.validate() }
}

class CredGuardViewModel(
    application: Application,
    private val savedState: SavedStateHandle,
) : AndroidViewModel(application) {
    private val initialPrefs = AppPreferences.load(application)
    private val restoredDraft: CredGuardConfig? = savedState.get<String>(KEY_DRAFT)?.let { raw ->
        runCatching { CredGuardConfig.fromJson(JSONObject(raw)) }.getOrNull()
    }
    private val _uiState = MutableStateFlow(
        CredGuardUiState(
            selectedTab = savedState.get<String>(KEY_TAB)
                ?.let { name -> MainTab.entries.firstOrNull { it.name == name } }
                ?: MainTab.OVERVIEW,
            appPrefs = initialPrefs,
            showSplash = initialPrefs.showSplashAnimation,
            hideSuppressed = initialPrefs.defaultHideSuppressed,
            draftConfig = restoredDraft ?: CredGuardConfig(),
        ),
    )
    val uiState: StateFlow<CredGuardUiState> = _uiState.asStateFlow()

    private val _snackbars = Channel<SnackbarNotice>(Channel.BUFFERED)
    val snackbars: Flow<SnackbarNotice> = _snackbars.receiveAsFlow()

    private var hasCompletedInitialLoad = false
    private var pendingRestoreNotice = restoredDraft != null

    init {
        NotificationHelper.ensureChannels(application)
        refreshNotificationPermission()
        // Persist the unsaved draft (and current tab) so process death never loses user edits.
        viewModelScope.launch {
            _uiState
                .map { if (it.isDirty && hasCompletedInitialLoad) it.draftConfig else null }
                .distinctUntilChanged()
                .collect { draft ->
                    if (draft != null) {
                        savedState[KEY_DRAFT] = draft.toJson().toString()
                    } else if (hasCompletedInitialLoad) {
                        savedState.remove<String>(KEY_DRAFT)
                    }
                }
        }
        viewModelScope.launch {
            _uiState.map { it.selectedTab }.distinctUntilChanged().collect { savedState[KEY_TAB] = it.name }
        }
        refreshAll()
    }

    private fun localizedContext(): Context = LocaleHelper.wrapContext(getApplication())

    private fun str(@StringRes resId: Int, vararg args: Any): String =
        localizedContext().getString(resId, *args)

    // ---------------------------------------------------------------------------------------
    // Snackbars
    // ---------------------------------------------------------------------------------------

    fun showSnackbar(
        msg: String,
        actionLabel: String? = null,
        onAction: (() -> Unit)? = null,
        isError: Boolean = false,
    ) {
        _snackbars.trySend(SnackbarNotice(msg, actionLabel, onAction, isError))
    }

    private fun humanizeError(err: Throwable): String {
        val raw = err.message.orEmpty().trim()
        return when {
            raw.contains("timed out", ignoreCase = true) -> str(R.string.rd_err_timeout)
            raw.contains("su binary not available", ignoreCase = true) ||
                raw.contains("root execution denied", ignoreCase = true) -> str(R.string.rd_err_root)
            raw.isBlank() -> str(R.string.msg_operation_failed)
            else -> raw.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty().take(180)
        }
    }

    private fun showError(err: Throwable, retry: (() -> Unit)?) {
        val raw = err.message ?: err.toString()
        if (retry != null) {
            showSnackbar(humanizeError(err), str(R.string.rd_action_retry), retry, isError = true)
        } else {
            showSnackbar(
                humanizeError(err),
                str(R.string.rd_action_copy_details),
                { copyToClipboard("CredGuard Error", raw) },
                isError = true,
            )
        }
    }

    // ---------------------------------------------------------------------------------------
    // Navigation / overlays
    // ---------------------------------------------------------------------------------------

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

    fun selectTab(tab: MainTab) {
        _uiState.update { it.copy(selectedTab = tab) }
    }

    fun setShowExportSheet(show: Boolean) {
        _uiState.update { it.copy(showExportSheet = show) }
    }

    fun onAppResumed() {
        refreshNotificationPermission()
        val s = _uiState.value
        if (hasCompletedInitialLoad && s.rootGranted == true && s.appPrefs.autoRefreshOnResume && s.busyMessage == null) {
            refreshLogsOnly()
        }
    }

    // ---------------------------------------------------------------------------------------
    // Event focus (notification deep link / overview shortcut)
    // ---------------------------------------------------------------------------------------

    /** Switch to the Logs tab, clear filters that could hide the target, and focus [key]. */
    fun focusEvent(key: String) {
        _uiState.update {
            it.copy(
                selectedTab = MainTab.LOGS,
                logSource = LogSourceTab.EVENTS,
                eventFilter = EventFilter.ALL,
                hideSuppressed = false,
                searchQuery = "",
                focusEventKey = key,
                showSettings = false,
                showProjectAbout = false,
            )
        }
    }

    fun openFromNotification(eventId: String?) {
        if (eventId.isNullOrBlank()) {
            _uiState.update {
                it.copy(selectedTab = MainTab.LOGS, showSettings = false, showProjectAbout = false)
            }
        } else {
            focusEvent(eventId)
        }
        refreshLogsOnly()
    }

    fun onFocusEventHandled(found: Boolean) {
        _uiState.update { it.copy(focusEventKey = null) }
        if (!found) showSnackbar(str(R.string.rd_msg_event_not_found))
    }

    // ---------------------------------------------------------------------------------------
    // App-side preferences
    // ---------------------------------------------------------------------------------------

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

    // ---------------------------------------------------------------------------------------
    // Log filters
    // ---------------------------------------------------------------------------------------

    fun openLogsWithFilter(filter: EventFilter) {
        _uiState.update {
            it.copy(
                selectedTab = MainTab.LOGS,
                logSource = LogSourceTab.EVENTS,
                eventFilter = filter,
                hideSuppressed = if (filter == EventFilter.SUPPRESSED) false else it.hideSuppressed,
            )
        }
        refreshLogsOnly()
    }

    fun selectLogSource(source: LogSourceTab) {
        _uiState.update { it.copy(logSource = source) }
    }

    fun setEventFilter(filter: EventFilter) {
        // "已放行" and "隐藏已放行" contradict each other; selecting the former lifts the latter.
        _uiState.update {
            it.copy(
                eventFilter = filter,
                hideSuppressed = if (filter == EventFilter.SUPPRESSED) false else it.hideSuppressed,
            )
        }
    }

    fun setHideSuppressed(hide: Boolean) {
        _uiState.update {
            it.copy(
                hideSuppressed = hide,
                eventFilter = if (hide && it.eventFilter == EventFilter.SUPPRESSED) EventFilter.ALL else it.eventFilter,
            )
        }
    }

    fun setSearchQuery(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
    }

    fun clearLogFilters() {
        _uiState.update { it.copy(eventFilter = EventFilter.ALL, hideSuppressed = false, searchQuery = "") }
    }

    /** "查看全部" from the By-App timeline: jump to the flat list filtered to that app. */
    fun showAllEventsForApp(uid: Int, packageName: String?) {
        _uiState.update {
            it.copy(
                logSource = LogSourceTab.EVENTS,
                eventFilter = EventFilter.ALL,
                searchQuery = packageName ?: "\"old_uid\": $uid",
            )
        }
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

    // ---------------------------------------------------------------------------------------
    // History reconciliation (unchanged logic)
    // ---------------------------------------------------------------------------------------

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
            when {
                ev.isEscalation -> ev.copy(severity = "info", suppressed = true, allowSource = src)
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

    // ---------------------------------------------------------------------------------------
    // Refresh
    // ---------------------------------------------------------------------------------------

    fun refreshAll(preserveDraftIfDirty: Boolean = true) {
        viewModelScope.launch {
            val firstCheck = _uiState.value.rootGranted != true
            _uiState.update { it.copy(loading = true) }
            refreshNotificationPermission()

            // Only surface the "waiting for root grant" banner if the probe is actually slow,
            // so an already-granted device doesn't flash it for a few milliseconds.
            val waitingBanner = if (firstCheck) {
                launch {
                    delay(800)
                    _uiState.update { it.copy(rootChecking = true) }
                }
            } else {
                null
            }
            val rootResult = RootShell.checkRoot(
                timeoutMs = if (firstCheck) RootShell.FIRST_GRANT_TIMEOUT_MS else 6_000L,
            )
            waitingBanner?.cancel()

            if (rootResult != RootCheck.GRANTED) {
                hasCompletedInitialLoad = true
                _uiState.update {
                    it.copy(rootGranted = false, rootCheck = rootResult, rootChecking = false, loading = false)
                }
                showSnackbar(
                    str(
                        when (rootResult) {
                            RootCheck.TIMEOUT -> R.string.rd_root_timeout_body
                            RootCheck.UNAVAILABLE -> R.string.rd_root_unavailable_body
                            else -> R.string.msg_no_root
                        },
                    ),
                    str(R.string.rd_action_retry),
                    { refreshAll() },
                    isError = true,
                )
                return@launch
            }
            _uiState.update { it.copy(rootGranted = true, rootCheck = RootCheck.GRANTED, rootChecking = false) }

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
                if (pendingRestoreNotice) {
                    pendingRestoreNotice = false
                    if (_uiState.value.isDirty) {
                        showSnackbar(
                            str(R.string.rd_msg_draft_restored, _uiState.value.dirtyCount),
                            str(R.string.action_discard),
                            { discardDraft() },
                        )
                    }
                }
            }.onFailure { err ->
                hasCompletedInitialLoad = true
                _uiState.update { it.copy(loading = false) }
                showSnackbar(
                    str(R.string.msg_refresh_failed, humanizeError(err)),
                    str(R.string.rd_action_retry),
                    { refreshAll() },
                    isError = true,
                )
            }
        }
    }

    fun refreshLogsOnly() {
        // Flip the flag synchronously so observers (e.g. event focus) never see a stale
        // "not refreshing" frame between the request and the coroutine start.
        _uiState.update { it.copy(refreshingLogs = true) }
        viewModelScope.launch {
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
                Triple(status, events, apps) to daemonLog
            }.onSuccess { (triple, daemonLog) ->
                val (status, events, apps) = triple
                _uiState.update { prev ->
                    prev.copy(
                        refreshingLogs = false,
                        status = status,
                        events = events,
                        resolvedApps = prev.resolvedApps + apps,
                        daemonLog = daemonLog,
                    )
                }
            }.onFailure { err ->
                _uiState.update { it.copy(refreshingLogs = false) }
                showSnackbar(
                    str(R.string.msg_logs_refresh_failed, humanizeError(err)),
                    str(R.string.rd_action_retry),
                    { refreshLogsOnly() },
                    isError = true,
                )
            }
        }
    }

    // ---------------------------------------------------------------------------------------
    // Draft editing
    // ---------------------------------------------------------------------------------------

    fun updateDraft(transform: (CredGuardConfig) -> CredGuardConfig) {
        _uiState.update { state -> state.copy(draftConfig = transform(state.draftConfig)) }
    }

    /**
     * Applies [apply] to the draft and offers an "Undo" that runs [revert] on whatever the draft
     * looks like at undo time (so later, unrelated edits are not thrown away).
     */
    fun updateDraftWithUndo(
        message: String,
        apply: (CredGuardConfig) -> CredGuardConfig,
        revert: (CredGuardConfig) -> CredGuardConfig,
    ) {
        updateDraft(apply)
        showSnackbar(message, str(R.string.action_undo), { updateDraft(revert) })
    }

    fun applyPreset(preset: PresetId) {
        val before = _uiState.value.draftConfig
        val after = applyPreset(before, preset)
        if (after == before) return
        val changed = after.changedKeyCount(before)
        _uiState.update { it.copy(draftConfig = after) }
        val label = GRANULARITY_PRESETS.firstOrNull { it.id == preset }?.let { str(it.labelRes) } ?: preset.name
        showSnackbar(
            str(R.string.rd_msg_preset_applied, label, changed),
            str(R.string.action_undo),
            { _uiState.update { it.copy(draftConfig = before) } },
        )
    }

    fun discardDraft() {
        _uiState.update { it.copy(draftConfig = it.savedConfig) }
        showSnackbar(str(R.string.msg_draft_discarded))
    }

    fun saveDraft() {
        val state = _uiState.value
        val issue = state.validationIssues.firstOrNull()
        if (issue != null) {
            showSnackbar(str(issue.messageRes, *issue.args.toTypedArray()), isError = true)
            return
        }
        val draft = state.draftConfig
        runBusy(str(R.string.msg_saving_config), retry = { saveDraft() }) {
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
                )
            }
            showSnackbar(str(R.string.msg_config_saved))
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
            }.onSuccess {
                showSnackbar(str(R.string.rd_msg_language_synced))
            }.onFailure { err ->
                showSnackbar(str(R.string.rd_msg_language_sync_failed, humanizeError(err)), isError = true)
            }
        }
    }

    // ---------------------------------------------------------------------------------------
    // Confirmation-gated actions
    // ---------------------------------------------------------------------------------------

    fun dismissConfirm() {
        _uiState.update { it.copy(confirm = null) }
    }

    fun requestStopDaemon() {
        _uiState.update { it.copy(confirm = ConfirmRequest.StopDaemon) }
    }

    fun requestClearEvents() {
        val s = _uiState.value
        val total = maxOf(s.status.totalEvents, s.events.size)
        val critical = maxOf(s.status.criticalEvents, s.events.count { it.severity == "critical" && !it.suppressed })
        _uiState.update { it.copy(confirm = ConfirmRequest.ClearEvents(total, critical)) }
    }

    fun requestResetBaseline() {
        val tampered = _uiState.value.events
            .filter { it.event == "file_integrity_mismatch" && !it.suppressed }
            .mapNotNull { it.integrity?.path }
            .distinct()
        _uiState.update { it.copy(confirm = ConfirmRequest.ResetBaseline(tampered)) }
    }

    fun requestPruneHistory() {
        val estimated = _uiState.value.events.count { it.suppressed }
        _uiState.update { it.copy(confirm = ConfirmRequest.PruneHistory(estimated)) }
    }

    fun requestAllowUid(uid: Int) {
        val s = _uiState.value
        if (uid in s.savedConfig.allowedEscalationUids) {
            showSnackbar(str(R.string.msg_uid_already_allowed, uid))
            return
        }
        val info = s.resolvedApps[uid] ?: AppInfoResolver.getCachedInfo(uid)
        val count = s.events.count { it.oldUid == uid && it.isEscalation && !it.suppressed }
        _uiState.update {
            it.copy(
                confirm = ConfirmRequest.AllowUid(
                    uid = uid,
                    label = info?.label ?: "UID $uid",
                    packageName = info?.packageName,
                    escalationCount = count,
                ),
            )
        }
    }

    /** @return true when the back press was consumed by a "leave with unsaved changes" prompt. */
    fun requestLeaveIfDirty(): Boolean {
        val s = _uiState.value
        if (!s.isDirty) return false
        _uiState.update { it.copy(confirm = ConfirmRequest.LeaveUnsaved(s.dirtyCount)) }
        return true
    }

    fun confirmPending() {
        val request = _uiState.value.confirm ?: return
        _uiState.update { it.copy(confirm = null) }
        when (request) {
            ConfirmRequest.StopDaemon -> stopDaemon()
            is ConfirmRequest.ClearEvents -> clearEvents()
            is ConfirmRequest.ResetBaseline -> resetBaseline()
            is ConfirmRequest.PruneHistory -> pruneAllowlistedHistory()
            is ConfirmRequest.AllowUid -> allowUidImmediately(request.uid)
            is ConfirmRequest.LeaveUnsaved -> saveDraft()
        }
    }

    private fun pruneAllowlistedHistory() {
        val state = _uiState.value
        val allowedAppIds = buildSet {
            state.autoAllowedEntries.mapTo(this) { it.appId % 100_000 }
            state.savedConfig.allowedEscalationUids.mapTo(this) { it % 100_000 }
        }
        runBusy(str(R.string.msg_pruning_history), retry = { pruneAllowlistedHistory() }) {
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
            _uiState.update { prev -> prev.copy(status = status, events = events) }
            showSnackbar(str(R.string.msg_history_pruned, pruned))
        }
    }

    private fun allowUidImmediately(uid: Int) {
        val state = _uiState.value
        val label = state.resolvedApps[uid]?.label ?: "UID $uid"
        runBusy(str(R.string.msg_allowing_uid, uid), retry = { allowUidImmediately(uid) }) {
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
                )
            }
            showSnackbar(
                str(R.string.msg_uid_allowed_now, label, uid),
                str(R.string.action_undo),
                { revertAllowedUid(uid) },
            )
        }
    }

    private fun revertAllowedUid(uid: Int) {
        runBusy(str(R.string.msg_saving_config), retry = { revertAllowedUid(uid) }) {
            val state = _uiState.value
            val prefs = state.appPrefs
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
                        prev.draftConfig.copy(allowedEscalationUids = prev.draftConfig.allowedEscalationUids - uid)
                    } else {
                        saved
                    },
                    status = status,
                    events = events,
                )
            }
            showSnackbar(str(R.string.msg_uid_allow_reverted, uid))
        }
    }

    fun startOrRestartDaemon() {
        runBusy(str(R.string.msg_starting_daemon), retry = { startOrRestartDaemon() }) {
            CredGuardRepository.startOrRestartDaemon()
            val status = CredGuardRepository.fetchStatus()
            val daemonLog = CredGuardRepository.fetchDaemonLog(lines = _uiState.value.appPrefs.daemonLogLines)
            _uiState.update { it.copy(status = status, daemonLog = daemonLog) }
            showSnackbar(
                if (status.running) {
                    str(R.string.msg_daemon_started, status.pid ?: 0)
                } else {
                    str(R.string.msg_daemon_not_detected)
                },
                isError = !status.running,
            )
        }
    }

    private fun stopDaemon() {
        runBusy(str(R.string.msg_stopping_daemon), retry = { stopDaemon() }) {
            CredGuardRepository.stopDaemon()
            val status = CredGuardRepository.fetchStatus()
            val daemonLog = CredGuardRepository.fetchDaemonLog(lines = _uiState.value.appPrefs.daemonLogLines)
            _uiState.update { it.copy(status = status, daemonLog = daemonLog) }
            showSnackbar(str(R.string.msg_daemon_stopped))
        }
    }

    /**
     * Test notifications never silently persist the draft any more: with unsaved edits the user
     * is asked whether to save first or to test with the currently saved configuration.
     */
    fun requestTestNotification() {
        if (_uiState.value.isDirty) {
            _uiState.update { it.copy(showTestNotifyChoice = true) }
        } else {
            sendTestNotification(saveFirst = false)
        }
    }

    fun dismissTestNotifyChoice() {
        _uiState.update { it.copy(showTestNotifyChoice = false) }
    }

    fun sendTestNotification(saveFirst: Boolean) {
        val state = _uiState.value
        _uiState.update { it.copy(showTestNotifyChoice = false) }
        if (saveFirst && state.isDirty) {
            val issue = state.validationIssues.firstOrNull()
            if (issue != null) {
                showSnackbar(str(issue.messageRes, *issue.args.toTypedArray()), isError = true)
                return
            }
        }
        runBusy(str(R.string.msg_testing_notify), retry = { sendTestNotification(saveFirst) }) {
            if (saveFirst && state.isDirty) {
                CredGuardRepository.saveConfigAndReload(state.draftConfig)
                val saved = CredGuardRepository.fetchConfig()
                val status = CredGuardRepository.fetchStatus()
                _uiState.update { it.copy(savedConfig = saved, draftConfig = saved, status = status) }
            }
            val detail = CredGuardRepository.sendTestNotification()
            when {
                detail.contains("Fallback via com.android.shell", ignoreCase = true) -> showSnackbar(
                    str(R.string.rd_test_ok_shell),
                    str(R.string.btn_optimize_wake),
                    { optimizeWakeWhitelist() },
                )
                detail.contains("Delivered", ignoreCase = true) -> showSnackbar(str(R.string.rd_test_ok_app))
                else -> showSnackbar(str(R.string.msg_test_notify_result, detail))
            }
        }
    }

    private fun resetBaseline() {
        runBusy(str(R.string.msg_rebuilding_baseline), retry = { resetBaseline() }) {
            CredGuardRepository.resetBaseline()
            val status = CredGuardRepository.fetchStatus()
            val daemonLog = CredGuardRepository.fetchDaemonLog(lines = _uiState.value.appPrefs.daemonLogLines)
            _uiState.update { it.copy(status = status, daemonLog = daemonLog) }
            showSnackbar(str(R.string.msg_baseline_rebuilt, status.baselineCount))
        }
    }

    fun optimizeWakeWhitelist() {
        val pkg = _uiState.value.savedConfig.notifyAppPackage.ifBlank { "com.credguard.app" }
        runBusy(str(R.string.msg_optimizing_wake), retry = { optimizeWakeWhitelist() }) {
            CredGuardRepository.optimizeWakeWhitelist(pkg)
            val status = CredGuardRepository.fetchStatus()
            _uiState.update { it.copy(status = status) }
            showSnackbar(
                if (status.batteryWhitelisted) str(R.string.msg_wake_whitelisted) else str(R.string.msg_wake_appops_applied),
            )
        }
    }

    fun toggleHardening(enable: Boolean) {
        runBusy(
            str(if (enable) R.string.msg_enabling_hardening else R.string.msg_disabling_hardening),
            retry = { toggleHardening(enable) },
        ) {
            CredGuardRepository.toggleHardening(enable)
            val status = CredGuardRepository.fetchStatus()
            _uiState.update { it.copy(status = status) }
            showSnackbar(str(if (enable) R.string.msg_hardening_enabled else R.string.msg_hardening_disabled))
        }
    }

    private fun clearEvents() {
        runBusy(str(R.string.msg_clearing_events), retry = { clearEvents() }) {
            CredGuardRepository.clearEvents()
            val status = CredGuardRepository.fetchStatus()
            _uiState.update { it.copy(status = status, events = emptyList()) }
            showSnackbar(str(R.string.msg_events_cleared))
        }
    }

    // ---------------------------------------------------------------------------------------
    // Export / clipboard
    // ---------------------------------------------------------------------------------------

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
        runBusy(str(R.string.msg_exporting_logs), retry = { exportToUri(uri, format) }) {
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
        runBusy(str(R.string.msg_exporting_logs), retry = { prepareShareFile(format, onReady) }) {
            val ctx = localizedContext()
            val fileName = suggestedExportFileName(format)
            val exportDir = File(ctx.cacheDir, "exports").apply { mkdirs() }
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

    /**
     * Copies [text] and marks the clip as sensitive (hidden from the Android 13+ clipboard
     * preview). Very large payloads are refused in favour of export to avoid binder overflow.
     */
    fun copyToClipboard(label: String, text: String) {
        if (text.length > MAX_CLIPBOARD_CHARS) {
            showSnackbar(str(R.string.rd_msg_copy_too_large), str(R.string.action_export), { setShowExportSheet(true) })
            return
        }
        val cm = getApplication<Application>().getSystemService(ClipboardManager::class.java)
        val clip = ClipData.newPlainText(label, text).apply {
            description.extras = PersistableBundle().apply {
                putBoolean(EXTRA_IS_SENSITIVE, true)
            }
        }
        runCatching { cm?.setPrimaryClip(clip) }
            .onSuccess { showSnackbar(str(R.string.msg_copied)) }
            .onFailure { showError(it, retry = null) }
    }

    private fun formatByteSize(bytes: Long): String = when {
        bytes >= 1024L * 1024L -> String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0))
        bytes >= 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
        else -> "$bytes B"
    }

    private fun runBusy(message: String, retry: (() -> Unit)? = null, block: suspend () -> Unit) {
        viewModelScope.launch {
            _uiState.update { it.copy(busyMessage = message) }
            runCatching { block() }
                .onFailure { err -> showError(err, retry) }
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

    private companion object {
        const val KEY_DRAFT = "draft_config_json"
        const val KEY_TAB = "selected_tab"
        const val MAX_CLIPBOARD_CHARS = 200_000
        const val EXTRA_IS_SENSITIVE = "android.content.extra.IS_SENSITIVE"
    }
}
