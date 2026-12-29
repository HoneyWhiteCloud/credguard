@file:OptIn(ExperimentalLayoutApi::class)

package com.credguard.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.BatterySaver
import androidx.compose.material.icons.rounded.FolderZip
import androidx.compose.material.icons.rounded.HourglassTop
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.NotificationsOff
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.credguard.app.R
import com.credguard.app.data.AppInfoResolver
import com.credguard.app.data.DaemonStatus
import com.credguard.app.data.EventRecord
import com.credguard.app.data.ResolvedAppInfo
import com.credguard.app.data.RootCheck
import com.credguard.app.notify.NotificationHelper
import com.credguard.app.ui.CredGuardUiState
import com.credguard.app.ui.EventFilter
import com.credguard.app.ui.components.AppIconBadge
import com.credguard.app.ui.components.SectionCard
import com.credguard.app.ui.theme.CredGuardTheme
import com.credguard.app.ui.theme.TabularTextStyle
import java.text.SimpleDateFormat
import java.util.Date

@Composable
fun OverviewScreen(
    state: CredGuardUiState,
    listState: LazyListState,
    onFixNotifications: () -> Unit,
    onRetryRoot: () -> Unit,
    onStartOrRestart: () -> Unit,
    onRequestStop: () -> Unit,
    onTestNotify: () -> Unit,
    onResetBaseline: () -> Unit,
    onOptimizeWakeWhitelist: () -> Unit,
    onOpenExportSheet: () -> Unit,
    onOpenLogs: (EventFilter) -> Unit,
    onOpenEvent: (String) -> Unit,
    onOpenPolicy: () -> Unit,
    onOpenScope: () -> Unit,
) {
    val status = state.status
    val idle = state.busyMessage == null && !state.loading
    // The default DaemonStatus is not a measurement. Don't show "stopped", zero alerts or
    // missing kernel features while waiting for root, or after a failed status read.
    val hasStatus = state.rootGranted == true && !state.statusReadFailed &&
        (!state.loading || status.moduleInstalled || status.running)
    val recentCriticals = remember(state.events) {
        state.events.asSequence().filter { it.severity == "critical" && !it.suppressed }.take(3).toList()
    }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "status") {
            when {
                hasStatus -> DaemonCard(status, idle, onStartOrRestart, onRequestStop)
                state.rootChecking -> Notice(
                    title = stringResource(R.string.rd_root_waiting_title),
                    body = stringResource(R.string.rd_root_waiting_body),
                    icon = Icons.Rounded.HourglassTop,
                )
                state.loading -> Notice(
                    title = stringResource(R.string.overview_checking),
                    icon = Icons.Rounded.HourglassTop,
                )
                state.rootGranted != true -> {
                    val title = when (state.rootCheck) {
                        RootCheck.TIMEOUT -> R.string.rd_root_timeout_title
                        RootCheck.UNAVAILABLE -> R.string.rd_root_unavailable_title
                        else -> R.string.banner_no_root_title
                    }
                    Notice(
                        title = stringResource(title),
                        body = stringResource(state.rootIssueBody),
                        error = true,
                        action = stringResource(R.string.rd_action_recheck),
                        enabled = idle,
                        onAction = onRetryRoot,
                    )
                }
                else -> Notice(
                    title = stringResource(R.string.overview_failed),
                    body = stringResource(R.string.overview_failed_body),
                    error = true,
                    action = stringResource(R.string.rd_action_retry),
                    enabled = idle,
                    onAction = onRetryRoot,
                )
            }
        }

        if (hasStatus && !status.moduleInstalled) {
            item(key = "module") {
                Notice(
                    title = stringResource(R.string.banner_no_module_title),
                    body = stringResource(R.string.banner_no_module_body),
                    error = true,
                    action = stringResource(R.string.rd_action_recheck),
                    enabled = idle,
                    onAction = onRetryRoot,
                )
            }
        }
        if (!state.notificationsGranted) {
            item(key = "notifications") {
                Notice(
                    title = stringResource(R.string.banner_no_notif_title),
                    body = stringResource(R.string.banner_no_notif_body),
                    icon = Icons.Rounded.NotificationsOff,
                    action = stringResource(R.string.banner_no_notif_action),
                    onAction = onFixNotifications,
                )
            }
        }
        if (hasStatus && status.moduleInstalled && !state.configLoaded && !state.loading) {
            item(key = "config_error") {
                Notice(
                    title = stringResource(R.string.edit_unavailable),
                    body = stringResource(R.string.edit_unavailable_body),
                    error = true,
                    action = stringResource(R.string.rd_action_retry),
                    enabled = idle,
                    onAction = onRetryRoot,
                )
            }
        }
        if (state.configReady && !status.batteryWhitelisted) {
            item(key = "battery") {
                Notice(
                    title = stringResource(R.string.banner_battery_title),
                    body = stringResource(
                        R.string.overview_wake,
                        state.savedConfig.notifyAppPackage.ifBlank { "com.credguard.app" },
                    ),
                    icon = Icons.Rounded.BatterySaver,
                    action = stringResource(R.string.overview_wake_action),
                    enabled = idle,
                    onAction = onOptimizeWakeWhitelist,
                )
            }
        }
        item(key = "device") { com.credguard.app.ui.components.DeviceGuide(status) }
        if (hasStatus) {
            if (state.logsReadFailed) {
                item(key = "stale") {
                    Notice(
                        title = stringResource(R.string.logs_stale),
                        action = stringResource(R.string.rd_action_retry),
                        enabled = idle && !state.refreshingLogs,
                        onAction = onRetryRoot,
                    )
                }
            }
            item(key = "metrics") {
                SectionCard(title = stringResource(R.string.section_metrics_title)) {
                    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            maxItemsInEachRow = if (maxWidth < 280.dp * LocalDensity.current.fontScale) 1 else 2,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Metric(
                                label = stringResource(R.string.metric_recorded_events),
                                count = status.totalEvents,
                                modifier = Modifier.weight(1f),
                                onClick = { onOpenLogs(EventFilter.ALL) },
                            )
                            Metric(
                                label = stringResource(R.string.metric_critical_alerts),
                                count = status.criticalEvents,
                                highlight = status.criticalEvents > 0,
                                modifier = Modifier.weight(1f),
                                onClick = { onOpenLogs(EventFilter.CRITICAL) },
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    if (state.configReady) {
                        OverviewRow(
                            label = stringResource(R.string.metric_trusted_apps),
                            detail = stringResource(
                                R.string.metric_trusted_value,
                                state.autoAllowedEntries.size,
                                state.savedConfig.allowedEscalationUids.size,
                            ),
                            onClick = onOpenPolicy,
                        )
                    }
                    if (state.appPrefs.appearance.expertMode) OverviewRow(
                        label = stringResource(R.string.metric_baseline_files),
                        detail = stringResource(R.string.metric_baseline_value, status.baselineCount),
                        enabled = state.configReady && state.appPrefs.appearance.expertMode,
                        onClick = onOpenPolicy,
                    )
                }
            }

            item(key = "alerts") {
                SectionCard(title = stringResource(R.string.section_recent_crit_title)) {
                    if (recentCriticals.isEmpty()) {
                        Text(
                            text = stringResource(R.string.overview_empty),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        recentCriticals.forEachIndexed { index, event ->
                            if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            RecentAlert(event, event.oldUid?.let { state.resolvedApps[it] }, onOpenEvent)
                        }
                    }
                    TextButton(
                        onClick = { onOpenLogs(EventFilter.CRITICAL) },
                        modifier = Modifier.align(Alignment.End),
                    ) {
                        Text(stringResource(R.string.action_view_all))
                        Chevron()
                    }
                }
            }

            item(key = "diagnostics") {
                SectionCard(title = stringResource(R.string.overview_diagnostics)) {
                    OverviewRow(
                        label = stringResource(R.string.btn_test_notify),
                        icon = Icons.Rounded.NotificationsActive,
                        enabled = idle && status.moduleInstalled,
                        onClick = onTestNotify,
                    )
                    OverviewRow(
                        label = stringResource(R.string.btn_export_diagnostics),
                        icon = Icons.Rounded.FolderZip,
                        enabled = idle,
                        onClick = onOpenExportSheet,
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    OverviewRow(
                        label = stringResource(R.string.btn_reset_baseline),
                        detail = stringResource(R.string.overview_rebuild_note),
                        icon = Icons.Rounded.Restore,
                        enabled = idle && status.moduleInstalled,
                        onClick = onResetBaseline,
                    )
                }
            }

            if (state.appPrefs.appearance.expertMode) item(key = "environment") {
                SectionCard(title = stringResource(R.string.section_env_title)) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        EnvironmentValue("bpffs", status.bpffs)
                        EnvironmentValue("tracefs", status.tracefs)
                        EnvironmentValue("BTF", status.btf)
                        EnvironmentValue(stringResource(R.string.env_notif_perm), state.notificationsGranted)
                        EnvironmentValue(stringResource(R.string.env_battery_opt), status.batteryWhitelisted)
                    }
                    if (status.running) {
                        EnvironmentValue(stringResource(R.string.cg_freezer), status.cgroupV2 == "/")
                        Spacer(Modifier.height(12.dp))
                        val locale = LocalLocale.current.platformLocale
                        val rss = status.rssKb?.let { String.format(locale, "%.1f MiB", it / 1024.0) }
                        Text(
                            text = "RSS ${rss ?: "—"}  ·  OOM ${status.oomScoreAdj ?: "—"}\ncgroup ${status.cgroupV2 ?: "—"}",
                            style = MaterialTheme.typography.bodyMedium.merge(TabularTextStyle),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    if (state.configReady) {
                        OverviewRow(
                            label = stringResource(R.string.env_enhanced_mode),
                            detail = stringResource(if (state.savedConfig.enhancedMode) R.string.env_yes else R.string.env_no),
                            onClick = onOpenScope,
                        )
                    }
                    OverviewRow(
                        label = stringResource(R.string.env_sysctl_hardening),
                        detail = stringResource(if (status.hardeningEnabled) R.string.env_yes else R.string.env_no),
                        enabled = state.configReady,
                        onClick = onOpenScope,
                    )
                }
            }
        }
    }
}

@Composable
private fun DaemonCard(
    status: DaemonStatus,
    idle: Boolean,
    onStartOrRestart: () -> Unit,
    onRequestStop: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val running = status.running
    val selinuxWarning = status.selinuxMode.equals("Permissive", true) ||
        status.selinuxMode.equals("Disabled", true)
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = colors.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier.size(48.dp)
                        .background(if (running) colors.primaryContainer else colors.errorContainer, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = if (running) Icons.Rounded.Shield else Icons.Rounded.WarningAmber,
                        contentDescription = null,
                        tint = if (running) colors.onPrimaryContainer else colors.onErrorContainer,
                        modifier = Modifier.size(26.dp),
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = stringResource(if (running) R.string.overview_running else R.string.hero_stopped),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.semantics {
                            heading()
                            liveRegion = LiveRegionMode.Polite
                        },
                    )
                    val version = listOfNotNull(status.moduleVersion, status.pid?.let { "PID $it" }).joinToString(" · ")
                    if (version.isNotBlank()) {
                        Text(
                            text = version,
                            style = MaterialTheme.typography.bodySmall.merge(TabularTextStyle),
                            color = colors.onSurfaceVariant,
                        )
                    }
                }
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (running || status.attachedProbes > 0) {
                    Text(
                        text = when {
                            !running -> stringResource(R.string.overview_probes, status.attachedProbes)
                            status.attachedProbes == 0 -> stringResource(R.string.overview_no_probes)
                            else -> stringResource(R.string.hero_probes_count, status.attachedProbes)
                        },
                        style = MaterialTheme.typography.labelLarge.merge(TabularTextStyle),
                        color = if (running && status.attachedProbes == 0) colors.error else colors.primary,
                    )
                }
                Text(
                    text = stringResource(R.string.hero_selinux_badge, status.selinuxMode),
                    style = MaterialTheme.typography.labelLarge,
                    color = if (selinuxWarning) colors.error else colors.onSurfaceVariant,
                    fontWeight = if (selinuxWarning) FontWeight.Bold else FontWeight.Medium,
                )
            }

            if (running) {
                BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        maxItemsInEachRow = if (maxWidth < 256.dp * LocalDensity.current.fontScale) 1 else 2,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        FilledTonalButton(
                            onClick = onStartOrRestart,
                            enabled = idle && status.moduleInstalled,
                            modifier = Modifier.weight(1f),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                        ) {
                            Icon(Icons.Rounded.RestartAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.btn_restart_daemon))
                        }
                        OutlinedButton(
                            onClick = onRequestStop,
                            enabled = idle,
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.error),
                            modifier = Modifier.weight(1f),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                        ) {
                            Icon(Icons.Rounded.Stop, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.btn_stop_daemon))
                        }
                    }
                }
            } else if (status.moduleInstalled) {
                Button(onClick = onStartOrRestart, enabled = idle, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.btn_start_daemon))
                }
            }
        }
    }
}

