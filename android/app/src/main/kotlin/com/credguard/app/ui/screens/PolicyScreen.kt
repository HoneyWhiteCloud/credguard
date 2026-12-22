@file:OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)

package com.credguard.app.ui.screens

import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.foundation.lazy.rememberLazyListState
import com.credguard.app.ui.theme.CredGuardTheme
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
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
import com.credguard.app.ui.theme.TabularTextStyle
import java.util.Locale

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
    var showAppPicker by remember { mutableStateOf(false) }
    val pathValidator = rememberAbsolutePathValidator()
    val resources = LocalResources.current
    fun removedMsg(label: String) = resources.getString(R.string.rd_msg_removed, label)

    val ktlsComms = cfg.allowedSyscallComms["ktls"].orEmpty()
    val advancedWhitelistCount = cfg.allowedEscalationExes.size + cfg.allowedEscalationComms.size + ktlsComms.size

    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { Spacer(modifier = Modifier.height(4.dp)) }

        // Card 1 (Top): Whitelist & Auto-Allow
        item {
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
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            Text(
                                                text = "${entry.packageName.ifBlank { "-" }} · UID ${entry.appId}",
                                                style = MaterialTheme.typography.labelSmall.merge(TabularTextStyle),
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Surface(
                                            shape = RoundedCornerShape(8.dp),
                                            color = MaterialTheme.colorScheme.secondaryContainer,
                                        ) {
                                            Text(
                                                text = stringResource(allowSourceLabelRes(entry.source)),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.label_manual_uid_whitelist, cfg.allowedEscalationUids.size),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    FilledTonalButton(
                        onClick = {
                            onLoadInstalledApps()
                            showAppPicker = true
                        },
                        modifier = Modifier.pressScale(),
                    ) {
                        Icon(Icons.Rounded.Apps, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(stringResource(R.string.btn_pick_installed_app))
                    }
                }

                ChipListEditor(
                    title = "",
                    items = cfg.allowedEscalationUids.map { it.toString() },
                    placeholder = stringResource(R.string.placeholder_uid_input),
                    numericOnly = true,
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
                                { prev -> prev.copy(allowedEscalationUids = (prev.allowedEscalationUids + uid).distinct()) },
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
                                { prev -> prev.copy(allowedEscalationExes = (prev.allowedEscalationExes + path).distinct()) },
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
                                { prev -> prev.copy(allowedEscalationComms = (prev.allowedEscalationComms + c).distinct()) },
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
                                nextMap["ktls"] = (nextMap["ktls"].orEmpty() + comm).distinct()
                                prev.copy(allowedSyscallComms = nextMap)
                            }
                            onUpdateDraftWithUndo(removedMsg(comm), removeKtls, restoreKtls)
                        },
                    )
                }
            }
        }

        // Card 2: Notifications
        item {
            SectionCard(
                title = stringResource(R.string.section_notify_title),
                subtitle = stringResource(R.string.section_notify_subtitle),
                trailing = {
                    FilledTonalButton(
                        onClick = onTestNotify,
                        enabled = state.busyMessage == null,
                    ) {
                        Text(stringResource(R.string.btn_test_notify))
                    }
                },
            ) {
                SettingSwitchRow(
                    title = stringResource(R.string.switch_notify_enabled_title),
                    subtitle = stringResource(R.string.switch_notify_enabled_desc),
                    checked = cfg.notifyEnabled,
                    onCheckedChange = { v -> onUpdateDraft { it.copy(notifyEnabled = v) } },
                )

                SettingSwitchRow(
                    title = stringResource(R.string.switch_notify_fallback_title),
                    subtitle = stringResource(R.string.switch_notify_fallback_desc),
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
                        modifier = Modifier.weight(1f).pressScale(),
                    ) {
                        Text(stringResource(R.string.btn_open_notif_settings), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    OutlinedButton(
                        onClick = onOptimizeWakeWhitelist,
                        enabled = state.busyMessage == null,
                        modifier = Modifier.weight(1f).pressScale(state.busyMessage == null),
                    ) {
                        Text(stringResource(R.string.btn_optimize_wake), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))
                OutlinedTextField(
                    value = cfg.notifyAppPackage,
                    onValueChange = { pkg -> onUpdateDraft { it.copy(notifyAppPackage = pkg) } },
                    label = { Text(stringResource(R.string.input_notify_package)) },
                    supportingText = { Text(stringResource(R.string.input_notify_package_help)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.label_notify_min_severity),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.height(4.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = cfg.notifyMinSeverity == "critical",
                        onClick = { onUpdateDraft { it.copy(notifyMinSeverity = "critical") } },
                        label = { Text(stringResource(R.string.chip_severity_critical)) },
                    )
                    FilterChip(
                        selected = cfg.notifyMinSeverity == "info",
                        onClick = { onUpdateDraft { it.copy(notifyMinSeverity = "info") } },
                        label = { Text(stringResource(R.string.chip_severity_info)) },
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.label_notify_tag_mode),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.height(4.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = cfg.notifyTagMode == "per_event",
                        onClick = { onUpdateDraft { it.copy(notifyTagMode = "per_event") } },
                        label = { Text(stringResource(R.string.chip_tag_per_event)) },
                    )
                    FilterChip(
                        selected = cfg.notifyTagMode == "single",
                        onClick = { onUpdateDraft { it.copy(notifyTagMode = "single") } },
                        label = { Text(stringResource(R.string.chip_tag_single)) },
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))
                NumberInputField(
                    label = stringResource(R.string.input_notify_cooldown),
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
        }

        // Card 3: Rate Limiting, Polling & Integrity
        item {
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
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    NumberInputField(
                        label = stringResource(R.string.input_rate_limit_secs),
                        value = cfg.rateLimitSecs,
                        min = 0L,
                        max = 3_600L,
                        onValueCommit = { v -> onUpdateDraft { it.copy(rateLimitSecs = v) } },
                        modifier = Modifier.weight(1f),
                    )
                    NumberInputField(
                        label = stringResource(R.string.input_selinux_poll_secs),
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
                        label = stringResource(R.string.input_integrity_poll_secs),
                        value = cfg.integrityPollSecs,
                        min = 0L,
                        max = 3_600L,
                        onValueCommit = { v -> onUpdateDraft { it.copy(integrityPollSecs = v) } },
                        modifier = Modifier.weight(1f),
                    )
                    NumberInputField(
                        label = stringResource(R.string.input_max_log_mb),
                        value = (cfg.maxLogBytes / (1024L * 1024L)).coerceAtLeast(1L),
                        min = 1L,
                        max = 100L,
                        onValueCommit = { mb -> onUpdateDraft { it.copy(maxLogBytes = mb * 1024L * 1024L) } },
                        modifier = Modifier.weight(1f),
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
                                { prev -> prev.copy(integrityFiles = (prev.integrityFiles + p).distinct()) },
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
                                { prev -> prev.copy(watchedParentDaemons = (prev.watchedParentDaemons + p).distinct()) },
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
                                { prev -> prev.copy(suspiciousExecPrefixes = (prev.suspiciousExecPrefixes + p).distinct()) },
                            )
                        },
                    )
                }
            }
        }

        item { Spacer(modifier = Modifier.height(20.dp)) }
    }

    if (showAppPicker) {
        InstalledAppPickerSheet(
            apps = state.installedApps,
            loading = state.loadingInstalledApps,
            selectedUids = cfg.allowedEscalationUids.toSet(),
            onToggleUid = { uid, checked ->
                onUpdateDraft { prev ->
                    val next = if (checked) {
                        (prev.allowedEscalationUids + uid).distinct()
                    } else {
                        prev.allowedEscalationUids - uid
                    }
                    prev.copy(allowedEscalationUids = next)
                }
            },
            onDismiss = { showAppPicker = false },
        )
    }
}

