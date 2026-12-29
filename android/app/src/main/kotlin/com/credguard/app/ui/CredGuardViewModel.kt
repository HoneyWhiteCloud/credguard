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
import com.credguard.app.data.ConfigBackup
import com.credguard.app.data.mergeAllowlists
import com.credguard.app.ui.designsystem.ThemeTraits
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
import com.credguard.app.data.changedKeyCount
import com.credguard.app.notify.NotificationHelper
import com.credguard.app.util.AppPreferences
import com.credguard.app.util.AppUiPreferences
import com.credguard.app.util.LocaleHelper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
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

enum class EventFilter(@param:StringRes val labelRes: Int) {
    ALL(R.string.filter_all),
    CRITICAL(R.string.filter_critical),
    INFO(R.string.filter_info),
    SUPPRESSED(R.string.filter_suppressed),
}

enum class LogSourceTab(@param:StringRes val labelRes: Int) {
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
    data class ClearEvents(val currentLog: Int, val loaded: Int, val loadedCritical: Int) : ConfirmRequest
    data class ResetBaseline(val tamperedPaths: List<String>) : ConfirmRequest
    data object PruneHistory : ConfirmRequest
    data class AllowUid(
        val uid: Int,
        val label: String,
        val packageName: String?,
        val escalationCount: Int,
    ) : ConfirmRequest
    data class LeaveUnsaved(val changedCount: Int, val action: SaveAction = SaveAction.HOT_RELOAD) : ConfirmRequest
}

enum class SaveAction(@param:StringRes val label: Int, @param:StringRes val hint: Int) {
    SAVE(R.string.cg_save, R.string.cg_stopped_save),
    HOT_RELOAD(R.string.cg_reload, R.string.cg_keep_hooks),
    REATTACH(R.string.cg_reattach, R.string.rd_unsaved_restart_hint),
}

data class ValidationIssue(@param:StringRes val messageRes: Int, val args: List<Any> = emptyList())

/** Cross-field validation that the per-field inputs cannot express. */
fun CredGuardConfig.validate(): List<ValidationIssue> = buildList {
    if (uidMin > uidMax) {
        add(ValidationIssue(R.string.rd_err_uid_range, listOf(uidMin, uidMax)))
    }
    if (!validNotifyPackage) add(ValidationIssue(R.string.cfg_invalid_package))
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
    val statusReadFailed: Boolean = false,
    val logsReadFailed: Boolean = false,
    val configLoaded: Boolean = false,
    val exitAfterSave: Boolean = false,
    val invalidNumbers: Map<Int, String> = emptyMap(),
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
    fun selectVisibleTab(tab: MainTab): CredGuardUiState =
        copy(
            selectedTab = if (!appPrefs.appearance.expertMode && tab == MainTab.POLICY) MainTab.SCOPE else tab,
            focusEventKey = if (tab == MainTab.LOGS) focusEventKey else null,
        )

    internal fun withPreferences(prefs: AppUiPreferences): CredGuardUiState =
        copy(appPrefs = prefs).selectVisibleTab(selectedTab)

    val saveAction: SaveAction
        get() = when {
            !status.running -> SaveAction.SAVE
            !status.supportsHotReload || draftConfig.requiresReattach(savedConfig) -> SaveAction.REATTACH
            else -> SaveAction.HOT_RELOAD
        }

    val configReady: Boolean
        get() = configLoaded && rootGranted == true && status.moduleInstalled && !statusReadFailed

    val rootIssueBody: Int
        get() = when (rootCheck) {
            RootCheck.TIMEOUT -> R.string.rd_root_timeout_body
            RootCheck.UNAVAILABLE -> R.string.rd_root_unavailable_body
            RootCheck.DENIED -> R.string.rd_root_denied_body
            else -> R.string.banner_no_root_body
        }

    val hasEdits: Boolean
        get() = isDirty || invalidNumbers.isNotEmpty()

    val isDirty: Boolean
        get() = savedConfig != draftConfig

    val dirtyCount: Int by lazy {
        if (isDirty) draftConfig.changedKeyCount(savedConfig).coerceAtLeast(1) else 0
    }

    val validationIssues: List<ValidationIssue> by lazy { draftConfig.validate() }

    fun withDraft(next: CredGuardConfig): CredGuardUiState {
        // A shortcut can replace a number while its editor is off screen.
        val invalid = invalidNumbers.filterKeys { id ->
            when (id) {
                R.string.input_uid_min -> draftConfig.uidMin == next.uidMin
                R.string.input_uid_max -> draftConfig.uidMax == next.uidMax
                R.string.input_target_uid_max -> draftConfig.targetUidMax == next.targetUidMax
                R.string.input_rate_limit_secs -> draftConfig.rateLimitSecs == next.rateLimitSecs
                R.string.cfg_selinux_poll -> draftConfig.selinuxPollSecs == next.selinuxPollSecs
                R.string.input_integrity_poll_secs -> draftConfig.integrityPollSecs == next.integrityPollSecs
                else -> true
            }
        }
        return copy(draftConfig = next, invalidNumbers = invalid)
    }
}

