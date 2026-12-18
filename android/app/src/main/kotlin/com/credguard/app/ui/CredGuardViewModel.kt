package com.credguard.app.ui

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.credguard.app.data.AppInfoResolver
import com.credguard.app.data.CredGuardConfig
import com.credguard.app.data.CredGuardRepository
import com.credguard.app.data.DaemonStatus
import com.credguard.app.data.EventRecord
import com.credguard.app.data.MainTab
import com.credguard.app.data.PresetId
import com.credguard.app.data.ResolvedAppInfo
import com.credguard.app.data.RootShell
import com.credguard.app.data.applyPreset
import com.credguard.app.notify.NotificationHelper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class EventFilter(val label: String) {
    ALL("全部"),
    CRITICAL("仅高危"),
    INFO("常规 info"),
    SUPPRESSED("已放行"),
}

enum class LogSourceTab(val label: String) {
    EVENTS("事件"),
    BY_APP("按应用"),
    DAEMON("守护日志"),
}

data class CredGuardUiState(
    val selectedTab: MainTab = MainTab.OVERVIEW,
    val logSource: LogSourceTab = LogSourceTab.EVENTS,
    val showSplash: Boolean = true,
    val showClearEventsDialog: Boolean = false,
    val rootGranted: Boolean? = null,
    val notificationsGranted: Boolean = true,
    val loading: Boolean = true,
    val busyMessage: String? = null,
    val status: DaemonStatus = DaemonStatus(),
    val savedConfig: CredGuardConfig = CredGuardConfig(),
    val draftConfig: CredGuardConfig = CredGuardConfig(),
    val events: List<EventRecord> = emptyList(),
    val resolvedApps: Map<Int, ResolvedAppInfo> = emptyMap(),
    val daemonLog: String = "",
    val eventFilter: EventFilter = EventFilter.ALL,
    val hideSuppressed: Boolean = false,
    val searchQuery: String = "",
    val snackbarMessage: String? = null,
) {
    val isDirty: Boolean
        get() = savedConfig != draftConfig
}

class CredGuardViewModel(application: Application) : AndroidViewModel(application) {
    private val _uiState = MutableStateFlow(CredGuardUiState())
    val uiState: StateFlow<CredGuardUiState> = _uiState.asStateFlow()

    init {
        NotificationHelper.ensureChannels(application)
        refreshNotificationPermission()
        refreshAll()
    }

    fun dismissSplash() {
        _uiState.update { it.copy(showSplash = false) }
    }

    fun setShowClearEventsDialog(show: Boolean) {
        _uiState.update { it.copy(showClearEventsDialog = show) }
    }

    fun selectTab(tab: MainTab) {
        _uiState.update { it.copy(selectedTab = tab) }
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
        _uiState.update { it.copy(snackbarMessage = null) }
    }

    fun refreshNotificationPermission() {
        val granted = NotificationHelper.hasPostNotificationPermission(getApplication())
        _uiState.update { it.copy(notificationsGranted = granted) }
    }

    fun refreshAll(preserveDraftIfDirty: Boolean = true) {
        viewModelScope.launch {
            _uiState.update { it.copy(loading = true) }
            refreshNotificationPermission()
            val rootOk = RootShell.hasRoot()
            if (!rootOk) {
                _uiState.update {
                    it.copy(
                        rootGranted = false,
                        loading = false,
                        snackbarMessage = "未获得 Root 权限，请在管理器中为 CredGuard 授权",
                    )
                }
                return@launch
            }

            runCatching {
                val status = CredGuardRepository.fetchStatus()
                val cfg = if (status.moduleInstalled) {
                    runCatching { CredGuardRepository.fetchConfig() }.getOrDefault(CredGuardConfig())
                } else {
                    CredGuardConfig()
                }
                val events = CredGuardRepository.fetchEvents()
                val apps = AppInfoResolver.resolveAll(
                    getApplication(),
                    events.mapNotNull { it.oldUid },
                )
                val daemonLog = CredGuardRepository.fetchDaemonLog()
                RefreshBundle(status, cfg, events, apps, daemonLog)
            }.onSuccess { bundle ->
                _uiState.update { prev ->
                    val nextDraft = if (preserveDraftIfDirty && prev.isDirty) prev.draftConfig else bundle.cfg
                    prev.copy(
                        rootGranted = true,
                        loading = false,
                        status = bundle.status,
                        savedConfig = bundle.cfg,
                        draftConfig = nextDraft,
                        events = bundle.events,
                        resolvedApps = prev.resolvedApps + bundle.apps,
                        daemonLog = bundle.daemonLog,
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        rootGranted = true,
                        loading = false,
                        snackbarMessage = "刷新失败: ${err.message ?: err}",
                    )
                }
            }
        }
    }

