@file:OptIn(ExperimentalLayoutApi::class)

package com.credguard.app.ui.screens

import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.foundation.lazy.rememberLazyListState
import com.credguard.app.ui.theme.CredGuardTheme
import com.credguard.app.data.DaemonStatus
import com.credguard.app.data.EventRecord
import com.credguard.app.data.ResolvedAppInfo
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.FolderZip
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.NotificationsOff
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.credguard.app.R
import com.credguard.app.data.AppInfoResolver
import com.credguard.app.data.RootCheck
import com.credguard.app.ui.CredGuardUiState
import com.credguard.app.ui.EventFilter
import com.credguard.app.ui.components.AppIconBadge
import com.credguard.app.ui.components.PulsingStatusDot
import com.credguard.app.ui.components.SectionCard
import com.credguard.app.ui.components.pressScale
import com.credguard.app.ui.theme.TabularTextStyle
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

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
    val selinuxOk = status.selinuxMode.equals("Enforcing", ignoreCase = true)
    val recentCriticals = state.events.filter { it.severity == "critical" && !it.suppressed }.take(3)

    val heroBg by animateColorAsState(
        targetValue = if (status.running) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.errorContainer
        },
        animationSpec = tween(320),
        label = "hero_bg",
    )

    val animTotalEvents by animateIntAsState(status.totalEvents, tween(360), label = "total_ev")
    val animCriticalEvents by animateIntAsState(status.criticalEvents, tween(360), label = "crit_ev")
    val animBaselineCount by animateIntAsState(status.baselineCount, tween(360), label = "base_cnt")
    val animAttachedProbes by animateIntAsState(status.attachedProbes, tween(360), label = "probes_cnt")

    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { Spacer(modifier = Modifier.height(4.dp)) }

        item {
            AnimatedVisibility(
                visible = state.rootChecking,
                enter = fadeIn(tween(220)) + expandVertically(),
                exit = fadeOut(tween(160)) + shrinkVertically(),
            ) {
                BannerCard(
                    title = stringResource(R.string.rd_root_waiting_title),
                    body = stringResource(R.string.rd_root_waiting_body),
                    isError = false,
                )
            }
        }

        item {
            AnimatedVisibility(
                visible = state.rootGranted == false || (state.rootGranted == true && !status.moduleInstalled && !state.loading),
                enter = fadeIn(tween(220)) + expandVertically(),
                exit = fadeOut(tween(160)) + shrinkVertically(),
            ) {
                if (state.rootGranted == false) {
                    val (titleRes, bodyRes) = when (state.rootCheck) {
                        RootCheck.TIMEOUT -> R.string.rd_root_timeout_title to R.string.rd_root_timeout_body
                        RootCheck.UNAVAILABLE -> R.string.rd_root_unavailable_title to R.string.rd_root_unavailable_body
                        else -> R.string.banner_no_root_title to R.string.rd_root_denied_body
                    }
                    BannerCard(
                        title = stringResource(titleRes),
                        body = stringResource(bodyRes),
                        isError = true,
                        actionLabel = stringResource(R.string.rd_action_recheck),
                        onAction = onRetryRoot,
                    )
                } else {
                    BannerCard(
                        title = stringResource(R.string.banner_no_module_title),
                        body = stringResource(R.string.banner_no_module_body),
                        isError = true,
                    )
                }
            }
        }

        item {
            AnimatedVisibility(
                visible = !state.notificationsGranted,
                enter = fadeIn(tween(220)) + expandVertically(),
                exit = fadeOut(tween(160)) + shrinkVertically(),
            ) {
                BannerCard(
                    title = stringResource(R.string.banner_no_notif_title),
                    body = stringResource(R.string.banner_no_notif_body),
                    isError = false,
                    actionLabel = stringResource(R.string.banner_no_notif_action),
                    onAction = onFixNotifications,
                )
            }
        }

        item {
            AnimatedVisibility(
                visible = state.rootGranted == true && status.moduleInstalled && !status.batteryWhitelisted,
                enter = fadeIn(tween(220)) + expandVertically(),
                exit = fadeOut(tween(160)) + shrinkVertically(),
            ) {
                BannerCard(
                    title = stringResource(R.string.banner_battery_title),
                    body = stringResource(R.string.banner_battery_body),
                    isError = false,
                    actionLabel = stringResource(R.string.banner_battery_action),
                    onAction = onOptimizeWakeWhitelist,
                )
            }
        }

        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(containerColor = heroBg),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(Color.White.copy(alpha = 0.08f), Color.Transparent),
                            ),
                        ),
                ) {
                    Column(modifier = Modifier.padding(18.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(
                                    imageVector = if (status.running) Icons.Rounded.Shield else Icons.Rounded.WarningAmber,
                                    contentDescription = null,
                                    modifier = Modifier.size(28.dp),
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Column {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            text = stringResource(
                                                if (status.running) R.string.hero_running else R.string.hero_stopped,
                                            ),
                                            style = MaterialTheme.typography.titleLarge,
                                            fontWeight = FontWeight.Bold,
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        PulsingStatusDot(active = status.running)
                                    }
                                    Text(
                                        text = buildString {
                                            append(status.moduleVersion ?: stringResource(R.string.hero_module_missing))
                                            status.pid?.let { append(" · PID $it") }
                                        },
                                        style = MaterialTheme.typography.bodySmall.merge(TabularTextStyle),
                                    )
                                }
                            }

                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = if (selinuxOk) {
                                    MaterialTheme.colorScheme.secondaryContainer
                                } else {
                                    MaterialTheme.colorScheme.error
                                },
                            ) {
                                Text(
                                    text = stringResource(R.string.hero_selinux_badge, status.selinuxMode),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (selinuxOk) {
                                        MaterialTheme.colorScheme.onSecondaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onError
                                    },
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(14.dp))

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            HeroBadge(
                                label = "RSS ${status.rssKb?.let { String.format(Locale.US, "%.1f MB", it / 1024.0) } ?: "—"}",
                            )
                            HeroBadge(label = "OOM ${status.oomScoreAdj ?: "—"}")
                            HeroBadge(label = "cgroup ${status.cgroupV2 ?: "—"}")
                            HeroBadge(label = stringResource(R.string.hero_probes_count, animAttachedProbes))
                        }
                    }
                }
            }
        }

        item {
            SectionCard(
                title = stringResource(R.string.section_control_title),
                subtitle = stringResource(R.string.section_control_subtitle),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = onStartOrRestart,
                        enabled = state.busyMessage == null,
                        modifier = Modifier.weight(1f).pressScale(state.busyMessage == null),
                    ) {
                        Icon(
                            imageVector = if (status.running) Icons.Rounded.RestartAlt else Icons.Rounded.PlayArrow,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            stringResource(
                                if (status.running) R.string.btn_restart_daemon else R.string.btn_start_daemon,
                            ),
                        )
                    }

                    OutlinedButton(
                        onClick = onRequestStop,
                        enabled = state.busyMessage == null && status.running,
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = MaterialTheme.colorScheme.error,
                        ),
                        modifier = Modifier.weight(1f).pressScale(state.busyMessage == null && status.running),
                    ) {
                        Icon(Icons.Rounded.Stop, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(stringResource(R.string.btn_stop_daemon))
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilledTonalButton(
                        onClick = onTestNotify,
                        enabled = state.busyMessage == null,
                        modifier = Modifier.weight(1f).pressScale(state.busyMessage == null),
                    ) {
                        Icon(Icons.Rounded.NotificationsActive, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(stringResource(R.string.btn_test_notify), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }

                    FilledTonalButton(
                        onClick = onOpenExportSheet,
                        enabled = state.busyMessage == null,
                        modifier = Modifier.weight(1f).pressScale(state.busyMessage == null),
                    ) {
                        Icon(Icons.Rounded.FolderZip, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(stringResource(R.string.btn_export_diagnostics), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }

                Spacer(modifier = Modifier.height(6.dp))

                OutlinedButton(
                    onClick = onResetBaseline,
                    enabled = state.busyMessage == null,
                    modifier = Modifier.fillMaxWidth().pressScale(state.busyMessage == null),
                ) {
                    Text(stringResource(R.string.btn_reset_baseline))
                }
            }
        }

        item {
            SectionCard(title = stringResource(R.string.section_metrics_title)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    MetricBox(
                        label = stringResource(R.string.metric_recorded_events),
                        value = animTotalEvents.toString(),
                        onClick = { onOpenLogs(EventFilter.ALL) },
                        modifier = Modifier.weight(1f),
                    )
                    MetricBox(
                        label = stringResource(R.string.metric_critical_alerts),
                        value = animCriticalEvents.toString(),
                        highlightError = status.criticalEvents > 0,
                        onClick = { onOpenLogs(EventFilter.CRITICAL) },
                        modifier = Modifier.weight(1f),
                    )
                }
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    MetricBox(
                        label = stringResource(R.string.metric_trusted_apps),
                        value = stringResource(
                            R.string.metric_trusted_value,
                            state.autoAllowedEntries.size,
                            state.savedConfig.allowedEscalationUids.size,
                        ),
                        compact = true,
                        onClick = onOpenPolicy,
                        modifier = Modifier.weight(1f),
                    )
                    MetricBox(
                        label = stringResource(R.string.metric_baseline_files),
                        value = stringResource(R.string.metric_baseline_value, animBaselineCount),
                        compact = true,
                        onClick = onOpenPolicy,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        item {
            SectionCard(title = stringResource(R.string.section_env_title)) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    EnvStatusPill("bpffs", status.bpffs)
                    EnvStatusPill("tracefs", status.tracefs)
                    EnvStatusPill("BTF", status.btf)
                    EnvStatusPill(
                        label = stringResource(R.string.env_enhanced_mode),
                        ok = state.savedConfig.enhancedMode,
                        neutralWhenOff = true,
                        onClick = onOpenScope,
                    )
                    EnvStatusPill(
                        label = stringResource(R.string.env_sysctl_hardening),
                        ok = status.hardeningEnabled,
                        neutralWhenOff = true,
                        onClick = onOpenScope,
                    )
                    EnvStatusPill(
                        label = stringResource(R.string.env_notif_perm),
                        ok = state.notificationsGranted,
                        onClick = if (!state.notificationsGranted) onFixNotifications else null,
                    )
                    EnvStatusPill(
                        label = stringResource(R.string.env_battery_opt),
                        ok = status.batteryWhitelisted,
                        onClick = if (!status.batteryWhitelisted) onOptimizeWakeWhitelist else null,
                    )
                }
            }
        }

        item {
            SectionCard(
                title = stringResource(R.string.section_recent_crit_title),
                subtitle = if (recentCriticals.isEmpty()) {
                    stringResource(R.string.section_recent_crit_empty_sub)
                } else {
                    stringResource(R.string.section_recent_crit_count_sub, recentCriticals.size)
                },
                trailing = {
                    TextButton(onClick = { onOpenLogs(EventFilter.CRITICAL) }) {
                        Text(stringResource(R.string.action_view_all))
                    }
                },
            ) {
                if (recentCriticals.isEmpty()) {
                    Text(
                        text = stringResource(R.string.section_recent_crit_empty_body),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    recentCriticals.forEachIndexed { idx, ev ->
                        if (idx > 0) Spacer(modifier = Modifier.height(8.dp))
                        val appInfo = ev.oldUid?.let { state.resolvedApps[it] ?: AppInfoResolver.getCachedInfo(it) }
                        val icon = ev.oldUid?.let { AppInfoResolver.getIcon(it) }
                        val shape = RoundedCornerShape(12.dp)
                        Surface(
                            shape = shape,
                            color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(shape)
                                .pressScale()
                                .clickable(onClickLabel = stringResource(R.string.rd_a11y_open_event)) { onOpenEvent(ev.key) },
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                AppIconBadge(info = appInfo, icon = icon, size = 28.dp)
                                Spacer(modifier = Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            text = ev.event,
                                            style = MaterialTheme.typography.labelLarge,
                                            color = MaterialTheme.colorScheme.error,
                                            fontWeight = FontWeight.Bold,
                                        )
                                        Text(
                                            text = formatShortTime(ev.unixTsMs),
                                            style = MaterialTheme.typography.labelSmall.merge(TabularTextStyle),
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    val summary = buildString {
                                        appInfo?.let { append("${it.label} · ") }
                                        ev.reason?.let { append("$it · ") }
                                        ev.pid?.let { append("PID $it (${ev.comm ?: "?"}) UID ${ev.oldUid}→${ev.newUid}") }
                                        ev.integrity?.let { append(it.path) }
                                    }
                                    if (summary.isNotEmpty()) {
                                        Spacer(modifier = Modifier.height(2.dp))
                                        Text(
                                            text = summary,
                                            style = MaterialTheme.typography.bodySmall.merge(TabularTextStyle),
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        item { Spacer(modifier = Modifier.height(16.dp)) }
    }
}

@Composable
private fun BannerCard(
    title: String,
    body: String,
    isError: Boolean,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (isError) {
                MaterialTheme.colorScheme.errorContainer
            } else {
                MaterialTheme.colorScheme.tertiaryContainer
            },
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = if (isError) Icons.Rounded.WarningAmber else Icons.Rounded.NotificationsOff,
                contentDescription = null,
                modifier = Modifier.size(24.dp),
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(text = title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(text = body, style = MaterialTheme.typography.bodySmall)
            }
            if (actionLabel != null && onAction != null) {
                TextButton(onClick = onAction) {
                    Text(actionLabel)
                }
            }
        }
    }
}

@Composable
private fun HeroBadge(label: String) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.72f),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium.merge(TabularTextStyle),
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}

@Composable
private fun MetricBox(
    label: String,
    value: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    highlightError: Boolean = false,
    compact: Boolean = false,
) {
    val shape = RoundedCornerShape(14.dp)
    Surface(
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = modifier
            .clip(shape)
            .pressScale()
            .clickable(onClick = onClick),
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = value,
                style = (if (compact) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleLarge)
                    .merge(TabularTextStyle),
                fontWeight = FontWeight.Bold,
                color = if (highlightError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun EnvStatusPill(
    label: String,
    ok: Boolean,
    neutralWhenOff: Boolean = false,
    onClick: (() -> Unit)? = null,
) {
    val shape = RoundedCornerShape(10.dp)
    val bg = when {
        ok -> MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f)
        neutralWhenOff -> MaterialTheme.colorScheme.surfaceContainer
        else -> MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.7f)
    }
    val iconTint = when {
        ok -> MaterialTheme.colorScheme.primary
        neutralWhenOff -> MaterialTheme.colorScheme.onSurfaceVariant
        else -> MaterialTheme.colorScheme.tertiary
    }
    val baseModifier = if (onClick != null) {
        Modifier.clip(shape).clickable(onClick = onClick)
    } else {
        Modifier
    }
    Surface(
        shape = shape,
        color = bg,
        modifier = baseModifier,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Icon(
                imageVector = if (ok) Icons.Rounded.CheckCircle else Icons.Rounded.WarningAmber,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(15.dp),
            )
            Text(
                text = "$label: ${stringResource(if (ok) R.string.env_yes else R.string.env_no)}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

private fun formatShortTime(tsMs: Long): String = runCatching {
    SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(tsMs))
}.getOrDefault(tsMs.toString())

// -------------------------------------------------------------------------------------------
// Previews
// -------------------------------------------------------------------------------------------

@Preview(showBackground = true, name = "Overview Screen Light")
@Composable
fun OverviewScreenPreview() {
    val sampleState = CredGuardUiState(
        showSplash = false,
        rootGranted = true,
        notificationsGranted = true,
        loading = false,
        status = DaemonStatus(
            running = true,
            selinuxMode = "Enforcing",
            moduleVersion = "v0.4.0-beta.1 [D]",
            totalEvents = 142,
            criticalEvents = 3,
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
                reason = "尝试提升至 root 权限",
                newUid = 0,
            ),
            EventRecord(
                unixTsMs = System.currentTimeMillis() - 600000,
                severity = "info",
                event = "ptrace",
                comm = "system_server",
                rawJson = "{}",
                reason = "进程检测与调试",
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

    CredGuardTheme(dynamicColor = false) {
        Surface {
            OverviewScreen(
                state = sampleState,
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

@Preview(showBackground = true, name = "Overview Screen Dark", uiMode = android.content.res.Configuration.UI_MODE_NIGHT_YES)
@Composable
fun OverviewScreenDarkPreview() {
    val sampleState = CredGuardUiState(
        showSplash = false,
        rootGranted = true,
        notificationsGranted = true,
        loading = false,
        status = DaemonStatus(
            running = true,
            selinuxMode = "Enforcing",
            moduleVersion = "v0.4.0-beta.1 [D]",
            totalEvents = 142,
            criticalEvents = 3,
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
                reason = "尝试提升至 root 权限",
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

    CredGuardTheme(darkTheme = true, dynamicColor = false) {
        Surface {
            OverviewScreen(
                state = sampleState,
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