/** Explicit event navigation supersedes pending modal actions, never the user's draft. */
internal fun CredGuardUiState.openEventList(eventId: String?) = copy(
    selectedTab = MainTab.LOGS,
    logSource = LogSourceTab.EVENTS,
    eventFilter = EventFilter.ALL,
    hideSuppressed = false,
    searchQuery = "",
    focusEventKey = eventId?.takeIf { it.isNotBlank() },
    showSplash = false,
    showSettings = false,
    showProjectAbout = false,
    confirm = null,
    showTestNotifyChoice = false,
    showExportSheet = false,
)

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
                ?.takeIf { it != MainTab.POLICY || initialPrefs.appearance.expertMode } ?: MainTab.OVERVIEW,
            appPrefs = initialPrefs,
            showSplash = initialPrefs.showSplashAnimation,
            hideSuppressed = initialPrefs.defaultHideSuppressed,
            invalidNumbers = savedState.get<HashMap<Int, String>>(KEY_INVALID).orEmpty(),
            draftConfig = restoredDraft ?: CredGuardConfig(),
        ),
    )
    val uiState: StateFlow<CredGuardUiState> = _uiState.asStateFlow()

    private val _snackbars = Channel<SnackbarNotice>(Channel.BUFFERED)
    val snackbars: Flow<SnackbarNotice> = _snackbars.receiveAsFlow()

    private var logRefresh: Job? = null
    private var refreshJob: Job? = null
    private var labelLocales = localizedContext().resources.configuration.locales
    private var pendingLogRefresh = false
    private var editSession = 0L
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
        viewModelScope.launch {
            _uiState.map { it.invalidNumbers }.distinctUntilChanged().collect {
                savedState[KEY_INVALID] = HashMap(it)
            }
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
        if (err is CredGuardRepository.LogLockUnavailable) return str(R.string.cg_log_busy)
        if (err is CredGuardRepository.ModuleUpgradeRequired) return str(R.string.cg_module_upgrade)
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
        _uiState.update { it.selectVisibleTab(tab) }
    }

    fun setShowExportSheet(show: Boolean) {
        _uiState.update { it.copy(showExportSheet = show) }
    }

    fun onAppResumed() {
        refreshNotificationPermission()
        val context = localizedContext()
        val locales = context.resources.configuration.locales
        if (labelLocales != locales) {
            // The activity has been recreated in the new language, but its ViewModel survived.
            labelLocales = locales
            AppInfoResolver.clearLabelCache()
            val current = _uiState.value
            _uiState.update { it.copy(installedApps = emptyList(), resolvedApps = emptyMap()) }
            viewModelScope.launch {
                val labels = runCatching {
                    AppInfoResolver.resolveAll(context, current.resolvedApps.keys, current.rootPackageHints)
                }.getOrNull() ?: return@launch
                if (labelLocales == locales) _uiState.update { it.copy(resolvedApps = labels + it.resolvedApps) }
            }
        }
        val s = _uiState.value
        if (hasCompletedInitialLoad && s.rootGranted == true && s.appPrefs.autoRefreshOnResume &&
            s.busyMessage == null && !s.loading && !s.refreshingLogs
        ) {
            refreshLogsOnly()
        }
    }

    // ---------------------------------------------------------------------------------------
    // Event focus (notification deep link / overview shortcut)
    // ---------------------------------------------------------------------------------------

    /** Switch to the Logs tab, clear filters that could hide the target, and focus [key]. */
    fun focusEvent(key: String) {
        _uiState.update { it.openEventList(key) }
    }

    fun openFromNotification(eventId: String?) {
        _uiState.update { it.openEventList(eventId) }
        if (_uiState.value.rootGranted == false) refreshAll() else refreshLogsOnly()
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
        _uiState.update { it.withPreferences(next) }
        return next
    }

    fun setAppearance(value: ThemeTraits) {
        updateAppPrefs { it.copy(appearance = value) }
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
        setHideSuppressed(enabled)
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
                searchQuery = "",
                focusEventKey = null,
                hideSuppressed = if (filter == EventFilter.SUPPRESSED) false else it.hideSuppressed,
            )
        }
        refreshLogsOnly()
    }

    fun selectLogSource(source: LogSourceTab) {
        _uiState.update { it.copy(logSource = source, focusEventKey = null) }
    }

    fun setEventFilter(filter: EventFilter) {
        // "已放行" and "隐藏已放行" contradict each other; selecting the former lifts the latter.
        _uiState.update {
            it.copy(
                eventFilter = filter,
                focusEventKey = null,
                hideSuppressed = if (filter == EventFilter.SUPPRESSED) false else it.hideSuppressed,
            )
        }
    }

    fun setHideSuppressed(hide: Boolean) {
        _uiState.update {
            it.copy(
                hideSuppressed = hide,
                focusEventKey = null,
                eventFilter = if (hide && it.eventFilter == EventFilter.SUPPRESSED) EventFilter.ALL else it.eventFilter,
            )
        }
    }

    fun setSearchQuery(query: String) {
        _uiState.update { it.copy(searchQuery = query, focusEventKey = null) }
    }

    fun clearLogFilters() {
        _uiState.update { it.copy(eventFilter = EventFilter.ALL, hideSuppressed = false, searchQuery = "", focusEventKey = null) }
    }

    /** "查看全部" from the By-App timeline: jump to the flat list filtered to that app. */
    fun showAllEventsForApp(uid: Int) {
        _uiState.update {
            it.copy(
                logSource = LogSourceTab.EVENTS,
                eventFilter = EventFilter.ALL,
                searchQuery = appLogQuery(uid),
                focusEventKey = null,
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
            val locales = labelLocales
            _uiState.update { it.copy(loadingInstalledApps = true) }
            val hints = _uiState.value.rootPackageHints.ifEmpty {
                runCatching { CredGuardRepository.fetchRootPackagesMap() }.getOrDefault(emptyMap())
            }
            val apps = runCatching { AppInfoResolver.listInstalledApps(localizedContext(), hints) }
                .getOrDefault(emptyList())
            _uiState.update {
                it.copy(installedApps = if (locales == labelLocales) apps else emptyList(), loadingInstalledApps = false)
            }
        }
    }

    // ---------------------------------------------------------------------------------------
    // History reconciliation
    // ---------------------------------------------------------------------------------------

    private fun reconcileHistoricalEvents(
        rawEvents: List<EventRecord>,
        autoAllowed: List<AutoAllowEntry>,
        cfg: CredGuardConfig,
        enabled: Boolean,
    ): List<EventRecord> {
        if (!enabled) return rawEvents
        val trustedMap = autoAllowed.associate { it.appId % ANDROID_USER_OFFSET to it.source }
        val manualUids = cfg.allowedEscalationUids.toSet()
        if (trustedMap.isEmpty() && manualUids.isEmpty()) return rawEvents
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
            val src = trustedMap[oldUid % ANDROID_USER_OFFSET]
                ?: if (manualUids.allowsEscalationUid(oldUid)) "manual_whitelist" else return@map ev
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
        if (_uiState.value.busyMessage != null || refreshJob?.isActive == true) return
        logRefresh?.cancel()
        refreshJob = viewModelScope.launch {
            val firstCheck = _uiState.value.rootGranted != true
            _uiState.update { it.copy(loading = true, refreshingLogs = false) }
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
                // The overview and the dependent tabs already provide an inline retry.
                return@launch
            }
            _uiState.update { it.copy(rootGranted = true, rootCheck = RootCheck.GRANTED, rootChecking = false) }

            runCatching {
                val prefs = _uiState.value.appPrefs
                val rawStatus = CredGuardRepository.fetchStatus()
                val cfg = if (rawStatus.moduleInstalled) {
                    runCatching { CredGuardRepository.fetchConfig() }.getOrNull()
                } else null
                // A failed config dump must not turn defaults into an editable, writable policy.
                // Keep status, logs and diagnostics available independently.
                val config = cfg ?: _uiState.value.savedConfig
                val autoAllowed = if (rawStatus.moduleInstalled) {
                    runCatching { CredGuardRepository.fetchAutoAllowedEntries() }.getOrDefault(emptyList())
                } else {
                    emptyList()
                }
                val rootHints = buildMap {
                    putAll(runCatching { CredGuardRepository.fetchRootPackagesMap() }.getOrDefault(emptyMap()))
                    for (entry in autoAllowed) {
                        if (entry.packageName.isNotBlank()) put(entry.appId % ANDROID_USER_OFFSET, entry.packageName)
                    }
                }
                val rawEvents = CredGuardRepository.fetchEvents(limit = prefs.eventBufferSize)
                val events = reconcileHistoricalEvents(rawEvents, autoAllowed, config, cfg != null && prefs.reconcileHistoricalAllowlist)
                val status = effectiveStatus(rawStatus, rawEvents, events, cfg != null && prefs.reconcileHistoricalAllowlist)
                val allUids = buildSet {
                    events.mapNotNullTo(this) { it.oldUid }
                    addAll(config.allowedEscalationUids)
                    autoAllowed.mapTo(this) { it.appId }
                }
                val apps = AppInfoResolver.resolveAll(localizedContext(), allUids, rootHints)
                val daemonLog = CredGuardRepository.fetchDaemonLog(lines = prefs.daemonLogLines)
                RefreshBundle(status, config, cfg != null, autoAllowed, rootHints, events, apps, daemonLog)
            }.onSuccess { bundle ->
                hasCompletedInitialLoad = true
                _uiState.update { prev ->
                    val nextDraft = if (preserveDraftIfDirty && (prev.isDirty || pendingRestoreNotice)) {
                        prev.draftConfig
                    } else bundle.cfg
                    prev.copy(
                        loading = false,
                        statusReadFailed = false,
                        logsReadFailed = false,
                        configLoaded = bundle.configLoaded,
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
                if (pendingRestoreNotice && bundle.configLoaded) {
                    pendingRestoreNotice = false
                    if (_uiState.value.isDirty) {
                        val restoredInput = _uiState.value.invalidNumbers
                        val session = editSession
                        showSnackbar(
                            str(R.string.rd_msg_draft_restored, _uiState.value.dirtyCount),
                            str(R.string.action_discard),
                            {
                                val current = _uiState.value
                                if (session == editSession && current.draftConfig == restoredDraft &&
                                    current.invalidNumbers == restoredInput
                                ) discardDraft() else showSnackbar(str(R.string.edit_undo_expired))
                            },
                        )
                    }
                }
                refreshPendingLogs()
            }.onFailure { err ->
                hasCompletedInitialLoad = true
                _uiState.update { it.copy(loading = false, statusReadFailed = true, logsReadFailed = true) }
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
        val current = _uiState.value
        if (current.loading || current.busyMessage != null) {
            // A cold launch already includes the logs. Later changes to filters, preferences
            // or a notification during a write should read the result of that write.
            pendingLogRefresh = hasCompletedInitialLoad
            if (current.busyMessage != null && current.focusEventKey != null) {
                // Don't report "event not found" before the deferred read has even started.
                _uiState.update { it.copy(refreshingLogs = true) }
            }
            return
        }
        if (current.rootGranted != true) return
        if (current.statusReadFailed || (current.status.moduleInstalled && !current.configLoaded)) return refreshAll()
        logRefresh?.cancel()
        // Flip the flag synchronously so observers (e.g. event focus) never see a stale
        // "not refreshing" frame between the request and the coroutine start.
        _uiState.update { it.copy(refreshingLogs = true) }
        logRefresh = viewModelScope.launch {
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
                    buildSet {
                        events.mapNotNullTo(this) { it.oldUid }
                        addAll(state.savedConfig.allowedEscalationUids)
                        state.autoAllowedEntries.mapTo(this) { it.appId }
                    },
                    state.rootPackageHints,
                )
                val daemonLog = CredGuardRepository.fetchDaemonLog(lines = prefs.daemonLogLines)
                Triple(status, events, apps) to daemonLog
            }.onSuccess { (triple, daemonLog) ->
                val (status, events, apps) = triple
                _uiState.update { prev ->
                    prev.copy(
                        refreshingLogs = false,
                        logsReadFailed = false,
                        status = status,
                        events = events,
                        resolvedApps = prev.resolvedApps + apps,
                        daemonLog = daemonLog,
                    )
                }
            }.onFailure { err ->
                if (err is CancellationException) throw err
                _uiState.update { it.copy(refreshingLogs = false, logsReadFailed = true) }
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
        _uiState.update { state -> state.withDraft(transform(state.draftConfig)) }
    }

    fun setInvalidNumber(@StringRes field: Int, text: String?) {
        _uiState.update { state ->
            val invalid = if (text == null) state.invalidNumbers - field else state.invalidNumbers + (field to text)
            state.copy(invalidNumbers = invalid)
        }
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
        val session = editSession
        showSnackbar(message, str(R.string.action_undo), {
            if (session == editSession) updateDraft(revert) else showSnackbar(str(R.string.edit_undo_expired))
        })
    }

    fun applyPreset(preset: PresetId) {
        val snapshot = _uiState.value
        val before = snapshot.draftConfig
        val applied = snapshot.withPreset(preset)
        val after = applied.draftConfig
        if (after == before && !snapshot.hasInvalidPresetInput) return
        // A repaired editor whose underlying number stayed the same is also a visible change.
        val repaired = snapshot.withDraft(after).invalidNumbers.size - applied.invalidNumbers.size
        val changed = after.changedKeyCount(before) + repaired
        val session = editSession
        _uiState.value = applied
        val label = GRANULARITY_PRESETS.firstOrNull { it.id == preset }?.let { str(it.labelRes) } ?: preset.name
        showSnackbar(
            str(R.string.rd_msg_preset_applied, label, changed),
            str(R.string.action_undo),
            {
                val current = _uiState.value
                if (session == editSession && current.draftConfig == after && current.savedConfig == snapshot.savedConfig &&
                    current.invalidNumbers == applied.invalidNumbers
                ) {
                    _uiState.update { it.copy(draftConfig = before, invalidNumbers = snapshot.invalidNumbers) }
                } else {
                    showSnackbar(str(R.string.edit_undo_expired))
                }
            },
        )
    }

    fun discardDraft() {
        pendingRestoreNotice = false
        editSession++
        _uiState.update { it.copy(draftConfig = it.savedConfig, invalidNumbers = emptyMap()) }
        showSnackbar(str(R.string.msg_draft_discarded))
    }

    /**
     * Commit the read-back configuration before any secondary reads. Log or icon refresh failures
     * must not mark a successful write as failed or offer to run the write and restart again.
     */
    private suspend fun writeConfig(
        requested: CredGuardConfig,
        onSaved: (CredGuardUiState, CredGuardConfig) -> CredGuardUiState,
    ): Boolean {
        val appliedToRunningDaemon: Boolean
        val saved = try {
            appliedToRunningDaemon = CredGuardRepository.saveConfigAndReload(requested)
            CredGuardRepository.fetchConfig()
        } catch (err: CancellationException) {
            throw err
        } catch (err: Exception) {
            if (err is CredGuardRepository.ModuleUpgradeRequired) throw err
            // Writing config.toml can succeed even if restarting or reading back then fails.
            // Keep the draft but do not offer further writes based on a stale snapshot.
            _uiState.update { it.copy(configLoaded = false) }
            pendingLogRefresh = true
            throw err
        }
        editSession++
        _uiState.update { onSaved(it, saved) }
        if (_uiState.value.exitAfterSave) return appliedToRunningDaemon
        pendingLogRefresh = true
        val auto = runCatching { CredGuardRepository.fetchAutoAllowedEntries() }
            .onFailure { if (it is CancellationException) throw it }
            .getOrNull()
        if (auto != null) _uiState.update { it.copy(autoAllowedEntries = auto) }
        return appliedToRunningDaemon
    }

    fun saveDraft(exitOnSuccess: Boolean = false) {
        val state = _uiState.value
        if (!state.configReady || state.invalidNumbers.isNotEmpty() || !state.isDirty) return
        val issue = state.validationIssues.firstOrNull()
        if (issue != null) {
            showSnackbar(str(issue.messageRes, *issue.args.toTypedArray()), isError = true)
            return
        }
        val draft = state.draftConfig
        runBusy(str(R.string.msg_saving_config)) {
            val running = writeConfig(draft) { current, saved -> current.withSavedDraft(draft, saved, exitOnSuccess) }
            showSnackbar(str(if (running) R.string.msg_config_saved else R.string.cg_saved_stopped))
        }
    }

    fun syncLanguageToConfig(daemonLang: String) {
        val prev = _uiState.value
        if (!prev.configReady || prev.busyMessage != null || prev.loading) return
        if (prev.savedConfig.language == daemonLang) return
        runBusy(str(R.string.msg_saving_config)) {
            runCatching {
                val updated = prev.savedConfig.copy(language = daemonLang)
                writeConfig(updated) { s, saved ->
                    s.copy(
                        savedConfig = saved,
                        draftConfig = if (s.isDirty) s.draftConfig.copy(language = daemonLang) else saved,
                    )
                }
            }.onSuccess {
                showSnackbar(str(R.string.rd_msg_language_synced))
            }.onFailure { err ->
                if (err is CancellationException) throw err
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
        val critical = s.events.count { it.severity == "critical" && !it.suppressed }
        _uiState.update { it.copy(confirm = ConfirmRequest.ClearEvents(s.status.totalEvents, s.events.size, critical)) }
    }

    fun requestResetBaseline() {
        val tampered = _uiState.value.events
            .filter { it.event == "file_integrity_mismatch" && !it.suppressed }
            .mapNotNull { it.integrity?.path }
            .distinct()
        _uiState.update { it.copy(confirm = ConfirmRequest.ResetBaseline(tampered)) }
    }

    fun requestPruneHistory() {
        _uiState.update { it.copy(confirm = ConfirmRequest.PruneHistory) }
    }

    fun requestAllowUid(uid: Int) {
        val s = _uiState.value
        if (!s.configReady) return
        if (s.savedConfig.allowedEscalationUids.allowsEscalationUid(uid)) {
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
        if (!s.hasEdits) return false
        _uiState.update { it.copy(confirm = ConfirmRequest.LeaveUnsaved(s.dirtyCount, s.saveAction)) }
        return true
    }

    fun confirmPending() {
        val request = _uiState.value.confirm ?: return
        _uiState.update { it.copy(confirm = null) }
        when (request) {
            ConfirmRequest.StopDaemon -> stopDaemon()
            is ConfirmRequest.ClearEvents -> clearEvents()
            is ConfirmRequest.ResetBaseline -> resetBaseline()
            ConfirmRequest.PruneHistory -> pruneAllowlistedHistory()
            is ConfirmRequest.AllowUid -> allowUidImmediately(request.uid)
            is ConfirmRequest.LeaveUnsaved -> saveDraft(exitOnSuccess = true)
        }
    }

    private fun pruneAllowlistedHistory() {
        val state = _uiState.value
        val allowedUids = buildSet {
            state.autoAllowedEntries.mapTo(this) { it.appId % ANDROID_USER_OFFSET }
            addAll(state.savedConfig.allowedEscalationUids)
        }
        runBusy(str(R.string.msg_pruning_history), retry = { requestPruneHistory() }) {
            val pruned = CredGuardRepository.pruneAllowlistedHistory(allowedUids)
            pendingLogRefresh = true
            showSnackbar(str(R.string.msg_history_pruned, pruned))
        }
    }

    private fun allowUidImmediately(uid: Int) {
        val state = _uiState.value
        if (!state.configReady) return
        val label = state.resolvedApps[uid]?.label ?: "UID $uid"
        runBusy(str(R.string.msg_allowing_uid, uid), retry = { requestAllowUid(uid) }) {
            val nextSaved = state.savedConfig.copy(
                allowedEscalationUids = (state.savedConfig.allowedEscalationUids + uid).distinct(),
            )
            writeConfig(nextSaved) { prev, saved ->
                prev.copy(
                    savedConfig = saved,
                    draftConfig = if (prev.isDirty) {
                        prev.draftConfig.copy(
                            allowedEscalationUids = (prev.draftConfig.allowedEscalationUids + uid).distinct(),
                        )
                    } else {
                        saved
                    },
                )
            }
            val session = editSession
            val alreadyInDraft = uid in state.draftConfig.allowedEscalationUids
            showSnackbar(
                str(R.string.msg_uid_allowed_now, label, uid),
                str(R.string.action_undo),
                { revertAllowedUid(uid, session, alreadyInDraft) },
            )
        }
    }

    private fun revertAllowedUid(uid: Int, session: Long, alreadyInDraft: Boolean) {
        val state = _uiState.value
        if (!state.configReady || session != editSession || uid !in state.savedConfig.allowedEscalationUids) {
            showSnackbar(str(R.string.edit_undo_expired))
            return
        }
        runBusy(str(R.string.msg_saving_config)) {
            val nextSaved = state.savedConfig.copy(
                allowedEscalationUids = state.savedConfig.allowedEscalationUids - uid,
            )
            writeConfig(nextSaved) { prev, saved ->
                prev.copy(
                    savedConfig = saved,
                    draftConfig = when {
                        alreadyInDraft -> prev.draftConfig
                        !prev.isDirty -> saved
                        else -> prev.draftConfig.copy(allowedEscalationUids = prev.draftConfig.allowedEscalationUids - uid)
                    },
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
        runBusy(str(R.string.msg_stopping_daemon), retry = { requestStopDaemon() }) {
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
        if (_uiState.value.hasEdits) {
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
        if (saveFirst && (!state.configReady || state.invalidNumbers.isNotEmpty())) return
        if (saveFirst && state.isDirty) {
            val issue = state.validationIssues.firstOrNull()
            if (issue != null) {
                showSnackbar(str(issue.messageRes, *issue.args.toTypedArray()), isError = true)
                return
            }
        }
        runBusy(str(R.string.msg_testing_notify), retry = { requestTestNotification() }) {
            if (saveFirst && state.isDirty) {
                writeConfig(state.draftConfig) { current, saved -> current.withSavedDraft(state.draftConfig, saved) }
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
        runBusy(str(R.string.msg_rebuilding_baseline), retry = { requestResetBaseline() }) {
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
        runBusy(str(R.string.msg_clearing_events), retry = { requestClearEvents() }) {
            CredGuardRepository.clearEvents()
            _uiState.update { it.copy(status = it.status.copy(totalEvents = 0, criticalEvents = 0), events = emptyList()) }
            pendingLogRefresh = true
            showSnackbar(str(R.string.msg_events_cleared))
        }
    }

    // ---------------------------------------------------------------------------------------
    // Export / clipboard
    // ---------------------------------------------------------------------------------------

    fun exportBackup(uri: Uri) = runBusy(str(R.string.cg_backup)) {
        val snapshot = ConfigBackup(CredGuardRepository.savedToml(), _uiState.value.appPrefs.appearance)
        withContext(Dispatchers.IO) {
            val stream = requireNotNull(getApplication<Application>().contentResolver.openOutputStream(uri, "wt"))
            stream.use { snapshot.write(it) }
        }
        showSnackbar(str(R.string.cg_backup_ok))
    }

    fun importBackup(uri: Uri, merge: Boolean) = runBusy(str(R.string.cg_backup)) {
        val validated = runCatching {
            withContext(Dispatchers.IO) {
                val stream = requireNotNull(getApplication<Application>().contentResolver.openInputStream(uri))
                val backup = stream.use { ConfigBackup.read(it) }
                val config = CredGuardRepository.validateBackup(backup.toml)
                require(config.validate().isEmpty())
                config to backup.appearance
            }
        }.getOrElse { err ->
            if (err is CancellationException) throw err
            showSnackbar(str(R.string.cg_invalid_backup), isError = true)
            return@runBusy
        }
        val (config, appearance) = validated
        val before = _uiState.value
        if (!before.configReady || (!merge && before.hasEdits)) {
            showSnackbar(str(if (before.hasEdits) R.string.edit_undo_expired else R.string.edit_unavailable), isError = true)
            return@runBusy
        }
        val session = ++editSession
        if (merge) {
            updateDraft { it.mergeAllowlists(config) }
        } else {
            setAppearance(appearance)
            _uiState.update { it.copy(draftConfig = config, invalidNumbers = emptyMap()) }
        }
        val imported = _uiState.value
        closeSettings()
        selectTab(MainTab.SCOPE)
        showSnackbar(str(R.string.cg_import_ok), str(R.string.action_undo), {
            val current = _uiState.value
            if (session == editSession && current.draftConfig == imported.draftConfig &&
                current.savedConfig == imported.savedConfig && current.invalidNumbers == imported.invalidNumbers
            ) {
                editSession++
                _uiState.update { it.copy(draftConfig = before.draftConfig, invalidNumbers = before.invalidNumbers) }
                if (!merge && current.appPrefs.appearance == appearance) setAppearance(before.appPrefs.appearance)
            } else {
                showSnackbar(str(R.string.edit_undo_expired))
            }
        })
    }

    // The document picker may outlive the activity. Never put log contents in saved instance state.
    private var pendingEvents: List<EventRecord>? = null
    private val shareQueue = Channel<Pair<File, String>>(Channel.BUFFERED)
    val shares = shareQueue.receiveAsFlow()

    fun beginExport(format: ExportFormat, filtered: List<EventRecord>) {
        pendingEvents = if (format == ExportFormat.FILTERED_JSONL) filtered.toList() else null
    }

    fun suggestedExportFileName(format: ExportFormat): String {
        val ts = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        return when (format) {
            ExportFormat.FULL_ZIP -> "credguard-diag-$ts.zip"
            ExportFormat.FILTERED_JSONL -> "credguard-events-$ts.jsonl"
        }
    }

    fun completeExport(uri: Uri?, format: ExportFormat) {
        val events = pendingEvents
        pendingEvents = null
        if (uri == null) return
        if (format == ExportFormat.FILTERED_JSONL && events.isNullOrEmpty()) {
            showSnackbar(str(R.string.export_expired), isError = true)
            setShowExportSheet(true)
            return
        }
        exportToUri(uri, format, events.orEmpty())
    }

    private fun exportToUri(uri: Uri, format: ExportFormat, filtered: List<EventRecord>) {
        val state = _uiState.value
        _uiState.update { it.copy(showExportSheet = false) }
        runBusy(str(R.string.msg_exporting_logs), retry = { exportToUri(uri, format, filtered) }) {
            val ctx = localizedContext()
            val bytesWritten = withContext(Dispatchers.IO) {
                when (format) {
                    ExportFormat.FULL_ZIP -> {
                        val tmp = File.createTempFile("diagnostics-", ".zip", ctx.cacheDir)
                        try {
                            CredGuardRepository.buildDiagnosticZip(
                                context = ctx,
                                targetFile = tmp,
                                status = state.status,
                                config = state.savedConfig,
                                autoAllowed = state.autoAllowedEntries,
                            )
                            ctx.contentResolver.openOutputStream(uri, "wt")?.use { os ->
                                tmp.inputStream().use { it.copyTo(os) }
                            } ?: error("Unable to open destination URI")
                        } finally {
                            tmp.delete()
                        }
                    }
                    ExportFormat.FILTERED_JSONL -> {
                        ctx.contentResolver.openOutputStream(uri, "wt")?.use { os ->
                            CredGuardRepository.writeFilteredEventsJsonl(filtered, os)
                        } ?: error("Unable to open destination URI")
                    }
                }
            }
            showSnackbar(str(R.string.msg_export_saved, formatByteSize(bytesWritten)))
        }
    }

    fun prepareShareFile(format: ExportFormat, filtered: List<EventRecord>) {
        val state = _uiState.value
        _uiState.update { it.copy(showExportSheet = false) }
        runBusy(str(R.string.msg_exporting_logs), retry = { prepareShareFile(format, filtered) }) {
            val ctx = localizedContext()
            val prepared = withContext(Dispatchers.IO) {
                val exportDir = File(ctx.cacheDir, "exports").apply { mkdirs() }
                exportDir.listFiles()?.forEach { old ->
                    if (System.currentTimeMillis() - old.lastModified() > 3_600_000L) old.delete()
                }
                // A previously granted URI should never point at a newer export.
                val name = suggestedExportFileName(format)
                val output = File.createTempFile(name.substringBeforeLast('.') + "-", "." + name.substringAfterLast('.'), exportDir)
                try {
                    when (format) {
                        ExportFormat.FULL_ZIP -> {
                            CredGuardRepository.buildDiagnosticZip(
                                ctx, output, state.status, state.savedConfig, state.autoAllowedEntries,
                            )
                            output to "application/zip"
                        }
                        ExportFormat.FILTERED_JSONL -> {
                            output.outputStream().use { CredGuardRepository.writeFilteredEventsJsonl(filtered, it) }
                            output to "application/x-ndjson"
                        }
                    }
                } catch (err: Exception) {
                    output.delete()
                    throw err
                }
            }
            shareQueue.send(prepared)
        }
    }

    /**
     * Copies [text] and marks the clip as sensitive (hidden from the Android 13+ clipboard
     * preview). Very large payloads are refused in favour of export to avoid binder overflow.
     */
    fun copyToClipboard(label: String, text: String?, successMessage: String = str(R.string.msg_copied)) {
        if (text == null || text.length > MAX_CLIPBOARD_CHARS) {
            showSnackbar(str(R.string.rd_msg_copy_too_large), str(R.string.action_export), { setShowExportSheet(true) })
            return
        }
        val cm = getApplication<Application>().getSystemService(ClipboardManager::class.java)
        val clip = ClipData.newPlainText(label, text).apply {
            description.extras = PersistableBundle().apply {
                putBoolean(EXTRA_IS_SENSITIVE, true)
            }
        }
        runCatching { checkNotNull(cm) { str(R.string.msg_operation_failed) }.setPrimaryClip(clip) }
            .onSuccess { showSnackbar(successMessage) }
            .onFailure { showSnackbar(humanizeError(it), isError = true) }
    }

    private fun formatByteSize(bytes: Long): String = when {
        bytes >= 1024L * 1024L -> String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0))
        bytes >= 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
        else -> "$bytes B"
    }

    private fun runBusy(message: String, retry: (() -> Unit)? = null, block: suspend () -> Unit) {
        if (_uiState.value.busyMessage != null) return
        pendingLogRefresh = pendingLogRefresh || logRefresh?.isActive == true
        logRefresh?.cancel()
        viewModelScope.launch {
            _uiState.update {
                it.copy(busyMessage = message, refreshingLogs = pendingLogRefresh && it.focusEventKey != null)
            }
            try {
                block()
            } catch (err: CancellationException) {
                throw err
            } catch (err: Exception) {
                showError(err, retry)
            } finally {
                _uiState.update { it.copy(busyMessage = null) }
            }
            refreshPendingLogs()
        }
    }

    private fun refreshPendingLogs() {
        if (!pendingLogRefresh) return
        pendingLogRefresh = false
        refreshLogsOnly()
    }

    private data class RefreshBundle(
        val status: DaemonStatus,
        val cfg: CredGuardConfig,
        val configLoaded: Boolean,
        val autoAllowed: List<AutoAllowEntry>,
        val rootHints: Map<Int, String>,
        val events: List<EventRecord>,
        val apps: Map<Int, ResolvedAppInfo>,
        val daemonLog: String,
    )

    private companion object {
        const val KEY_INVALID = "invalid_numbers"
        const val KEY_DRAFT = "draft_config_json"
        const val KEY_TAB = "selected_tab"
        const val EXTRA_IS_SENSITIVE = "android.content.extra.IS_SENSITIVE"
    }
}
