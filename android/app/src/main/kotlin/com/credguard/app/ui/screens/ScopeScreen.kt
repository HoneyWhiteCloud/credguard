@file:OptIn(ExperimentalLayoutApi::class)

package com.credguard.app.ui.screens

import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Surface
import com.credguard.app.ui.theme.CredGuardTheme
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
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.credguard.app.R
import com.credguard.app.data.ALL_SYSCALLS
import com.credguard.app.data.CredGuardConfig
import com.credguard.app.data.GRANULARITY_PRESETS
import com.credguard.app.data.PresetId
import com.credguard.app.data.inferPreset
import com.credguard.app.ui.CredGuardUiState
import com.credguard.app.ui.components.ExpandableRowSection
import com.credguard.app.ui.components.NumberInputField
import com.credguard.app.ui.components.SectionCard
import com.credguard.app.ui.components.SettingSwitchRow

private val UID_RANGE_SHORTCUTS = listOf(
    Triple(R.string.uid_shortcut_regular_isolated, 10_000, 99_999),
    Triple(R.string.uid_shortcut_regular_only, 10_000, 19_999),
    Triple(R.string.uid_shortcut_with_system, 1_000, 99_999),
)

private val TARGET_BOUNDARIES = listOf(
    R.string.target_root_only to 0,
    R.string.target_system_shell to 2_000,
    R.string.target_all_priv to 9_999,
)