    fun refreshLogsOnly() {
        viewModelScope.launch {
            runCatching {
                val status = CredGuardRepository.fetchStatus()
                val events = CredGuardRepository.fetchEvents()
                val apps = AppInfoResolver.resolveAll(
                    getApplication(),
                    events.mapNotNull { it.oldUid },
                )
                val daemonLog = CredGuardRepository.fetchDaemonLog()
                RefreshBundle(status, _uiState.value.savedConfig, events, apps, daemonLog)
            }.onSuccess { bundle ->
                _uiState.update { prev ->
                    prev.copy(
                        status = bundle.status,
                        events = bundle.events,
                        resolvedApps = prev.resolvedApps + bundle.apps,
                        daemonLog = bundle.daemonLog,
                    )
                }
            }.onFailure { err ->
                showSnackbar("日志刷新失败: ${err.message ?: err}")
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
        showSnackbar("已还原为已保存配置")
    }

    fun saveDraft() {
        val draft = _uiState.value.draftConfig
        runBusy("正在保存配置并重载守护进程...") {
            CredGuardRepository.saveConfigAndReload(draft)
            val saved = CredGuardRepository.fetchConfig()
            val status = CredGuardRepository.fetchStatus()
            val daemonLog = CredGuardRepository.fetchDaemonLog()
            _uiState.update {
                it.copy(
                    savedConfig = saved,
                    draftConfig = saved,
                    status = status,
                    daemonLog = daemonLog,
                    snackbarMessage = "配置已写入 config.toml 并重载",
                )
            }
        }
    }

    fun quickAllowUid(uid: Int) {
        val current = _uiState.value.draftConfig
        if (uid in current.allowedEscalationUids) {
            showSnackbar("UID $uid 已在提权白名单中")
            return
        }
        updateDraft { cfg ->
            cfg.copy(allowedEscalationUids = (cfg.allowedEscalationUids + uid).distinct())
        }
        showSnackbar("已将 UID $uid 加入提权白名单草稿，点击「保存并重载」生效")
    }

    fun startOrRestartDaemon() {
        runBusy("正在启动/重启 CredGuard 守护进程...") {
            CredGuardRepository.startOrRestartDaemon()
            val status = CredGuardRepository.fetchStatus()
            val daemonLog = CredGuardRepository.fetchDaemonLog()
            _uiState.update {
                it.copy(
                    status = status,
                    daemonLog = daemonLog,
                    snackbarMessage = if (status.running) "守护进程已启动 (PID ${status.pid})" else "未检测到运行中进程",
                )
            }
        }
    }

    fun stopDaemon() {
        runBusy("正在停止 CredGuard 守护进程...") {
            CredGuardRepository.stopDaemon()
            val status = CredGuardRepository.fetchStatus()
            val daemonLog = CredGuardRepository.fetchDaemonLog()
            _uiState.update {
                it.copy(
                    status = status,
                    daemonLog = daemonLog,
                    snackbarMessage = "守护进程已停止",
                )
            }
        }
    }

    fun sendTestNotification() {
        runBusy("正在触发全链路测试通知...") {
            val detail = CredGuardRepository.sendTestNotification()
            showSnackbar("测试通知结果: $detail")
        }
    }

    fun resetBaseline() {
        runBusy("正在重建 SHA-256 基线并重载...") {
            CredGuardRepository.resetBaseline()
            val status = CredGuardRepository.fetchStatus()
            val daemonLog = CredGuardRepository.fetchDaemonLog()
            _uiState.update {
                it.copy(
                    status = status,
                    daemonLog = daemonLog,
                    snackbarMessage = "文件基线已重建（${status.baselineCount} 个文件）",
                )
            }
        }
    }

    fun optimizeWakeWhitelist() {
        val pkg = _uiState.value.savedConfig.notifyAppPackage.ifBlank { "com.credguard.app" }
        runBusy("正在配置 Doze / 后台唤醒白名单...") {
            CredGuardRepository.optimizeWakeWhitelist(pkg)
            val status = CredGuardRepository.fetchStatus()
            _uiState.update {
                it.copy(
                    status = status,
                    snackbarMessage = if (status.batteryWhitelisted) {
                        "已加入电池优化与后台唤醒白名单"
                    } else {
                        "已应用 AppOps 与 active 待机桶优化"
                    },
                )
            }
        }
    }

    fun toggleHardening(enable: Boolean) {
        runBusy(if (enable) "正在应用 sysctl 攻击面收敛..." else "正在取消开机 sysctl 收敛标记...") {
            CredGuardRepository.toggleHardening(enable)
            val status = CredGuardRepository.fetchStatus()
            _uiState.update {
                it.copy(
                    status = status,
                    snackbarMessage = if (enable) "已开启攻击面收敛 (sysctl 已应用)" else "已取消 enable_hardening（重启恢复默认 sysctl）",
                )
            }
        }
    }

    fun clearEvents() {
        _uiState.update { it.copy(showClearEventsDialog = false) }
        runBusy("正在清空事件日志...") {
            CredGuardRepository.clearEvents()
            val status = CredGuardRepository.fetchStatus()
            _uiState.update {
                it.copy(
                    status = status,
                    events = emptyList(),
                    snackbarMessage = "已清空 events.jsonl",
                )
            }
        }
    }

    fun copyToClipboard(label: String, text: String) {
        val cm = getApplication<Application>().getSystemService(ClipboardManager::class.java)
        cm?.setPrimaryClip(ClipData.newPlainText(label, text))
        showSnackbar("已复制到剪贴板")
    }

    fun showSnackbar(msg: String) {
        _uiState.update { it.copy(snackbarMessage = msg) }
    }

    private fun runBusy(message: String, block: suspend () -> Unit) {
        viewModelScope.launch {
            _uiState.update { it.copy(busyMessage = message) }
            runCatching { block() }
                .onFailure { err ->
                    showSnackbar(err.message ?: "操作失败")
                }
            _uiState.update { it.copy(busyMessage = null) }
        }
    }

    private data class RefreshBundle(
        val status: DaemonStatus,
        val cfg: CredGuardConfig,
        val events: List<EventRecord>,
        val apps: Map<Int, ResolvedAppInfo>,
        val daemonLog: String,
    )
}
