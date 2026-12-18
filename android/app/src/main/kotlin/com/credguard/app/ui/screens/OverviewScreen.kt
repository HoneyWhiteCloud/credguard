@file:OptIn(ExperimentalLayoutApi::class)

package com.credguard.app.ui.screens

import android.content.Intent
import android.provider.Settings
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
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
import androidx.compose.material3.SuggestionChip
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.credguard.app.data.AppInfoResolver
import com.credguard.app.ui.CredGuardUiState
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
    onRequestNotificationPermission: () -> Unit,
    onStartOrRestart: () -> Unit,
    onStop: () -> Unit,
    onTestNotify: () -> Unit,
    onResetBaseline: () -> Unit,
    onOptimizeWakeWhitelist: () -> Unit,
    onOpenLogs: () -> Unit,
) {
    val context = LocalContext.current
    val status = state.status
    val selinuxOk = status.selinuxMode.equals("Enforcing", ignoreCase = true)
    val recentCriticals = state.events.filter { it.severity == "critical" }.take(3)

    val heroBg by animateColorAsState(
        targetValue = if (status.running) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.errorContainer
        },
        animationSpec = tween(320),
        label = "hero_bg",
    )

    val animTotalEvents by animateIntAsState(status.totalEvents, tween(380), label = "total_ev")
    val animCriticalEvents by animateIntAsState(status.criticalEvents, tween(380), label = "crit_ev")
    val animBaselineCount by animateIntAsState(status.baselineCount, tween(380), label = "base_cnt")
    val animAttachedProbes by animateIntAsState(status.attachedProbes, tween(380), label = "probes_cnt")

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { Spacer(modifier = Modifier.height(4.dp)) }

        item {
            AnimatedVisibility(
                visible = state.rootGranted == false || (state.rootGranted == true && !status.moduleInstalled),
                enter = fadeIn(tween(220)) + expandVertically(),
                exit = fadeOut(tween(160)) + shrinkVertically(),
            ) {
                if (state.rootGranted == false) {
                    BannerCard(
                        title = "未获得 Root 权限",
                        body = "请在 ReSukiSU / KernelSU / Magisk / APatch 管理器中授予 CredGuard Root 权限后点击右上角刷新。",
                        isError = true,
                    )
                } else {
                    BannerCard(
                        title = "未检测到后端模块",
                        body = "未找到 /data/adb/modules/credguard，请先刷入纯后端模块 ZIP 并重启设备。",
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
                    title = "通知权限未授予",
                    body = "开启 CredGuard 通知权限后，高危事件可实时唤醒独立通道通知。",
                    isError = false,
                    actionLabel = "开启通知",
                    onAction = {
                        onRequestNotificationPermission()
                        val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                            putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                        }
                        runCatching { context.startActivity(intent) }
                    },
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
                    title = "建议加入后台唤醒白名单",
                    body = "加入 Doze 电池优化白名单后，App 依然无需常驻后台，但被后端告警广播踹醒时可避免被系统延迟。",
                    isError = false,
                    actionLabel = "一键加入",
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
                                            text = if (status.running) "内核探针运行中" else "守护进程未运行",
                                            style = MaterialTheme.typography.titleLarge,
                                            fontWeight = FontWeight.Bold,
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        PulsingStatusDot(active = status.running)
                                    }
                                    Text(
                                        text = buildString {
                                            append(status.moduleVersion ?: "模块未安装")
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
                                    text = "SELinux: ${status.selinuxMode}",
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
                            HeroBadge(
                                label = "OOM ${status.oomScoreAdj ?: "—"}",
                            )
                            HeroBadge(
                                label = "cgroup ${status.cgroupV2 ?: "—"}",
                            )
                            HeroBadge(
                                label = "$animAttachedProbes 探针",
                            )
                        }
                    }
                }
            }
        }

        item {
            SectionCard(
                title = "守护控制与自检",
                subtitle = "通过 root CLI 控制后端服务并验证广播通知链路",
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
                        Text(if (status.running) "重启服务" else "启动服务")
                    }

                    OutlinedButton(
                        onClick = onStop,
                        enabled = state.busyMessage == null && status.running,
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = MaterialTheme.colorScheme.error,
                        ),
                        modifier = Modifier.weight(1f).pressScale(state.busyMessage == null && status.running),
                    ) {
                        Icon(Icons.Rounded.Stop, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("停止服务")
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
                        Text("测试通知")
                    }

                    OutlinedButton(
                        onClick = onResetBaseline,
                        enabled = state.busyMessage == null,
                        modifier = Modifier.weight(1f).pressScale(state.busyMessage == null),
                    ) {
                        Text("重建基线")
                    }
                }
            }
        }

        item {
            SectionCard(title = "核心指标") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    MetricBox("已记录事件", animTotalEvents.toString(), Modifier.weight(1f))
                    MetricBox("高危告警", animCriticalEvents.toString(), Modifier.weight(1f), highlightError = status.criticalEvents > 0)
                }
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    MetricBox("SHA-256 基线", "$animBaselineCount 文件", Modifier.weight(1f))
                    MetricBox("挂载 eBPF", "$animAttachedProbes 探针", Modifier.weight(1f))
                }
            }
        }

        item {
            SectionCard(title = "内核与运行环境") {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    EnvChip("bpffs", status.bpffs)
                    EnvChip("tracefs", status.tracefs)
                    EnvChip("BTF", status.btf)
                    EnvChip("sysctl 收敛", status.hardeningEnabled)
                    EnvChip("App 通知权限", state.notificationsGranted)
                    EnvChip("免电池优化", status.batteryWhitelisted)
                }
            }
        }

        item {
            SectionCard(
                title = "最近高危告警",
                subtitle = if (recentCriticals.isEmpty()) "暂无未放行的高危事件" else "最近 ${recentCriticals.size} 条 critical 级别记录",
                trailing = {
                    TextButton(onClick = onOpenLogs) {
                        Text("查看全部")
                    }
                },
            ) {
                if (recentCriticals.isEmpty()) {
                    Text(
                        text = "当前设备未捕获到未放行的高危提权或内核篡改告警。",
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
                                .clickable { onOpenLogs() },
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
                                        ev.pid?.let { append("PID $it (${ev.comm ?: "?"}) UID ${ev.oldUid}->${ev.newUid}") }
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
    modifier: Modifier = Modifier,
    highlightError: Boolean = false,
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = modifier,
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = value,
                style = MaterialTheme.typography.titleLarge.merge(TabularTextStyle),
                fontWeight = FontWeight.Bold,
                color = if (highlightError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

@Composable
private fun EnvChip(label: String, ok: Boolean) {
    SuggestionChip(
        onClick = {},
        icon = {
            Icon(
                imageVector = if (ok) Icons.Rounded.CheckCircle else Icons.Rounded.WarningAmber,
                contentDescription = null,
                tint = if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp),
            )
        },
        label = { Text("$label: ${if (ok) "是" else "否"}") },
    )
}

private fun formatShortTime(tsMs: Long): String = runCatching {
    SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(tsMs))
}.getOrDefault(tsMs.toString())