@Composable
fun ScopeScreen(
    state: CredGuardUiState,
    listState: LazyListState,
    onApplyPreset: (PresetId) -> Unit,
    onUpdateDraft: ((CredGuardConfig) -> CredGuardConfig) -> Unit,
    onToggleHardening: (Boolean) -> Unit,
) {
    val cfg = state.draftConfig
    val activePreset = inferPreset(cfg)
    val isCustomUidBounds = UID_RANGE_SHORTCUTS.none { (_, min, max) -> cfg.uidMin == min && cfg.uidMax == max } ||
        TARGET_BOUNDARIES.none { (_, target) -> cfg.targetUidMax == target }

    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { Spacer(modifier = Modifier.height(4.dp)) }

        item {
            SectionCard(
                title = stringResource(R.string.section_preset_title),
                subtitle = stringResource(R.string.section_preset_subtitle),
            ) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    for (preset in GRANULARITY_PRESETS) {
                        FilterChip(
                            selected = activePreset == preset.id,
                            onClick = { onApplyPreset(preset.id) },
                            label = { Text(stringResource(preset.labelRes)) },
                        )
                    }
                }
                Spacer(modifier = Modifier.height(6.dp))
                val descRes = GRANULARITY_PRESETS.firstOrNull { it.id == activePreset }?.descriptionRes
                    ?: R.string.preset_custom_desc
                Text(
                    text = stringResource(descRes),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        item {
            SectionCard(
                title = stringResource(R.string.section_enhanced_title),
                subtitle = stringResource(R.string.section_enhanced_subtitle),
            ) {
                SettingSwitchRow(
                    title = stringResource(R.string.switch_enhanced_title),
                    subtitle = stringResource(R.string.switch_enhanced_desc),
                    checked = cfg.enhancedMode,
                    onCheckedChange = { enabled ->
                        onUpdateDraft { prev ->
                            prev.copy(
                                enhancedMode = enabled,
                                watchRawSysExit = enabled,
                                selinuxPollSecs = if (enabled) {
                                    if (prev.selinuxPollSecs == 0L) 5L else prev.selinuxPollSecs
                                } else {
                                    0L
                                },
                            )
                        }
                    },
                )
            }
        }

        item {
            SectionCard(
                title = stringResource(R.string.section_uid_title),
                subtitle = stringResource(R.string.section_uid_subtitle),
            ) {
                SettingSwitchRow(
                    title = stringResource(R.string.switch_watch_shell_title),
                    subtitle = stringResource(R.string.switch_watch_shell_desc),
                    checked = cfg.watchShellUid,
                    onCheckedChange = { v -> onUpdateDraft { it.copy(watchShellUid = v) } },
                )
                SettingSwitchRow(
                    title = stringResource(R.string.switch_watch_system_title),
                    subtitle = stringResource(R.string.switch_watch_system_desc),
                    checked = cfg.watchSystemUid,
                    onCheckedChange = { v -> onUpdateDraft { it.copy(watchSystemUid = v) } },
                )
                SettingSwitchRow(
                    title = stringResource(R.string.switch_watch_isolated_title),
                    subtitle = stringResource(R.string.switch_watch_isolated_desc),
                    checked = cfg.watchIsolatedUid,
                    onCheckedChange = { v -> onUpdateDraft { it.copy(watchIsolatedUid = v) } },
                )

                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.label_uid_shortcuts),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.height(4.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    for ((labelRes, min, max) in UID_RANGE_SHORTCUTS) {
                        FilterChip(
                            selected = cfg.uidMin == min && cfg.uidMax == max,
                            onClick = { onUpdateDraft { it.copy(uidMin = min, uidMax = max) } },
                            label = { Text(stringResource(labelRes)) },
                        )
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = stringResource(R.string.label_target_boundary),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.height(4.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    for ((labelRes, valNum) in TARGET_BOUNDARIES) {
                        FilterChip(
                            selected = cfg.targetUidMax == valNum,
                            onClick = { onUpdateDraft { it.copy(targetUidMax = valNum) } },
                            label = { Text(stringResource(labelRes)) },
                        )
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))
                ExpandableRowSection(
                    title = stringResource(
                        R.string.expand_custom_uid_bounds,
                        cfg.uidMin,
                        cfg.uidMax,
                        cfg.targetUidMax,
                    ),
                    initialExpanded = isCustomUidBounds,
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        NumberInputField(
                            label = stringResource(R.string.input_uid_min),
                            value = cfg.uidMin.toLong(),
                            min = 1L,
                            max = 99_999L,
                            onValueCommit = { v -> onUpdateDraft { it.copy(uidMin = v.toInt()) } },
                            modifier = Modifier.weight(1f),
                        )
                        NumberInputField(
                            label = stringResource(R.string.input_uid_max),
                            value = cfg.uidMax.toLong(),
                            min = 1L,
                            max = 99_999L,
                            onValueCommit = { v -> onUpdateDraft { it.copy(uidMax = v.toInt()) } },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    NumberInputField(
                        label = stringResource(R.string.input_target_uid_max),
                        value = cfg.targetUidMax.toLong(),
                        min = 0L,
                        max = 99_999L,
                        onValueCommit = { v -> onUpdateDraft { it.copy(targetUidMax = v.toInt()) } },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }

        item {
            SectionCard(
                title = stringResource(R.string.section_probes_title),
                subtitle = stringResource(R.string.section_probes_subtitle),
            ) {
                SettingSwitchRow(
                    title = stringResource(R.string.switch_raw_sys_exit_title),
                    subtitle = stringResource(R.string.switch_raw_sys_exit_desc),
                    checked = cfg.watchRawSysExit || cfg.enhancedMode,
                    enabled = !cfg.enhancedMode,
                    onCheckedChange = { v -> onUpdateDraft { it.copy(watchRawSysExit = v) } },
                )
                SettingSwitchRow(
                    title = stringResource(R.string.switch_module_load_title),
                    subtitle = stringResource(R.string.switch_module_load_desc),
                    checked = cfg.watchModuleLoad,
                    onCheckedChange = { v -> onUpdateDraft { it.copy(watchModuleLoad = v) } },
                )
                SettingSwitchRow(
                    title = stringResource(R.string.switch_selinux_write_title),
                    subtitle = stringResource(R.string.switch_selinux_write_desc),
                    checked = cfg.watchSelinuxWrite,
                    onCheckedChange = { v -> onUpdateDraft { it.copy(watchSelinuxWrite = v) } },
                )
                SettingSwitchRow(
                    title = stringResource(R.string.switch_ktls_title),
                    subtitle = stringResource(R.string.switch_ktls_desc),
                    checked = cfg.watchKtls,
                    onCheckedChange = { v -> onUpdateDraft { it.copy(watchKtls = v) } },
                )
                SettingSwitchRow(
                    title = stringResource(R.string.switch_priv_exec_title),
                    subtitle = stringResource(R.string.switch_priv_exec_desc),
                    checked = cfg.watchPrivilegedExec,
                    onCheckedChange = { v -> onUpdateDraft { it.copy(watchPrivilegedExec = v) } },
                )
                SettingSwitchRow(
                    title = stringResource(R.string.switch_log_all_priv_exec_title),
                    subtitle = stringResource(R.string.switch_log_all_priv_exec_desc),
                    checked = cfg.logAllPrivilegedExec,
                    enabled = cfg.watchPrivilegedExec,
                    onCheckedChange = { v -> onUpdateDraft { it.copy(logAllPrivilegedExec = v) } },
                )
                SettingSwitchRow(
                    title = stringResource(R.string.switch_cap_seccomp_title),
                    subtitle = stringResource(R.string.switch_cap_seccomp_desc),
                    checked = cfg.watchCapAndSeccomp,
                    onCheckedChange = { v -> onUpdateDraft { it.copy(watchCapAndSeccomp = v) } },
                )
                SettingSwitchRow(
                    title = stringResource(R.string.switch_adb_persistence_title),
                    subtitle = stringResource(R.string.switch_adb_persistence_desc),
                    checked = cfg.watchAdbPersistence,
                    onCheckedChange = { v -> onUpdateDraft { it.copy(watchAdbPersistence = v) } },
                )
                SettingSwitchRow(
                    title = stringResource(R.string.switch_art_noise_title),
                    subtitle = stringResource(R.string.switch_art_noise_desc),
                    checked = cfg.suppressArtStartupNoise,
                    onCheckedChange = { v -> onUpdateDraft { it.copy(suppressArtStartupNoise = v) } },
                )

                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.label_watched_syscalls, cfg.watchedSyscalls.size, ALL_SYSCALLS.size),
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
                title = stringResource(R.string.section_hardening_title),
                subtitle = stringResource(R.string.section_hardening_subtitle),
            ) {
                SettingSwitchRow(
                    title = stringResource(R.string.switch_hardening_title),
                    subtitle = stringResource(R.string.switch_hardening_desc),
                    checked = state.status.hardeningEnabled,
                    enabled = state.busyMessage == null,
                    onCheckedChange = onToggleHardening,
                )
            }
        }

        item { Spacer(modifier = Modifier.height(20.dp)) }
    }
}

// -------------------------------------------------------------------------------------------
// Previews
// -------------------------------------------------------------------------------------------

@Preview(showBackground = true, name = "Scope Screen Light")
@Composable
fun ScopeScreenPreview() {
    CredGuardTheme(dynamicColor = false) {
        Surface {
            ScopeScreen(
                state = CredGuardUiState(showSplash = false),
                listState = rememberLazyListState(),
                onApplyPreset = {},
                onUpdateDraft = {},
                onToggleHardening = {},
            )
        }
    }
}