@Composable
private fun InstalledAppPickerSheet(
    apps: List<InstalledAppItem>,
    loading: Boolean,
    selectedUids: Set<Int>,
    onToggleUid: (Int, Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var showSystem by remember { mutableStateOf(false) }

    val filtered = remember(apps, query, showSystem) {
        val q = query.trim().lowercase(Locale.getDefault())
        apps.filter { app ->
            if (!showSystem && app.isSystem && app.uid !in selectedUids) return@filter false
            if (q.isEmpty()) return@filter true
            app.label.lowercase(Locale.getDefault()).contains(q) ||
                app.packageName.lowercase(Locale.getDefault()).contains(q) ||
                app.uid.toString().contains(q)
        }
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.82f)
                .padding(horizontal = 16.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.dialog_pick_app_title),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                )
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.action_close))
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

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
                placeholder = { Text(stringResource(R.string.dialog_pick_app_search)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            Spacer(modifier = Modifier.height(6.dp))

            FilterChip(
                selected = showSystem,
                onClick = { showSystem = !showSystem },
                label = { Text(stringResource(R.string.dialog_pick_app_show_system)) },
            )

            Spacer(modifier = Modifier.height(6.dp))
            HorizontalDivider()

            when {
                loading -> {
                    Box(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 36.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator()
                    }
                }
                filtered.isEmpty() -> {
                    Text(
                        text = stringResource(R.string.dialog_pick_app_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 24.dp),
                    )
                }
                else -> {
                    LazyColumn(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        items(items = filtered, key = { it.uid }) { app ->
                            val checked = app.uid in selectedUids
                            val info = ResolvedAppInfo(app.uid, app.label, app.packageName, app.isSystem)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable { onToggleUid(app.uid, !checked) }
                                    .padding(horizontal = 4.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                AppIconBadge(
                                    info = info,
                                    icon = AppInfoResolver.getIcon(app.uid),
                                    size = 36.dp,
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = app.label,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = "${app.packageName} · UID ${app.uid}",
                                        style = MaterialTheme.typography.labelSmall.merge(TabularTextStyle),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Checkbox(
                                    checked = checked,
                                    onCheckedChange = { onToggleUid(app.uid, it) },
                                )
                            }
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
@Composable
fun PolicyScreenPreview() {
    CredGuardTheme(dynamicColor = false) {
        Surface {
            PolicyScreen(
                state = CredGuardUiState(showSplash = false),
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

