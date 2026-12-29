@file:OptIn(ExperimentalLayoutApi::class)

package com.credguard.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckBox
import androidx.compose.material.icons.rounded.CheckBoxOutlineBlank
import androidx.compose.material.icons.rounded.RadioButtonChecked
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.credguard.app.R
import com.credguard.app.data.ALL_SYSCALLS
import com.credguard.app.data.CredGuardConfig
import com.credguard.app.data.GRANULARITY_PRESETS
import com.credguard.app.data.PresetId
import com.credguard.app.data.inferPreset
import com.credguard.app.ui.CredGuardUiState
import com.credguard.app.ui.components.ExpandableRowSection
import com.credguard.app.ui.components.LocalInputValidity
import com.credguard.app.ui.components.NumberInputField
import com.credguard.app.ui.components.SectionCard
import com.credguard.app.ui.components.SettingSwitchRow
import com.credguard.app.ui.hasInvalidPresetInput
import com.credguard.app.ui.theme.CredGuardTheme

private val UID_RANGE_SHORTCUTS = listOf(
    10_000 to 99_999,
    10_000 to 19_999,
    1_000 to 99_999,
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
    onLoadInstalledApps: () -> Unit = {},
) {
    val cfg = state.draftConfig
    val expert = state.appPrefs.appearance.expertMode
    var picker by rememberSaveable { mutableStateOf(false) }
    val validity = LocalInputValidity.current
    val invalidRange = R.string.input_uid_min in state.invalidNumbers || R.string.input_uid_max in state.invalidNumbers
    val invalidTarget = R.string.input_target_uid_max in state.invalidNumbers
    val boundsError = invalidRange || invalidTarget || cfg.uidMin > cfg.uidMax
    val activePreset = if (state.hasInvalidPresetInput) null else inferPreset(cfg)
    var pendingHardening by rememberSaveable { mutableStateOf<Boolean?>(null) }
    val isCustomUidBounds = invalidRange || invalidTarget ||
        UID_RANGE_SHORTCUTS.none { (min, max) -> cfg.uidMin == min && cfg.uidMax == max } ||
        TARGET_BOUNDARIES.none { (_, target) -> cfg.targetUidMax == target }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "presets") {
            SectionCard(
                title = stringResource(R.string.cfg_preset_title),
                subtitle = stringResource(
                    if (activePreset == null) R.string.cfg_custom else R.string.cfg_preset_help,
                ),
            ) {
                Column(modifier = Modifier.selectableGroup()) {
                    for (preset in GRANULARITY_PRESETS) {
                        val selected = activePreset == preset.id
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .selectable(
                                    selected = selected,
                                    role = Role.RadioButton,
                                    onClick = { if (!selected) onApplyPreset(preset.id) },
                                )
                                .padding(horizontal = 4.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            RadioButton(selected = selected, onClick = null)
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(if (expert) preset.labelRes else when (preset.id) {
                                        PresetId.STRICT -> R.string.cg_strict
                                        PresetId.BALANCED -> R.string.cg_balanced
                                        PresetId.MINIMAL -> R.string.cg_minimal
                                    }),
                                    style = MaterialTheme.typography.titleSmall,
                                    color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    text = stringResource(
                                        when (preset.id) {
                                            PresetId.BALANCED -> R.string.cfg_balanced
                                            PresetId.MINIMAL -> R.string.cfg_minimal
                                            PresetId.STRICT -> R.string.cfg_strict
                                        },
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
                HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp))
                SettingSwitchRow(
                    title = stringResource(R.string.section_enhanced_title),
                    subtitle = stringResource(R.string.cfg_enhanced),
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

        if (expert || boundsError) item(key = "uid") {
            SectionCard(
                title = stringResource(R.string.section_uid_title),
                subtitle = stringResource(R.string.cfg_uid_help),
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
                    subtitle = stringResource(
                        if (cfg.uidMax < 90_000) R.string.cfg_isolated_inactive else R.string.switch_watch_isolated_desc,
                    ),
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
                    modifier = Modifier.selectableGroup(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    for ((min, max) in UID_RANGE_SHORTCUTS) {
                        ConfigChip(
                            selected = !invalidRange && cfg.uidMin == min && cfg.uidMax == max,
                            onClick = {
                                validity?.onInvalidChange?.invoke(R.string.input_uid_min, null)
                                validity?.onInvalidChange?.invoke(R.string.input_uid_max, null)
                                onUpdateDraft { it.copy(uidMin = min, uidMax = max) }
                            },
                            label = "$min–$max",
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
                    modifier = Modifier.selectableGroup(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    for ((labelRes, valNum) in TARGET_BOUNDARIES) {
                        ConfigChip(
                            selected = !invalidTarget && cfg.targetUidMax == valNum,
                            onClick = {
                                validity?.onInvalidChange?.invoke(R.string.input_target_uid_max, null)
                                onUpdateDraft { it.copy(targetUidMax = valNum) }
                            },
                            label = stringResource(labelRes),
                        )
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))
                ExpandableRowSection(
                    title = if (boundsError) stringResource(R.string.refine_uid_invalid) else stringResource(
                        R.string.expand_custom_uid_bounds,
                        cfg.uidMin,
                        cfg.uidMax,
                        cfg.targetUidMax,
                    ),
                    initialExpanded = isCustomUidBounds,
                    isError = boundsError,
                ) {
                    ConfigFields { fieldModifier ->
                        NumberInputField(
                            field = R.string.input_uid_min,
                            value = cfg.uidMin.toLong(),
                            min = 1L,
                            max = 99_999L,
                            onValueCommit = { v -> onUpdateDraft { it.copy(uidMin = v.toInt()) } },
                            modifier = fieldModifier,
                        )
                        NumberInputField(
                            field = R.string.input_uid_max,
                            value = cfg.uidMax.toLong(),
                            min = 1L,
                            max = 99_999L,
                            onValueCommit = { v -> onUpdateDraft { it.copy(uidMax = v.toInt()) } },
                            modifier = fieldModifier,
                        )
                    }
                    if (!invalidRange && cfg.uidMin > cfg.uidMax) {
                        Text(
                            text = stringResource(R.string.rd_err_uid_range, cfg.uidMin, cfg.uidMax),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    NumberInputField(
                        field = R.string.input_target_uid_max,
                        value = cfg.targetUidMax.toLong(),
                        min = 0L,
                        max = 99_999L,
                        onValueCommit = { v -> onUpdateDraft { it.copy(targetUidMax = v.toInt()) } },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }

        item(key = "probes") {
            SectionCard(
                title = stringResource(R.string.section_probes_title),
                subtitle = stringResource(R.string.section_probes_subtitle),
            ) {
                SettingSwitchRow(
                    title = stringResource(R.string.cg_uid),
                    subtitle = stringResource(R.string.cg_uid_desc),
                    checked = cfg.watchUidEscalation,
                ) { enabled -> onUpdateDraft { it.copy(watchUidEscalation = enabled) } }
                if (expert) SettingSwitchRow(
                    title = stringResource(R.string.cg_restoration),
                    subtitle = "uid_restoration",
                    checked = cfg.emitUidRestoration,
                ) { enabled -> onUpdateDraft { it.copy(emitUidRestoration = enabled) } }
                if (expert) SettingSwitchRow(
                    title = stringResource(R.string.switch_raw_sys_exit_title),
                    subtitle = stringResource(
                        if (cfg.enhancedMode) R.string.cfg_enhanced_locked else R.string.switch_raw_sys_exit_desc,
                    ),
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
                if (expert) SettingSwitchRow(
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
                if (expert) SettingSwitchRow(
                    title = stringResource(R.string.switch_log_all_priv_exec_title),
                    subtitle = stringResource(
                        if (cfg.watchPrivilegedExec) R.string.switch_log_all_priv_exec_desc else R.string.cfg_exec_locked,
                    ),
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
                if (expert) SettingSwitchRow(
                    title = stringResource(R.string.switch_adb_persistence_title),
                    subtitle = stringResource(R.string.switch_adb_persistence_desc),
                    checked = cfg.watchAdbPersistence,
                    onCheckedChange = { v -> onUpdateDraft { it.copy(watchAdbPersistence = v) } },
                )
            }
        }

        if (expert) item(key = "syscalls") {
            SectionCard(
                title = stringResource(
                    R.string.label_watched_syscalls,
                    ALL_SYSCALLS.count { it in cfg.watchedSyscalls },
                    ALL_SYSCALLS.size,
                ),
            ) {
                SettingSwitchRow(
                    title = stringResource(R.string.switch_art_noise_title),
                    subtitle = stringResource(R.string.switch_art_noise_desc),
                    checked = cfg.suppressArtStartupNoise,
                    onCheckedChange = { v -> onUpdateDraft { it.copy(suppressArtStartupNoise = v) } },
                )

                Spacer(modifier = Modifier.height(8.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    for (sc in ALL_SYSCALLS) {
                        ConfigChip(
                            selected = sc in cfg.watchedSyscalls,
                            multiSelect = true,
                            onClick = {
                                onUpdateDraft { prev ->
                                    prev.copy(
                                        watchedSyscalls = toggleOption(prev.watchedSyscalls, sc, state.savedConfig.watchedSyscalls),
                                    )
                                }
                            },
                            label = sc,
                        )
                    }
                }
            }
        }

        if (expert) item(key = "suppression") {
            SectionCard(title = stringResource(R.string.cg_suppression)) {
                SettingSwitchRow(
                    title = stringResource(R.string.cg_rules_enabled),
                    subtitle = "event · exe · SELinux · PPID",
                    checked = cfg.suppressionEnabled,
                ) { enabled -> onUpdateDraft { it.copy(suppressionEnabled = enabled) } }
                ExpandableRowSection(title = stringResource(R.string.cg_preview_rules)) {
                    val rules = cfg.suppressionRulesRawJson
                    val display = androidx.compose.runtime.remember(rules) {
                        rules?.let { runCatching { org.json.JSONArray(it).toString(2) }.getOrDefault(it) } ?: "[]"
                    }
                    Text(display, style = MaterialTheme.typography.bodySmall)
                }
            }
        } else item(key = "allowlist") {
            SectionCard(
                title = stringResource(R.string.section_whitelist_title),
                subtitle = stringResource(R.string.label_manual_uid_whitelist, cfg.allowedEscalationUids.size),
            ) {
                SettingSwitchRow(
                    title = stringResource(R.string.switch_auto_root_apps_title),
                    subtitle = stringResource(R.string.switch_auto_root_apps_desc),
                    checked = cfg.autoAllowRootGrantedApps,
                ) { enabled -> onUpdateDraft { it.copy(autoAllowRootGrantedApps = enabled) } }
                Button(onClick = { picker = true }) { Text(stringResource(R.string.btn_pick_installed_app)) }
                cfg.allowedEscalationUids.forEach { uid ->
                    TextButton(onClick = {
                        onUpdateDraft { it.copy(allowedEscalationUids = it.allowedEscalationUids - uid) }
                    }) {
                        val label = state.resolvedApps[uid]?.label?.let { "$it · " }.orEmpty()
                        Text("${label}UID $uid  ×")
                    }
                }
            }
        }

        item(key = "hardening") {
            SectionCard(
                title = stringResource(R.string.section_hardening_title),
                subtitle = stringResource(R.string.cfg_hardening_help),
            ) {
                SettingSwitchRow(
                    title = stringResource(R.string.switch_hardening_title),
                    subtitle = stringResource(R.string.switch_hardening_desc),
                    checked = state.status.hardeningEnabled,
                    enabled = state.busyMessage == null && !state.loading,
                    onCheckedChange = { pendingHardening = it },
                )
            }
        }
    }

    if (picker) {
        LaunchedEffect(Unit) { onLoadInstalledApps() }
        InstalledAppPickerSheet(
            apps = state.installedApps,
            loading = state.loadingInstalledApps,
            selectedUids = cfg.allowedEscalationUids.toSet(),
            grants = state.autoAllowedEntries,
            onApply = { changed ->
                onUpdateDraft { it.copy(allowedEscalationUids = applyUidChanges(it.allowedEscalationUids, changed)) }
                picker = false
            },
            onDismiss = { picker = false },
        )
    }

    pendingHardening?.let { enable ->
        val action = stringResource(if (enable) R.string.cfg_enable_hardening else R.string.cfg_disable_hardening)
        AlertDialog(
            onDismissRequest = { pendingHardening = null },
            title = { Text(action) },
            text = {
                Text(
                    text = stringResource(if (enable) R.string.cfg_enable_impact else R.string.cfg_disable_impact),
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                )
            },
            confirmButton = {
                Button(
                    enabled = state.busyMessage == null && !state.loading && enable != state.status.hardeningEnabled,
                    onClick = {
                        pendingHardening = null
                        onToggleHardening(enable)
                    },
                ) { Text(action) }
            },
            dismissButton = {
                TextButton(onClick = { pendingHardening = null }) { Text(stringResource(R.string.action_cancel)) }
            },
        )
    }
}

/** Undoing a toggle should not dirty the draft merely by changing list order. */
internal fun toggleOption(current: List<String>, item: String, saved: List<String>): List<String> {
    val next = if (item in current) current.filterNot { it == item } else current + item
    return if (next.toSet() == saved.toSet()) saved else next
}

/** Keep the leading slot stable so toggling one chip never moves its neighbours. */
@Composable
internal fun ConfigChip(
    selected: Boolean,
    label: String,
    multiSelect: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    FilterChip(
        modifier = Modifier.semantics { role = if (multiSelect) Role.Checkbox else Role.RadioButton },
        selected = selected,
        enabled = enabled,
        onClick = onClick,
        leadingIcon = {
            Icon(
                imageVector = when {
                    multiSelect && selected -> Icons.Rounded.CheckBox
                    multiSelect -> Icons.Rounded.CheckBoxOutlineBlank
                    selected -> Icons.Rounded.RadioButtonChecked
                    else -> Icons.Rounded.RadioButtonUnchecked
                },
                contentDescription = null,
                modifier = Modifier.size(16.dp),
            )
        },
        label = { Text(label, modifier = Modifier.padding(vertical = 6.dp)) },
    )
}

/** On narrow screens the supporting text and floating labels need a full line. */
@Composable
internal fun ConfigFields(content: @Composable (Modifier) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val columns = if (maxWidth >= 460.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)) 2 else 1
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            maxItemsInEachRow = columns,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            content(Modifier.weight(1f))
        }
    }
}

// -------------------------------------------------------------------------------------------
// Previews
// -------------------------------------------------------------------------------------------

@Preview(showBackground = true, name = "Scope Screen Light")
@Preview(showBackground = true, widthDp = 320, fontScale = 1.5f, locale = "zh-rCN", name = "Scope compact")
@Composable
fun ScopeScreenPreview() {
    CredGuardTheme(dynamicColor = false) {
        Surface {
            ScopeScreen(
                state = CredGuardUiState(showSplash = false, configLoaded = true, loading = false),
                listState = rememberLazyListState(),
                onApplyPreset = {},
                onUpdateDraft = {},
                onToggleHardening = {},
            )
        }
    }
}

