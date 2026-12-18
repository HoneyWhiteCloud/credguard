@file:OptIn(ExperimentalLayoutApi::class)

package com.credguard.app.ui.screens

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.credguard.app.data.ALL_NOTIFY_EVENTS
import com.credguard.app.data.CredGuardConfig
import com.credguard.app.ui.CredGuardUiState
import com.credguard.app.ui.components.ChipListEditor
import com.credguard.app.ui.components.NumberInputField
import com.credguard.app.ui.components.SectionCard
import com.credguard.app.ui.components.SettingSwitchRow
import com.credguard.app.ui.components.pressScale

@Composable
fun PolicyScreen(
    state: CredGuardUiState,
    onUpdateDraft: ((CredGuardConfig) -> CredGuardConfig) -> Unit,
    onTestNotify: () -> Unit,
    onOptimizeWakeWhitelist: () -> Unit,
) {
    val context = LocalContext.current
    val cfg = state.draftConfig

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { Spacer(modifier = Modifier.height(4.dp)) }

        item {
            SectionCard(
                title = "高危实时告警通知",
                subtitle = "优先唤醒 CredGuard App 原生通道发送，未安装时自动降级 shell 通知",
                trailing = {
                    FilledTonalButton(
                        onClick = onTestNotify,
                        enabled = state.busyMessage == null,
                    ) {
                        Text("测试通知")
                    }
                },
            ) {
                SettingSwitchRow(
                    title = "启用实时系统通知",
                    subtitle = "发生未放行的关键事件时自动推送状态栏通知",
                    checked = cfg.notifyEnabled,
                    onCheckedChange = { v -> onUpdateDraft { it.copy(notifyEnabled = v) } },
                )

                SettingSwitchRow(
                    title = "未装 App 时降级为 Shell 通知",
                    subtitle = "仅当目标 App 未安装、被禁用或包名留空时回退到 com.android.shell，避免重复弹窗",
                    checked = cfg.notifyFallbackShell,
                    onCheckedChange = { v -> onUpdateDraft { it.copy(notifyFallbackShell = v) } },
                )

                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = {
                            val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                            }
                            runCatching { context.startActivity(intent) }
                        },
                        modifier = Modifier.fillMaxWidth().pressScale(),
                    ) {
                        Text("打开系统通知频道设置（声音/横幅/重要度）")
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))
                OutlinedButton(
                    onClick = onOptimizeWakeWhitelist,
                    enabled = state.busyMessage == null,
                    modifier = Modifier.fillMaxWidth().pressScale(state.busyMessage == null),
                ) {
                    Text("一键优化后台唤醒（免 Doze 白名单）")
                }

                Spacer(modifier = Modifier.height(10.dp))
                OutlinedTextField(
                    value = cfg.notifyAppPackage,
                    onValueChange = { pkg -> onUpdateDraft { it.copy(notifyAppPackage = pkg) } },
                    label = { Text("接收广播唤醒的 App 包名 (notify_app_package)") },
                    supportingText = { Text("默认 com.credguard.app；留空则仅使用 com.android.shell") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "最低通知等级",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.height(4.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = cfg.notifyMinSeverity == "critical",
                        onClick = { onUpdateDraft { it.copy(notifyMinSeverity = "critical") } },
                        label = { Text("仅高危 (critical)") },
                    )
                    FilterChip(
                        selected = cfg.notifyMinSeverity == "info",
                        onClick = { onUpdateDraft { it.copy(notifyMinSeverity = "info") } },
                        label = { Text("全部事件 (info+)") },
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "通知分组方式",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.height(4.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = cfg.notifyTagMode == "per_event",
                        onClick = { onUpdateDraft { it.copy(notifyTagMode = "per_event") } },
                        label = { Text("按事件类型分栏显示") },
                    )
                    FilterChip(
                        selected = cfg.notifyTagMode == "single",
                        onClick = { onUpdateDraft { it.copy(notifyTagMode = "single") } },
                        label = { Text("单通道覆盖最新一条") },
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))
                NumberInputField(
                    label = "同事件通知冷却（秒，0 表示不冷却）",
                    value = cfg.notifyCooldownSecs,
                    min = 0L,
                    max = 3_600L,
                    onValueCommit = { v -> onUpdateDraft { it.copy(notifyCooldownSecs = v) } },
                    modifier = Modifier.fillMaxWidth(),
                )

                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = "限定触发通知的事件（不选 = 满足等级的全部事件）",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.height(4.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    for (ev in ALL_NOTIFY_EVENTS) {
                        val active = ev in cfg.notifyEvents
                        FilterChip(
                            selected = active,
                            onClick = {
                                onUpdateDraft { prev ->
                                    val next = if (active) prev.notifyEvents - ev else prev.notifyEvents + ev
                                    prev.copy(notifyEvents = next)
                                }
                            },
                            label = { Text(ev) },
                        )
                    }
                }
            }
        }

        item {
            SectionCard(
                title = "限流、轮询与日志容量",
                subtitle = "平衡事件去重、文件篡改检查频率与磁盘占用",
            ) {
                SettingSwitchRow(
                    title = "按 (事件, UID, comm) 合并限流",
                    subtitle = "把短命子进程重复发起的 splice / ptrace 噪声合并在一个窗口内",
                    checked = cfg.rateLimitByUidComm,
                    onCheckedChange = { v -> onUpdateDraft { it.copy(rateLimitByUidComm = v) } },
                )

                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    NumberInputField(
                        label = "限流窗口 (秒)",
                        value = cfg.rateLimitSecs,
                        min = 0L,
                        max = 3_600L,
                        onValueCommit = { v -> onUpdateDraft { it.copy(rateLimitSecs = v) } },
                        modifier = Modifier.weight(1f),
                    )
                    NumberInputField(
                        label = "SELinux 轮询 (秒)",
                        value = cfg.selinuxPollSecs,
                        min = 0L,
                        max = 3_600L,
                        onValueCommit = { v -> onUpdateDraft { it.copy(selinuxPollSecs = v) } },
                        modifier = Modifier.weight(1f),
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    NumberInputField(
                        label = "完整性轮询 (秒)",
                        value = cfg.integrityPollSecs,
                        min = 0L,
                        max = 3_600L,
                        onValueCommit = { v -> onUpdateDraft { it.copy(integrityPollSecs = v) } },
                        modifier = Modifier.weight(1f),
                    )
                    NumberInputField(
                        label = "日志轮转上限 (MiB)",
                        value = (cfg.maxLogBytes / (1024L * 1024L)).coerceAtLeast(1L),
                        min = 1L,
                        max = 100L,
                        onValueCommit = { mb -> onUpdateDraft { it.copy(maxLogBytes = mb * 1024L * 1024L) } },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        item {
            SectionCard(
                title = "提权白名单（放行合法 Root 授权）",
                subtitle = "命中后仍保留 JSONL 审计记录，但标为 suppressed=true 且不弹通知",
            ) {
                ChipListEditor(
                    title = "允许提权的 App UID 列表",
                    items = cfg.allowedEscalationUids.map { it.toString() },
                    placeholder = "例如 10361",
                    numericOnly = true,
                    onAdd = { raw ->
                        raw.toIntOrNull()?.let { uid ->
                            onUpdateDraft { prev ->
                                prev.copy(allowedEscalationUids = (prev.allowedEscalationUids + uid).distinct())
                            }
                        }
                    },
                    onRemove = { raw ->
                        raw.toIntOrNull()?.let { uid ->
                            onUpdateDraft { prev ->
                                prev.copy(allowedEscalationUids = prev.allowedEscalationUids - uid)
                            }
                        }
                    },
                )

                ChipListEditor(
                    title = "允许提权的 exe 精确路径",
                    items = cfg.allowedEscalationExes,
                    placeholder = "/data/adb/ksud",
                    onAdd = { path -> onUpdateDraft { prev -> prev.copy(allowedEscalationExes = prev.allowedEscalationExes + path) } },
                    onRemove = { path -> onUpdateDraft { prev -> prev.copy(allowedEscalationExes = prev.allowedEscalationExes - path) } },
                )

                ChipListEditor(
                    title = "允许提权的进程 comm（可被 prctl 伪造，慎用）",
                    items = cfg.allowedEscalationComms,
                    placeholder = "留空更安全",
                    onAdd = { c -> onUpdateDraft { prev -> prev.copy(allowedEscalationComms = prev.allowedEscalationComms + c) } },
                    onRemove = { c -> onUpdateDraft { prev -> prev.copy(allowedEscalationComms = prev.allowedEscalationComms - c) } },
                )
            }
        }

        item {
            SectionCard(
                title = "高危执行规则与完整性基线列表",
                subtitle = "自定义监控父进程、不可信执行路径与 SHA-256 基线目标",
            ) {
                ChipListEditor(
                    title = "关键完整性校验文件 (SHA-256)",
                    items = cfg.integrityFiles,
                    placeholder = "/system/bin/iptables",
                    onAdd = { p -> onUpdateDraft { prev -> prev.copy(integrityFiles = prev.integrityFiles + p) } },
                    onRemove = { p -> onUpdateDraft { prev -> prev.copy(integrityFiles = prev.integrityFiles - p) } },
                )

                ChipListEditor(
                    title = "禁止拉起 sh 的系统守护进程",
                    items = cfg.watchedParentDaemons,
                    placeholder = "netd",
                    onAdd = { p -> onUpdateDraft { prev -> prev.copy(watchedParentDaemons = prev.watchedParentDaemons + p) } },
                    onRemove = { p -> onUpdateDraft { prev -> prev.copy(watchedParentDaemons = prev.watchedParentDaemons - p) } },
                )

                ChipListEditor(
                    title = "uid=0 高危执行路径前缀",
                    items = cfg.suspiciousExecPrefixes,
                    placeholder = "/data/local/tmp/",
                    onAdd = { p -> onUpdateDraft { prev -> prev.copy(suspiciousExecPrefixes = prev.suspiciousExecPrefixes + p) } },
                    onRemove = { p -> onUpdateDraft { prev -> prev.copy(suspiciousExecPrefixes = prev.suspiciousExecPrefixes - p) } },
                )

                val ktlsComms = cfg.allowedSyscallComms["ktls"].orEmpty()
                ChipListEditor(
                    title = "kTLS 白名单 comm（可放行已知合法用户）",
                    items = ktlsComms,
                    placeholder = "通常留空",
                    onAdd = { comm ->
                        onUpdateDraft { prev ->
                            val nextMap = prev.allowedSyscallComms.toMutableMap()
                            nextMap["ktls"] = (nextMap["ktls"].orEmpty() + comm).distinct()
                            prev.copy(allowedSyscallComms = nextMap)
                        }
                    },
                    onRemove = { comm ->
                        onUpdateDraft { prev ->
                            val nextMap = prev.allowedSyscallComms.toMutableMap()
                            val remaining = nextMap["ktls"].orEmpty() - comm
                            if (remaining.isEmpty()) nextMap.remove("ktls") else nextMap["ktls"] = remaining
                            prev.copy(allowedSyscallComms = nextMap)
                        }
                    },
                )
            }
        }

        item { Spacer(modifier = Modifier.height(88.dp)) }
    }
}
