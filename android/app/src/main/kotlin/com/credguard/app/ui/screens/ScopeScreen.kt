@file:OptIn(ExperimentalLayoutApi::class)

package com.credguard.app.ui.screens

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
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.credguard.app.data.ALL_SYSCALLS
import com.credguard.app.data.CredGuardConfig
import com.credguard.app.data.GRANULARITY_PRESETS
import com.credguard.app.data.PresetId
import com.credguard.app.data.inferPreset
import com.credguard.app.ui.CredGuardUiState
import com.credguard.app.ui.components.NumberInputField
import com.credguard.app.ui.components.SectionCard
import com.credguard.app.ui.components.SettingSwitchRow

private val UID_RANGE_SHORTCUTS = listOf(
    Triple("常规+Isolated (10000–99999)", 10_000, 99_999),
    Triple("仅常规 App (10000–19999)", 10_000, 19_999),
    Triple("含低位系统 (1000–99999)", 1_000, 99_999),
)

private val TARGET_BOUNDARIES = listOf(
    "仅盯 Root (0)" to 0,
    "含 System/Shell (≤2000)" to 2_000,
    "全部特权域 (≤9999)" to 9_999,
)

@Composable
fun ScopeScreen(
    state: CredGuardUiState,
    onApplyPreset: (PresetId) -> Unit,
    onUpdateDraft: ((CredGuardConfig) -> CredGuardConfig) -> Unit,
    onToggleHardening: (Boolean) -> Unit,
) {
    val cfg = state.draftConfig
    val activePreset = inferPreset(cfg)

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { Spacer(modifier = Modifier.height(4.dp)) }

        item {
            SectionCard(
                title = "监控颗粒度预设",
                subtitle = "一键切换功耗与检测深度的平衡档位",
            ) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    for (preset in GRANULARITY_PRESETS) {
                        FilterChip(
                            selected = activePreset == preset.id,
                            onClick = { onApplyPreset(preset.id) },
                            label = { Text(preset.label) },
                        )
                    }
                }
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = GRANULARITY_PRESETS.firstOrNull { it.id == activePreset }?.description
                        ?: "当前为自定义颗粒度配置，修改后点击右下角“保存并重载”生效。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        item {
            SectionCard(
                title = "UID 监控范围与提权边界",
                subtitle = "参数写入 eBPF CONFIG Map，在内核态直接过滤",
            ) {
                SettingSwitchRow(
                    title = "监控 ADB Shell (UID 2000)",
                    subtitle = "捕获从 adb shell 发起的 kTLS、splice 及提权跳变",
                    checked = cfg.watchShellUid,
                    onCheckedChange = { v -> onUpdateDraft { it.copy(watchShellUid = v) } },
                )
                SettingSwitchRow(
                    title = "监控 System 服务 (UID 1000)",
                    subtitle = "将 system_server 等 UID 1000 进程纳入监控",
                    checked = cfg.watchSystemUid,
                    onCheckedChange = { v -> onUpdateDraft { it.copy(watchSystemUid = v) } },
                )
                SettingSwitchRow(
                    title = "监控 Isolated 沙箱 (90000–99999)",
                    subtitle = "覆盖 WebView、Chrome 渲染进程等隔离沙箱",
                    checked = cfg.watchIsolatedUid,
                    onCheckedChange = { v -> onUpdateDraft { it.copy(watchIsolatedUid = v) } },
                )

                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "来源 UID 区间快捷选择",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.height(4.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    for ((label, min, max) in UID_RANGE_SHORTCUTS) {
                        FilterChip(
                            selected = cfg.uidMin == min && cfg.uidMax == max,
                            onClick = { onUpdateDraft { it.copy(uidMin = min, uidMax = max) } },
                            label = { Text(label) },
                        )
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    NumberInputField(
                        label = "起始 uid_min",
                        value = cfg.uidMin.toLong(),
                        min = 1L,
                        max = 99_999L,
                        onValueCommit = { v -> onUpdateDraft { it.copy(uidMin = v.toInt()) } },
                        modifier = Modifier.weight(1f),
                    )
                    NumberInputField(
                        label = "结束 uid_max",
                        value = cfg.uidMax.toLong(),
                        min = 1L,
                        max = 99_999L,
                        onValueCommit = { v -> onUpdateDraft { it.copy(uidMax = v.toInt()) } },
                        modifier = Modifier.weight(1f),
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = "提权目标边界 (target_uid_max)",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.height(4.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    for ((label, valNum) in TARGET_BOUNDARIES) {
                        FilterChip(
                            selected = cfg.targetUidMax == valNum,
                            onClick = { onUpdateDraft { it.copy(targetUidMax = valNum) } },
                            label = { Text(label) },
                        )
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
                NumberInputField(
                    label = "自定义目标 UID 上限 (0–99999)",
                    value = cfg.targetUidMax.toLong(),
                    min = 0L,
                    max = 99_999L,
                    onValueCommit = { v -> onUpdateDraft { it.copy(targetUidMax = v.toInt()) } },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        item {
            SectionCard(
                title = "权限链与内核探针开关",
                subtitle = "按需开启或关闭特定内核检测通道",
            ) {
                SettingSwitchRow(
                    title = "DKOM 兜底检测 (raw_syscalls:sys_exit)",
                    subtitle = "捕获绕过 commit_creds() 直接改写 cred->uid 的提权",
                    checked = cfg.watchRawSysExit,
                    onCheckedChange = { v -> onUpdateDraft { it.copy(watchRawSysExit = v) } },
                )
                SettingSwitchRow(
                    title = "内核模块加载监控 (init/finit_module)",
                    subtitle = "开机后任何 .ko 加载立即告警并抓取 /proc/<pid>/fd",
                    checked = cfg.watchModuleLoad,
                    onCheckedChange = { v -> onUpdateDraft { it.copy(watchModuleLoad = v) } },
                )
                SettingSwitchRow(
                    title = "SELinux 状态篡改钩子",
                    subtitle = "挂载 sel_write_enforce 与 setenforce 实时抓出改写者",
                    checked = cfg.watchSelinuxWrite,
                    onCheckedChange = { v -> onUpdateDraft { it.copy(watchSelinuxWrite = v) } },
                )
                SettingSwitchRow(
                    title = "kTLS 挂载监控 (tls_init / tcp_set_ulp)",
                    subtitle = "检测 DirtyWrap 等利用内核 TLS 页缓存原语的准备动作",
                    checked = cfg.watchKtls,
                    onCheckedChange = { v -> onUpdateDraft { it.copy(watchKtls = v) } },
                )
                SettingSwitchRow(
                    title = "异常特权执行审计 (uid=0 execve)",
                    subtitle = "检测 netd/iptables 拉起 sh、/data/local/tmp 执行、u:r:su: 域",
                    checked = cfg.watchPrivilegedExec,
                    onCheckedChange = { v -> onUpdateDraft { it.copy(watchPrivilegedExec = v) } },
                )
                SettingSwitchRow(
                    title = "记录全部 uid=0 execve（调试模式）",
                    subtitle = "开启后正常 root 执行也会写入 info 日志，日常建议关闭",
                    checked = cfg.logAllPrivilegedExec,
                    enabled = cfg.watchPrivilegedExec,
                    onCheckedChange = { v -> onUpdateDraft { it.copy(logAllPrivilegedExec = v) } },
                )
                SettingSwitchRow(
                    title = "过滤 Android ART 启动噪声",
                    subtitle = "忽略 zygote64 / app_process64 初始化时的常规 userfaultfd 与 memfd_create",
                    checked = cfg.suppressArtStartupNoise,
                    onCheckedChange = { v -> onUpdateDraft { it.copy(suppressArtStartupNoise = v) } },
                )

                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "高危系统调用采样 (${cfg.watchedSyscalls.size}/${ALL_SYSCALLS.size})",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.height(4.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    for (sc in ALL_SYSCALLS) {
                        val active = sc in cfg.watchedSyscalls
                        FilterChip(
                            selected = active,
                            onClick = {
                                onUpdateDraft { prev ->
                                    val next = if (active) {
                                        prev.watchedSyscalls - sc
                                    } else {
                                        prev.watchedSyscalls + sc
                                    }
                                    prev.copy(watchedSyscalls = next)
                                }
                            },
                            label = { Text(sc) },
                        )
                    }
                }
            }
        }

        item {
            SectionCard(
                title = "主动攻击面收敛 (sysctl)",
                subtitle = "即时生效并写入 /data/adb/credguard/enable_hardening",
            ) {
                SettingSwitchRow(
                    title = "禁用非特权 io_uring / userfaultfd 并收紧 perf_event",
                    subtitle = "写入 io_uring_disabled=2、unprivileged_userfaultfd=0、perf_event_paranoid=3",
                    checked = state.status.hardeningEnabled,
                    enabled = state.busyMessage == null,
                    onCheckedChange = onToggleHardening,
                )
            }
        }

        item { Spacer(modifier = Modifier.height(88.dp)) }
    }
}
