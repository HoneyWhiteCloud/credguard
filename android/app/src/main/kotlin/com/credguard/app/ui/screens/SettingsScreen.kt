@file:OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)

package com.credguard.app.ui.screens

import androidx.compose.ui.tooling.preview.Preview
import com.credguard.app.ui.theme.CredGuardTheme
import androidx.compose.foundation.lazy.rememberLazyListState
import com.credguard.app.ui.designsystem.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.credguard.app.R
import com.credguard.app.ui.CredGuardUiState
import com.credguard.app.ui.components.SectionCard
import com.credguard.app.ui.components.SettingSwitchRow
import com.credguard.app.ui.components.pressScale
import com.credguard.app.ui.theme.TabularTextStyle
import com.credguard.app.util.AppLanguage
import com.credguard.app.util.AppUiPreferences

@Composable
fun SettingsScreen(
    state: CredGuardUiState,
    currentLanguage: AppLanguage,
    snackbarHostState: SnackbarHostState?,
    onBack: () -> Unit,
    onUpdateEventBufferSize: (Int) -> Unit,
    onUpdateDaemonLogLines: (Int) -> Unit,
    onToggleDefaultHideSuppressed: (Boolean) -> Unit,
    onToggleReconcileHistorical: (Boolean) -> Unit,
    onPruneAllowlistedHistory: () -> Unit,
    onSelectLanguage: (AppLanguage) -> Unit,
    onToggleSplashAnimation: (Boolean) -> Unit,
    onToggleAutoRefreshOnResume: (Boolean) -> Unit,
    onOpenProjectAbout: () -> Unit,
    onAppearance: (ThemeTraits) -> Unit = {},
    onExportBackup: () -> Unit = {},
    onImportBackup: (Boolean) -> Unit = {},
    onDiagnostics: () -> Unit = {},
    active: Boolean = true,
) {
    val focus = LocalFocusManager.current

    val prefs = state.appPrefs
    var customBufferInput by rememberSaveable(prefs.eventBufferSize) {
        mutableStateOf(prefs.eventBufferSize.toString())
    }

    val parsedCustomBuffer = customBufferInput.toIntOrNull()
    val customBufferValid = parsedCustomBuffer != null &&
        parsedCustomBuffer in AppUiPreferences.MIN_EVENT_BUFFER_SIZE..AppUiPreferences.MAX_EVENT_BUFFER_SIZE
    val customBufferChanged = customBufferValid && parsedCustomBuffer != prefs.eventBufferSize

    fun submitCustomBuffer() {
        if (!customBufferValid || state.busyMessage != null) return
        focus.clearFocus()
        if (customBufferChanged) onUpdateEventBufferSize(customBufferInput.toInt())
    }

    val scrollState = rememberLazyListState()
    CgScaffold(
        activeList = scrollState,
        active = active,
        modifier = Modifier.fillMaxSize(),
        topBar = {
            Column {
                CgTopBar(
                    title = {
                        Text(
                            text = stringResource(R.string.settings_title),
                            maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                            style = topBarTitleStyle(),
                            fontWeight = FontWeight.SemiBold,
                        )
                    },
                    navigationIcon = {
                        CgIconButton(onClick = onBack) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = stringResource(R.string.action_back),
                            )
                        }
                    },
                )
                if (state.busyMessage != null || state.refreshingLogs) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
            }
        },
        snackbarHost = {
            if (snackbarHostState != null) {
                com.credguard.app.ui.components.CredGuardSnackbarHost(hostState = snackbarHostState)
            }
        },
    ) { insets ->
        Box(Modifier.fillMaxSize().consumeWindowInsets(insets).imePadding(), contentAlignment = Alignment.TopCenter) {
            LazyColumn(
                state = scrollState,
                contentPadding = insets,
                modifier = Modifier
                    .widthIn(max = 760.dp)
                    .fillMaxSize()
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item { Spacer(modifier = Modifier.height(4.dp)) }

                item { AppearanceCard(prefs.appearance, onAppearance) }

                // Appearance & Behavior
                item {
                    SectionCard(
                        title = stringResource(R.string.settings_section_appearance_title),
                    ) {
                        Text(
                            text = stringResource(R.string.action_language),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        val langOptions = listOf(
                            AppLanguage.SYSTEM to stringResource(R.string.lang_system),
                            AppLanguage.ZH_CN to stringResource(R.string.lang_zh_cn),
                            AppLanguage.ZH_TW to stringResource(R.string.lang_zh_tw),
                            AppLanguage.EN to stringResource(R.string.lang_en),
                        )
                        FlowRow(
                            modifier = Modifier.selectableGroup(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            for ((lang, label) in langOptions) {
                                val selected = lang == currentLanguage
                                ConfigChip(
                                    selected = selected,
                                    enabled = state.busyMessage == null && !state.loading,
                                    onClick = {
                                        if (lang != currentLanguage) {
                                            onSelectLanguage(lang)
                                        }
                                    },
                                    label = label,
                                )
                            }
                        }

                        if (state.configReady) {
                            Text(
                                stringResource(R.string.edit_languages_note),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                        CgDivider()
                        Spacer(modifier = Modifier.height(6.dp))

                        SettingSwitchRow(
                            title = stringResource(R.string.settings_splash_anim_title),
                            subtitle = stringResource(R.string.settings_splash_anim_desc),
                            checked = prefs.showSplashAnimation,
                            onCheckedChange = onToggleSplashAnimation,
                        )

                        SettingSwitchRow(
                            title = stringResource(R.string.settings_auto_refresh_title),
                            subtitle = stringResource(R.string.settings_auto_refresh_desc),
                            checked = prefs.autoRefreshOnResume,
                            onCheckedChange = onToggleAutoRefreshOnResume,
                        )
                    }
                }

                // Logs & Event Buffer
                item {
                    SectionCard(
                        title = stringResource(R.string.settings_section_logs_title),
                        subtitle = stringResource(R.string.settings_section_logs_subtitle),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = stringResource(R.string.settings_buffer_label),
                                modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            CgSurface(
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.secondaryContainer,
                            ) {
                                Text(
                                    text = "${prefs.eventBufferSize}",
                                    style = MaterialTheme.typography.labelMedium.merge(TabularTextStyle),
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(4.dp))
                        if (state.rootGranted == true && !state.loading && !state.logsReadFailed) Text(
                            text = stringResource(
                                R.string.settings_buffer_status,
                                state.events.size,
                                prefs.eventBufferSize,
                                state.status.totalEvents,
                            ),
                            style = MaterialTheme.typography.bodySmall.merge(TabularTextStyle),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )

                        Spacer(modifier = Modifier.height(8.dp))
                        FlowRow(
                            modifier = Modifier.selectableGroup(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            for (preset in AppUiPreferences.EVENT_BUFFER_PRESETS) {
                                val selected = prefs.eventBufferSize == preset
                                ConfigChip(
                                    selected = selected,
                                    onClick = {
                                        focus.clearFocus()
                                        customBufferInput = preset.toString()
                                        onUpdateEventBufferSize(preset)
                                    },
                                    label = "$preset",
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(10.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            CgTextField(
                                value = customBufferInput,
                                onValueChange = { raw ->
                                    if (raw.length <= 10 && raw.all(Char::isDigit)) customBufferInput = raw
                                },
                                label = { Text(stringResource(R.string.edit_custom)) },
                                isError = !customBufferValid,
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Number,
                                    imeAction = ImeAction.Done,
                                ),
                                keyboardActions = KeyboardActions(
                                    onDone = {
                                        if (customBufferValid) submitCustomBuffer()
                                    },
                                ),
                                modifier = Modifier.weight(1f),
                            )
                            CgTonalButton(
                                onClick = { submitCustomBuffer() },
                                enabled = customBufferChanged && state.busyMessage == null,
                                modifier = Modifier.pressScale(customBufferChanged && state.busyMessage == null),
                            ) {
                                Text(stringResource(R.string.action_apply))
                            }
                        }

                        if (!customBufferValid) {
                            Text(
                                stringResource(
                                    if (customBufferInput.isEmpty()) R.string.rd_err_number else R.string.rd_err_range,
                                    AppUiPreferences.MIN_EVENT_BUFFER_SIZE, AppUiPreferences.MAX_EVENT_BUFFER_SIZE,
                                ),
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = stringResource(R.string.settings_buffer_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )

                        Spacer(modifier = Modifier.height(14.dp))
                        CgDivider()
                        Spacer(modifier = Modifier.height(12.dp))

                        Text(
                            text = stringResource(R.string.settings_daemon_lines_label),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        FlowRow(
                            modifier = Modifier.selectableGroup(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            for (lines in AppUiPreferences.DAEMON_LOG_PRESETS) {
                                val selected = prefs.daemonLogLines == lines
                                ConfigChip(
                                    selected = selected,
                                    onClick = { onUpdateDaemonLogLines(lines) },
                                    label = "$lines",
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(10.dp))
                        CgDivider()
                        Spacer(modifier = Modifier.height(6.dp))

                        SettingSwitchRow(
                            title = stringResource(R.string.settings_default_hide_suppressed_title),
                            subtitle = stringResource(R.string.settings_default_hide_suppressed_desc),
                            checked = prefs.defaultHideSuppressed,
                            onCheckedChange = onToggleDefaultHideSuppressed,
                        )

                        SettingSwitchRow(
                            title = stringResource(R.string.settings_reconcile_history_title),
                            subtitle = stringResource(R.string.settings_reconcile_history_desc),
                            checked = prefs.reconcileHistoricalAllowlist,
                            onCheckedChange = onToggleReconcileHistorical,
                        )

                        Spacer(modifier = Modifier.height(8.dp))
                        val canPrune = state.configReady && !state.logsReadFailed && !state.loading &&
                            state.busyMessage == null && !state.refreshingLogs
                        OutlinedButton(
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                            onClick = onPruneAllowlistedHistory,
                            enabled = canPrune,
                            modifier = Modifier
                                .fillMaxWidth()
                                .pressScale(canPrune),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.CleaningServices,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(stringResource(R.string.settings_btn_prune_history))
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = stringResource(R.string.settings_prune_history_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                item {
                    SectionCard(
                        title = stringResource(R.string.cg_backup),
                        subtitle = stringResource(R.string.cg_backup_desc),
                    ) {
                        val ready = state.configReady && !state.loading && state.busyMessage == null
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            CgButton(onExportBackup, enabled = ready) {
                                Text(stringResource(R.string.cg_export_backup))
                            }
                            CgTonalButton({ onImportBackup(false) }, enabled = ready && !state.hasEdits) {
                                Text(stringResource(R.string.cg_import_replace))
                            }
                            CgTonalButton({ onImportBackup(true) }, enabled = ready) {
                                Text(stringResource(R.string.cg_import_merge))
                            }
                        }
                        if (state.hasEdits) Text(
                            if (state.invalidNumbers.isNotEmpty()) stringResource(R.string.edit_invalid)
                            else stringResource(R.string.rd_unsaved_count, state.dirtyCount),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                item {
                    CgTonalButton(onDiagnostics, Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.cg_diagnostics))
                    }
                }

                // Project & About Entry
                item {
                    SectionCard(
                        title = stringResource(R.string.settings_section_about_title),
                        subtitle = stringResource(R.string.settings_section_about_subtitle),
                    ) {
                        val shape = RoundedCornerShape(14.dp)
                        val versionText = stringResource(R.string.app_version_badge)
                        CgSurface(
                            shape = shape,
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(shape)
                                .clickable(role = Role.Button, onClick = onOpenProjectAbout),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                CgSurface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.primaryContainer,
                                    modifier = Modifier.size(44.dp),
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = Icons.Rounded.Shield,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                            modifier = Modifier.size(24.dp),
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = stringResource(R.string.app_name),
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    Text(
                                        text = versionText,
                                        style = MaterialTheme.typography.bodySmall.merge(TabularTextStyle),
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                }
                                Spacer(modifier = Modifier.width(6.dp))
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }

                item { Spacer(modifier = Modifier.height(24.dp)) }
            }
        }
    }
}

// -------------------------------------------------------------------------------------------
// Previews
// -------------------------------------------------------------------------------------------

@Preview(showBackground = true, name = "Settings Screen Light")
@Composable
fun SettingsScreenPreview() {
    CredGuardTheme(dynamicColor = false) {
        SettingsScreen(
            state = CredGuardUiState(showSplash = false),
            currentLanguage = AppLanguage.SYSTEM,
            snackbarHostState = null,
            onBack = {},
            onUpdateEventBufferSize = {},
            onUpdateDaemonLogLines = {},
            onToggleDefaultHideSuppressed = {},
            onToggleReconcileHistorical = {},
            onPruneAllowlistedHistory = {},
            onSelectLanguage = {},
            onToggleSplashAnimation = {},
            onToggleAutoRefreshOnResume = {},
            onOpenProjectAbout = {},
        )
    }
}