@Composable
private fun Notice(
    title: String,
    body: String? = null,
    icon: ImageVector = Icons.Rounded.WarningAmber,
    error: Boolean = false,
    action: String? = null,
    enabled: Boolean = true,
    onAction: (() -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = if (error) colors.errorContainer else colors.surfaceContainerLow,
        contentColor = if (error) colors.onErrorContainer else colors.onSurface,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, contentDescription = null, modifier = Modifier.size(22.dp))
                Spacer(Modifier.width(10.dp))
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.semantics {
                        heading()
                        liveRegion = LiveRegionMode.Polite
                    },
                )
            }
            if (body != null) {
                Spacer(Modifier.height(6.dp))
                Text(text = body, style = MaterialTheme.typography.bodyMedium)
            }
            if (action != null && onAction != null) {
                Spacer(Modifier.height(8.dp))
                FilledTonalButton(onClick = onAction, enabled = enabled, modifier = Modifier.align(Alignment.End)) {
                    Text(action)
                }
            }
        }
    }
}

@Composable
private fun Metric(
    label: String,
    count: Int,
    modifier: Modifier = Modifier,
    highlight: Boolean = false,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        color = if (highlight) colors.errorContainer else colors.surfaceContainer,
        contentColor = if (highlight) colors.onErrorContainer else colors.onSurface,
        modifier = modifier,
    ) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = count.toString(),
                    style = MaterialTheme.typography.headlineSmall.merge(TabularTextStyle),
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                Chevron()
            }
            Text(text = label, style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
private fun OverviewRow(
    label: String,
    detail: String? = null,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val textColor = if (enabled) colors.onSurface else colors.onSurface.copy(alpha = 0.38f)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .heightIn(min = 48.dp)
            .padding(horizontal = 4.dp, vertical = 10.dp),
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = if (enabled) colors.primary else textColor)
        }
        FlowRow(
            modifier = Modifier.weight(1f),
            maxItemsInEachRow = if (icon != null) 1 else 2,
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.spacedBy(2.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyLarge,
                color = textColor,
                modifier = Modifier.padding(end = 8.dp),
            )
            if (detail != null) {
                Text(
                    text = detail,
                    style = MaterialTheme.typography.bodyMedium.merge(TabularTextStyle),
                    color = if (enabled) colors.onSurfaceVariant else textColor,
                )
            }
        }
        if (enabled) Chevron()
    }
}

