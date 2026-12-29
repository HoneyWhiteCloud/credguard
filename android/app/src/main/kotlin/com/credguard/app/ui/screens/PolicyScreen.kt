@file:OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)

package com.credguard.app.ui.screens

import android.content.Intent
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.credguard.app.R
import com.credguard.app.data.ALL_NOTIFY_EVENTS
import com.credguard.app.data.AppInfoResolver
import com.credguard.app.data.CredGuardConfig
import com.credguard.app.data.InstalledAppItem
import com.credguard.app.data.ResolvedAppInfo
import com.credguard.app.data.allowSourceLabelRes
import com.credguard.app.ui.CredGuardUiState
import com.credguard.app.ui.components.AppIconBadge
import com.credguard.app.ui.components.ChipListEditor
import com.credguard.app.ui.components.ExpandableRowSection
import com.credguard.app.ui.components.NumberInputField
import com.credguard.app.ui.components.SectionCard
import com.credguard.app.ui.components.SettingSwitchRow
import com.credguard.app.ui.components.pressScale
import com.credguard.app.ui.components.rememberAbsolutePathValidator
import com.credguard.app.ui.theme.CredGuardTheme
import com.credguard.app.ui.theme.TabularTextStyle
import com.credguard.app.ui.validNotifyPackage

@Composable
fun PolicyScreen(
    state: CredGuardUiState,
    listState: LazyListState,
    onUpdateDraft: ((CredGuardConfig) -> CredGuardConfig) -> Unit,
    onUpdateDraftWithUndo: (
        message: String,
        apply: (CredGuardConfig) -> CredGuardConfig,
        revert: (CredGuardConfig) -> CredGuardConfig,
    ) -> Unit,
    onTestNotify: () -> Unit,
    onOptimizeWakeWhitelist: () -> Unit,
    onLoadInstalledApps: () -> Unit,
) {
    val context = LocalContext.current
    val cfg = state.draftConfig
    var showAppPicker by rememberSaveable { mutableStateOf(false) }
    val pathValidator = rememberAbsolutePathValidator()
    val resources = LocalResources.current
    fun removedMsg(label: String) = resources.getString(R.string.rd_msg_removed, label)

    val ktlsComms = cfg.allowedSyscallComms["ktls"].orEmpty()
    val advancedWhitelistCount = cfg.allowedEscalationExes.size + cfg.allowedEscalationComms.size + ktlsComms.size

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "allowlist") {
            SectionCard(
                title = stringResource(R.string.section_whitelist_title),
                subtitle = stringResource(R.string.section_whitelist_subtitle),
            ) {
                SettingSwitchRow(
                    title = stringResource(R.string.switch_auto_self_mgr_title),
                    subtitle = stringResource(R.string.switch_auto_self_mgr_desc),
                    checked = cfg.autoAllowSelfAndManagers,
                    onCheckedChange = { v -> onUpdateDraft { it.copy(autoAllowSelfAndManagers = v) } },
                )

                SettingSwitchRow(
                    title = stringResource(R.string.switch_auto_root_apps_title),
                    subtitle = stringResource(R.string.switch_auto_root_apps_desc),
                    checked = cfg.autoAllowRootGrantedApps,
                    onCheckedChange = { v -> onUpdateDraft { it.copy(autoAllowRootGrantedApps = v) } },
                )

                Spacer(modifier = Modifier.height(8.dp))

                ExpandableRowSection(
                    title = stringResource(R.string.auto_allowed_preview_title, state.autoAllowedEntries.size),
                ) {
                    if (cfg.autoAllowRootGrantedApps != state.savedConfig.autoAllowRootGrantedApps ||
                        cfg.autoAllowSelfAndManagers != state.savedConfig.autoAllowSelfAndManagers
                    ) {
                        Text(
                            text = stringResource(R.string.refine_auto_preview),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    if (state.autoAllowedEntries.isEmpty()) {
                        Text(
                            text = stringResource(R.string.auto_allowed_empty),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
                        )
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            for (entry in state.autoAllowedEntries) {
                                val resolved = state.resolvedApps[entry.appId] ?: AppInfoResolver.getCachedInfo(entry.appId)
                                val icon = AppInfoResolver.getIcon(entry.appId)
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainer,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        AppIconBadge(info = resolved, icon = icon, size = 32.dp)
                                        Spacer(modifier = Modifier.width(10.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = resolved?.label ?: entry.packageName.ifBlank { "UID ${entry.appId}" },
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = FontWeight.Medium,
                                            )
                                            Text(
                                                text = "UID ${entry.appId} · ${stringResource(allowSourceLabelRes(entry.source))}",
                                                style = MaterialTheme.typography.labelMedium.merge(TabularTextStyle),
                                                color = MaterialTheme.colorScheme.primary,
                                            )
                                            if (entry.packageName.isNotBlank() && resolved?.label != null) {
                                                Text(
                                                    text = entry.packageName,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))
                HorizontalDivider()
                Spacer(modifier = Modifier.height(16.dp))
                Text(
                    text = stringResource(R.string.label_manual_uid_whitelist, cfg.allowedEscalationUids.size),
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    text = stringResource(R.string.refine_uid_scope),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.height(8.dp))
                FilledTonalButton(
                    onClick = { showAppPicker = true },
                    modifier = Modifier.fillMaxWidth().pressScale(),
                ) {
                    Icon(Icons.Rounded.Apps, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(stringResource(R.string.btn_pick_installed_app))
                }

                ChipListEditor(
                    title = "",
                    items = cfg.allowedEscalationUids.map { it.toString() },
                    placeholder = stringResource(R.string.placeholder_uid_input),
                    numericOnly = true,
                    validator = { raw ->
                        if (raw.toIntOrNull()?.let { it in cfg.allowedEscalationUids } == true) {
                            resources.getString(R.string.rd_err_duplicate)
                        } else null
                    },
                    labelFormatter = { uidStr ->
                        val uid = uidStr.toIntOrNull()
                        val app = uid?.let { state.resolvedApps[it] ?: AppInfoResolver.getCachedInfo(it) }
                        if (app != null) "${app.label} ($uidStr)" else "UID $uidStr"
                    },
                    onAdd = { raw ->
                        raw.toIntOrNull()?.let { uid ->
                            onUpdateDraft { prev ->
                                prev.copy(allowedEscalationUids = (prev.allowedEscalationUids + uid).distinct())
                            }
                        }
                    },
                    onRemove = { raw ->
                        raw.toIntOrNull()?.let { uid ->
                            val app = state.resolvedApps[uid] ?: AppInfoResolver.getCachedInfo(uid)
                            onUpdateDraftWithUndo(
                                removedMsg(app?.label?.let { "$it ($uid)" } ?: "UID $uid"),
                                { prev -> prev.copy(allowedEscalationUids = prev.allowedEscalationUids - uid) },
                                { prev -> prev.copy(allowedEscalationUids = restoreRule(cfg.allowedEscalationUids, prev.allowedEscalationUids, uid)) },
                            )
                        }
                    },
                )

                Spacer(modifier = Modifier.height(8.dp))

                ExpandableRowSection(
                    title = stringResource(R.string.expand_advanced_whitelist, advancedWhitelistCount),
                ) {
                    ChipListEditor(
                        title = stringResource(R.string.label_allowed_exes),
                        items = cfg.allowedEscalationExes,
                        placeholder = "/data/adb/ksud",
                        validator = pathValidator,
                        onAdd = { path -> onUpdateDraft { prev -> prev.copy(allowedEscalationExes = prev.allowedEscalationExes + path) } },
                        onRemove = { path ->
                            onUpdateDraftWithUndo(
                                removedMsg(path),
                                { prev -> prev.copy(allowedEscalationExes = prev.allowedEscalationExes - path) },
                                { prev -> prev.copy(allowedEscalationExes = restoreRule(cfg.allowedEscalationExes, prev.allowedEscalationExes, path)) },
                            )
                        },
                    )

                    ChipListEditor(
                        title = stringResource(R.string.label_allowed_comms),
                        items = cfg.allowedEscalationComms,
                        placeholder = stringResource(R.string.placeholder_keep_empty),
                        onAdd = { c -> onUpdateDraft { prev -> prev.copy(allowedEscalationComms = prev.allowedEscalationComms + c) } },
                        onRemove = { c ->
                            onUpdateDraftWithUndo(
                                removedMsg(c),
                                { prev -> prev.copy(allowedEscalationComms = prev.allowedEscalationComms - c) },
                                { prev -> prev.copy(allowedEscalationComms = restoreRule(cfg.allowedEscalationComms, prev.allowedEscalationComms, c)) },
                            )
                        },
                    )

                    ChipListEditor(
                        title = stringResource(R.string.label_ktls_comms),
                        items = ktlsComms,
                        placeholder = stringResource(R.string.placeholder_usually_empty),
                        onAdd = { comm ->
                            onUpdateDraft { prev ->
                                val nextMap = prev.allowedSyscallComms.toMutableMap()
                                nextMap["ktls"] = (nextMap["ktls"].orEmpty() + comm).distinct()
                                prev.copy(allowedSyscallComms = nextMap)
                            }
                        },
                        onRemove = { comm ->
                            val removeKtls: (CredGuardConfig) -> CredGuardConfig = { prev ->
                                val nextMap = prev.allowedSyscallComms.toMutableMap()
                                val remaining = nextMap["ktls"].orEmpty() - comm
                                if (remaining.isEmpty()) nextMap.remove("ktls") else nextMap["ktls"] = remaining
                                prev.copy(allowedSyscallComms = nextMap)
                            }
                            val restoreKtls: (CredGuardConfig) -> CredGuardConfig = { prev ->
                                val nextMap = prev.allowedSyscallComms.toMutableMap()
                                nextMap["ktls"] = restoreRule(ktlsComms, nextMap["ktls"].orEmpty(), comm)
                                prev.copy(allowedSyscallComms = nextMap)
                            }
                            onUpdateDraftWithUndo(removedMsg(comm), removeKtls, restoreKtls)
                        },
                    )
                }
            }
        }

        item(key = "notifications") {
            SectionCard(title = stringResource(R.string.section_notify_title)) {
                SettingSwitchRow(
                    title = stringResource(R.string.switch_notify_enabled_title),
                    subtitle = stringResource(R.string.switch_notify_enabled_desc),
                    checked = cfg.notifyEnabled,
                    onCheckedChange = { v -> onUpdateDraft { it.copy(notifyEnabled = v) } },
                )

                SettingSwitchRow(
                    title = stringResource(R.string.cfg_fallback),
                    subtitle = stringResource(R.string.cfg_fallback_help),
                    checked = cfg.notifyFallbackShell,
                    onCheckedChange = { v -> onUpdateDraft { it.copy(notifyFallbackShell = v) } },
                )

                Spacer(modifier = Modifier.height(12.dp))
                val packageInvalid = !cfg.validNotifyPackage
                val noDelivery = cfg.notifyEnabled && cfg.notifyAppPackage.isBlank() && !cfg.notifyFallbackShell
                val packageHint = stringResource(
                    when {
                        packageInvalid -> R.string.cfg_invalid_package
                        noDelivery -> R.string.cfg_no_delivery
                        else -> R.string.input_notify_package_help
                    },
                )
                OutlinedTextField(
                    value = cfg.notifyAppPackage,
                    onValueChange = { pkg -> onUpdateDraft { it.copy(notifyAppPackage = pkg) } },
                    label = { Text(stringResource(R.string.cfg_package_label)) },
                    supportingText = {
                        if (noDelivery) Text(packageHint, color = MaterialTheme.colorScheme.tertiary)
                        else Text(packageHint)
                    },
                    isError = packageInvalid,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Done),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().semantics {
                        if (packageInvalid) error(packageHint)
                    },
                )

                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.label_notify_min_severity),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.height(4.dp))
                FlowRow(
                    modifier = Modifier.selectableGroup(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ConfigChip(
                        selected = cfg.notifyMinSeverity == "critical",
                        onClick = { onUpdateDraft { it.copy(notifyMinSeverity = "critical") } },
                        label = stringResource(R.string.chip_severity_critical),
                    )
                    ConfigChip(
                        selected = cfg.notifyMinSeverity == "info",
                        onClick = { onUpdateDraft { it.copy(notifyMinSeverity = "info") } },
                        label = stringResource(R.string.chip_severity_info),
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.label_notify_tag_mode),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.height(4.dp))
                FlowRow(
                    modifier = Modifier.selectableGroup(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ConfigChip(
                        selected = cfg.notifyTagMode == "per_event",
                        onClick = { onUpdateDraft { it.copy(notifyTagMode = "per_event") } },
                        label = stringResource(R.string.chip_tag_per_event),
                    )
                    ConfigChip(
                        selected = cfg.notifyTagMode == "single",
                        onClick = { onUpdateDraft { it.copy(notifyTagMode = "single") } },
                        label = stringResource(R.string.chip_tag_single),
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))
                NumberInputField(
                    field = R.string.input_notify_cooldown,
                    value = cfg.notifyCooldownSecs,
                    min = 0L,
                    max = 3_600L,
                    onValueCommit = { v -> onUpdateDraft { it.copy(notifyCooldownSecs = v) } },
                    modifier = Modifier.fillMaxWidth(),
                )

                Spacer(modifier = Modifier.height(10.dp))
                val eventsSummary = if (cfg.notifyEvents.isEmpty()) {
                    stringResource(R.string.notify_events_all_summary)
                } else {
                    stringResource(R.string.notify_events_count_summary, cfg.notifyEvents.size)
                }
                ExpandableRowSection(
                    title = stringResource(R.string.expand_notify_events, eventsSummary),
                    initialExpanded = cfg.notifyEvents.isNotEmpty(),
                ) {
                    Text(
                        text = stringResource(R.string.cfg_events_help),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        ConfigChip(
                            selected = cfg.notifyEvents.isEmpty(),
                            label = stringResource(R.string.cfg_all_events),
                            onClick = { onUpdateDraft { it.copy(notifyEvents = emptyList()) } },
                        )
                        // Preserve visibility of event names introduced by a newer daemon.
                        for (ev in (ALL_NOTIFY_EVENTS + state.savedConfig.notifyEvents + cfg.notifyEvents).distinct()) {
                            ConfigChip(
                                selected = ev in cfg.notifyEvents,
                                multiSelect = true,
                                onClick = {
                                    onUpdateDraft { prev ->
                                        prev.copy(notifyEvents = toggleOption(prev.notifyEvents, ev, state.savedConfig.notifyEvents))
                                    }
                                },
                                label = ev,
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))
                HorizontalDivider()
                Spacer(modifier = Modifier.height(12.dp))
                if (state.savedConfig.notifyAppPackage != cfg.notifyAppPackage) {
                    Text(
                        text = stringResource(
                            R.string.cfg_saved_wake,
                            state.savedConfig.notifyAppPackage.ifBlank { context.packageName },
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                val idle = state.busyMessage == null && !state.loading
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    FilledTonalButton(onClick = onTestNotify, enabled = idle) {
                        Text(stringResource(R.string.btn_test_notify))
                    }
                    OutlinedButton(
                        onClick = {
                            val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                            }
                            runCatching { context.startActivity(intent) }.onFailure {
                                Toast.makeText(context, R.string.cfg_settings_unavailable, Toast.LENGTH_SHORT).show()
                            }
                        },
                    ) { Text(stringResource(R.string.btn_open_notif_settings)) }
                    OutlinedButton(onClick = onOptimizeWakeWhitelist, enabled = idle) {
                        Text(stringResource(R.string.btn_optimize_wake))
                    }
                }
            }
        }

        item(key = "limits") {
            SectionCard(
                title = stringResource(R.string.section_limits_title),
                subtitle = stringResource(R.string.section_limits_subtitle),
            ) {
                SettingSwitchRow(
                    title = stringResource(R.string.switch_rate_limit_group_title),
                    subtitle = stringResource(R.string.switch_rate_limit_group_desc),
                    checked = cfg.rateLimitByUidComm,
                    onCheckedChange = { v -> onUpdateDraft { it.copy(rateLimitByUidComm = v) } },
                )

                Spacer(modifier = Modifier.height(8.dp))
                ConfigFields { fieldModifier ->
                    NumberInputField(
                        field = R.string.input_rate_limit_secs,
                        value = cfg.rateLimitSecs,
                        min = 0L,
                        max = 3_600L,
                        onValueCommit = { v -> onUpdateDraft { it.copy(rateLimitSecs = v) } },
                        modifier = fieldModifier,
                    )
                    NumberInputField(
                        field = R.string.cfg_selinux_poll,
                        value = cfg.selinuxPollSecs,
                        min = 0L,
                        max = 3_600L,
                        onValueCommit = { v -> onUpdateDraft { it.copy(selinuxPollSecs = v) } },
                        modifier = fieldModifier,
                    )
                    NumberInputField(
                        field = R.string.input_integrity_poll_secs,
                        value = cfg.integrityPollSecs,
                        min = 0L,
                        max = 3_600L,
                        onValueCommit = { v -> onUpdateDraft { it.copy(integrityPollSecs = v) } },
                        modifier = fieldModifier,
                    )
                    NumberInputField(
                        field = R.string.input_max_log_mb,
                        value = (cfg.maxLogBytes / (1024L * 1024L)).coerceAtLeast(1L),
                        min = 1L,
                        max = 100L,
                        onValueCommit = { mb -> onUpdateDraft { it.copy(maxLogBytes = mb * 1024L * 1024L) } },
                        modifier = fieldModifier,
                    )
                }

                if (cfg.selinuxPollSecs == 0L) {
                    Text(
                        text = stringResource(R.string.cfg_selinux_auto),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(modifier = Modifier.height(10.dp))
                ExpandableRowSection(
                    title = stringResource(
                        R.string.expand_advanced_rules,
                        cfg.integrityFiles.size,
                        cfg.watchedParentDaemons.size,
                        cfg.suspiciousExecPrefixes.size,
                    ),
                ) {
                    ChipListEditor(
                        title = stringResource(R.string.label_integrity_files),
                        items = cfg.integrityFiles,
                        placeholder = "/system/bin/iptables",
                        validator = pathValidator,
                        onAdd = { p -> onUpdateDraft { prev -> prev.copy(integrityFiles = prev.integrityFiles + p) } },
                        onRemove = { p ->
                            onUpdateDraftWithUndo(
                                removedMsg(p),
                                { prev -> prev.copy(integrityFiles = prev.integrityFiles - p) },
                                { prev -> prev.copy(integrityFiles = restoreRule(cfg.integrityFiles, prev.integrityFiles, p)) },
                            )
                        },
                    )

                    ChipListEditor(
                        title = stringResource(R.string.label_parent_daemons),
                        items = cfg.watchedParentDaemons,
                        placeholder = "netd",
                        onAdd = { p -> onUpdateDraft { prev -> prev.copy(watchedParentDaemons = prev.watchedParentDaemons + p) } },
                        onRemove = { p ->
                            onUpdateDraftWithUndo(
                                removedMsg(p),
                                { prev -> prev.copy(watchedParentDaemons = prev.watchedParentDaemons - p) },
                                { prev -> prev.copy(watchedParentDaemons = restoreRule(cfg.watchedParentDaemons, prev.watchedParentDaemons, p)) },
                            )
                        },
                    )

                    ChipListEditor(
                        title = stringResource(R.string.label_suspicious_prefixes),
                        items = cfg.suspiciousExecPrefixes,
                        placeholder = "/data/local/tmp/",
                        onAdd = { p -> onUpdateDraft { prev -> prev.copy(suspiciousExecPrefixes = prev.suspiciousExecPrefixes + p) } },
                        onRemove = { p ->
                            onUpdateDraftWithUndo(
                                removedMsg(p),
                                { prev -> prev.copy(suspiciousExecPrefixes = prev.suspiciousExecPrefixes - p) },
                                { prev -> prev.copy(suspiciousExecPrefixes = restoreRule(cfg.suspiciousExecPrefixes, prev.suspiciousExecPrefixes, p)) },
                            )
                        },
                    )
                }
            }
        }
    }

    if (showAppPicker) {
        LaunchedEffect(Unit) { onLoadInstalledApps() }
        InstalledAppPickerSheet(
            apps = state.installedApps,
            loading = state.loadingInstalledApps,
            selectedUids = cfg.allowedEscalationUids.toSet(),
            grants = state.autoAllowedEntries,
            onApply = { changed ->
                onUpdateDraft { prev ->
                    prev.copy(allowedEscalationUids = applyUidChanges(prev.allowedEscalationUids, changed))
                }
                showAppPicker = false
            },
            onDismiss = { showAppPicker = false },
        )
    }
}

/** Restore the original position without replacing unrelated edits made after the removal. */
internal fun <T> restoreRule(before: List<T>, current: List<T>, removed: T): List<T> = when {
    removed in current -> current
    current == before - removed -> before
    else -> current + removed
}

internal fun applyUidChanges(current: List<Int>, changed: Set<Int>): List<Int> =
    current.filterNot { it in changed } + (changed - current.toSet())

internal fun filterPickerApps(
    apps: List<InstalledAppItem>,
    query: String,
    showSystem: Boolean,
    visibleUids: Set<Int>,
): List<InstalledAppItem> {
    val text = query.trim()
    return apps.filter { app ->
        (!app.isSystem || showSystem || app.uid in visibleUids) &&
            (text.isEmpty() || app.label.contains(text, ignoreCase = true) ||
                app.packageName.contains(text, ignoreCase = true) || app.uid.toString().contains(text))
    }
}

@Composable
internal fun InstalledAppPickerSheet(
    apps: List<InstalledAppItem>,
    loading: Boolean,
    selectedUids: Set<Int>,
    grants: List<com.credguard.app.data.AutoAllowEntry>,
    onApply: (Set<Int>) -> Unit,
    onDismiss: () -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var showSystem by rememberSaveable { mutableStateOf(false) }
    // Dismissal discards local selections without changing the security policy.
    val rootApps = remember(grants) {
        grants.filter { it.source.endsWith("_allowlist") }.map { it.appId }.toSet()
    }
    var toggled by rememberSaveable { mutableStateOf(intArrayOf()) }
    val changed = remember(toggled) { toggled.toSet() }
    val filtered = remember(apps, query, showSystem, selectedUids, changed) {
        filterPickerApps(apps, query, showSystem, selectedUids + changed)
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberBottomSheetState(
            initialValue = SheetValue.Hidden,
            enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
        ),
    ) {
        val focus = LocalFocusManager.current
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.82f)
                .padding(horizontal = 16.dp),
        ) {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
                FilledTonalButton(
                    enabled = changed.isNotEmpty() && !loading,
                    onClick = { onApply(changed) },
                ) { Text(stringResource(R.string.cfg_apply_count, changed.size)) }
            }
            HorizontalDivider()
            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                item(key = "picker_title") {
                    Text(
                        text = stringResource(R.string.dialog_pick_app_title),
                        modifier = Modifier.semantics { heading() },
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = stringResource(R.string.cfg_uid_effect),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                item(key = "picker_search") {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                        trailingIcon = {
                            if (query.isNotEmpty()) {
                                IconButton(onClick = { query = "" }) {
                                    Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.action_clear_search))
                                }
                            }
                        },
                        label = { Text(stringResource(R.string.cfg_search_app)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    ConfigChip(
                        selected = showSystem,
                        multiSelect = true,
                        onClick = { showSystem = !showSystem },
                        label = stringResource(R.string.dialog_pick_app_show_system),
                    )
                }
                when {
                    loading -> item {
                        Box(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 36.dp),
                            contentAlignment = Alignment.Center,
                        ) { CircularProgressIndicator() }
                    }
                    filtered.isEmpty() -> item {
                        Text(
                            text = stringResource(R.string.dialog_pick_app_empty),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 24.dp),
                        )
                    }
                    else -> items(items = filtered, key = { it.uid }) { app ->
                        val checked = (app.uid in selectedUids) != (app.uid in changed)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .toggleable(value = checked, role = Role.Checkbox) {
                                    focus.clearFocus()
                                    toggled = (if (app.uid in changed) changed - app.uid else changed + app.uid).toIntArray()
                                }
                                .padding(horizontal = 4.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            AppIconBadge(
                                info = ResolvedAppInfo(app.uid, app.label, app.packageName, app.isSystem),
                                icon = AppInfoResolver.getIcon(app.uid),
                                size = 36.dp,
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = if (app.uid % 100_000 in rootApps) {
                                        "${app.label} · ${stringResource(R.string.cg_root_granted)}"
                                    } else app.label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                )
                                Text(
                                    text = "UID ${app.uid} · ${app.packageName}",
                                    style = MaterialTheme.typography.bodySmall.merge(TabularTextStyle),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Checkbox(checked = checked, onCheckedChange = null)
                        }
                    }
                }
            }
        }
    }
}

// -------------------------------------------------------------------------------------------
// Previews
// -------------------------------------------------------------------------------------------

@Preview(showBackground = true, name = "Policy Screen Light")
@Preview(showBackground = true, widthDp = 320, fontScale = 1.5f, locale = "zh-rCN", name = "Policy compact")
@Composable
fun PolicyScreenPreview() {
    CredGuardTheme(dynamicColor = false) {
        Surface {
            PolicyScreen(
                state = CredGuardUiState(showSplash = false, configLoaded = true, loading = false),
                listState = rememberLazyListState(),
                onUpdateDraft = {},
                onUpdateDraftWithUndo = { _, _, _ -> },
                onTestNotify = {},
                onOptimizeWakeWhitelist = {},
                onLoadInstalledApps = {},
            )
        }
    }
}