@Composable
private fun Chevron() {
    Icon(
        imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
        contentDescription = null,
        modifier = Modifier.size(20.dp),
    )
}

@Composable
private fun EnvironmentValue(label: String, available: Boolean) {
    val value = stringResource(if (available) R.string.env_yes else R.string.env_no)
    Text(
        text = "$label · $value",
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier
            .background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(8.dp))
            .padding(horizontal = 10.dp, vertical = 6.dp),
    )
}

@Composable
private fun RecentAlert(
    event: EventRecord,
    resolved: ResolvedAppInfo?,
    onOpenEvent: (String) -> Unit,
) {
    val app = resolved ?: event.oldUid?.let { AppInfoResolver.getCachedInfo(it) }
    val icon = event.oldUid?.let { AppInfoResolver.getIcon(it) }
    val context = LocalContext.current
    val locale = LocalLocale.current.platformLocale
    val title = remember(context, locale, event) {
        NotificationHelper.localizeTitle(
            context, event.event, event.event, event.reason, event.oldUid, event.newUid,
            event.integrity?.path ?: event.auxPath,
        )
    }
    val time = remember(event.unixTsMs, locale) {
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss", locale).format(Date(event.unixTsMs))
    }
    val summary = listOfNotNull(
        app?.label,
        event.comm,
        event.pid?.let { "PID $it" },
        if (event.isEscalation && event.oldUid != null && event.newUid != null) null else {
            listOfNotNull(event.oldUid, event.newUid).takeIf { it.isNotEmpty() }?.joinToString(" → ", prefix = "UID ")
        },
        event.reason?.takeUnless { title.contains(it) },
        event.integrity?.path?.takeUnless { title.contains(it) },
    ).joinToString(" · ")
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(role = Role.Button, onClickLabel = stringResource(R.string.rd_a11y_open_event)) {
                onOpenEvent(event.key)
            }
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        AppIconBadge(info = app, icon = icon, size = 36.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.error,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            if (summary.isNotBlank()) {
                Text(
                    text = summary,
                    style = MaterialTheme.typography.bodySmall.merge(TabularTextStyle),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = time,
                style = MaterialTheme.typography.labelMedium.merge(TabularTextStyle),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Chevron()
    }
}

@Preview(showBackground = true, name = "Overview Screen Light")
@Preview(showBackground = true, name = "Overview Screen Dark", uiMode = android.content.res.Configuration.UI_MODE_NIGHT_YES)
@Preview(showBackground = true, name = "Overview narrow", widthDp = 320, fontScale = 1.5f, locale = "en")
@Composable
fun OverviewScreenPreview() {
    val sampleState = CredGuardUiState(
        showSplash = false,
        rootGranted = true,
        configLoaded = true,
        notificationsGranted = true,
        loading = false,
        status = DaemonStatus(
            running = true,
            pid = 2831,
            moduleInstalled = true,
            batteryWhitelisted = true,
            selinuxMode = "Enforcing",
            moduleVersion = stringResource(R.string.app_version_badge),
            totalEvents = 142,
            criticalEvents = 1,
            baselineCount = 28,
            attachedProbes = 12,
        ),
        events = listOf(
            EventRecord(
                unixTsMs = System.currentTimeMillis() - 120000,
                severity = "critical",
                event = "uid_escalation",
                comm = "su",
                rawJson = "{}",
                oldUid = 10182,
                newUid = 0,
            ),
        ),
        resolvedApps = mapOf(
            10182 to ResolvedAppInfo(
                uid = 10182,
                label = "Termux",
                packageName = "com.termux",
                isSystem = false,
            ),
        ),
    )
    OverviewPreviewContent(sampleState)
}

@Preview(showBackground = true, name = "Overview root denied", widthDp = 320, fontScale = 1.5f, locale = "zh-rCN")
@Composable
private fun OverviewRootDeniedPreview() {
    OverviewPreviewContent(CredGuardUiState(rootGranted = false, loading = false, notificationsGranted = false))
}

@Composable
private fun OverviewPreviewContent(state: CredGuardUiState) {
    CredGuardTheme(dynamicColor = false) {
        Surface {
            OverviewScreen(
                state = state,
                listState = rememberLazyListState(),
                onFixNotifications = {},
                onRetryRoot = {},
                onStartOrRestart = {},
                onRequestStop = {},
                onTestNotify = {},
                onResetBaseline = {},
                onOptimizeWakeWhitelist = {},
                onOpenExportSheet = {},
                onOpenLogs = {},
                onOpenEvent = {},
                onOpenPolicy = {},
                onOpenScope = {},
            )
        }
    }
}

