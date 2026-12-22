package com.credguard.app.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarVisuals
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.tooling.preview.Preview
import com.credguard.app.ui.theme.CredGuardTheme
import com.credguard.app.R
import com.credguard.app.data.AppInfoResolver
import com.credguard.app.data.ResolvedAppInfo
import com.credguard.app.ui.ConfirmRequest
import com.credguard.app.ui.SnackbarNotice

// -------------------------------------------------------------------------------------------
// Snackbar
// -------------------------------------------------------------------------------------------

class CredGuardSnackbarVisuals(
    override val message: String,
    override val actionLabel: String?,
    val isError: Boolean,
) : SnackbarVisuals {
    override val withDismissAction: Boolean = isError
    override val duration: SnackbarDuration =
        if (actionLabel != null || isError) SnackbarDuration.Long else SnackbarDuration.Short
}

fun SnackbarNotice.toVisuals(): CredGuardSnackbarVisuals =
    CredGuardSnackbarVisuals(message = message, actionLabel = actionLabel, isError = isError)

/** Snackbar host that renders error notices with the error container palette. */
@Composable
fun CredGuardSnackbarHost(hostState: SnackbarHostState, modifier: Modifier = Modifier) {
    SnackbarHost(hostState = hostState, modifier = modifier) { data ->
        val isError = (data.visuals as? CredGuardSnackbarVisuals)?.isError == true
        if (isError) {
            Snackbar(
                snackbarData = data,
                containerColor = MaterialTheme.colorScheme.errorContainer,
                contentColor = MaterialTheme.colorScheme.onErrorContainer,
                actionColor = MaterialTheme.colorScheme.error,
                dismissActionContentColor = MaterialTheme.colorScheme.onErrorContainer,
            )
        } else {
            Snackbar(snackbarData = data)
        }
    }
}

// -------------------------------------------------------------------------------------------
// Busy indicator: progress bar + the human-readable operation text that used to be hidden.
// -------------------------------------------------------------------------------------------

@Composable
fun BusyStatusBar(loading: Boolean, busyMessage: String?) {
    Column(modifier = Modifier.fillMaxWidth()) {
        if (loading || busyMessage != null) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }
        AnimatedVisibility(
            visible = busyMessage != null,
            enter = fadeIn() + expandVertically(),
            exit = fadeOut() + shrinkVertically(),
        ) {
            Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = busyMessage.orEmpty(),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

// -------------------------------------------------------------------------------------------
// Confirmation dialogs for irreversible / security-sensitive actions
// -------------------------------------------------------------------------------------------

@Composable
fun ConfirmDialogHost(
    request: ConfirmRequest,
    resolvedApps: Map<Int, ResolvedAppInfo>,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    onExportFirst: () -> Unit,
    onDiscardAndExit: () -> Unit,
) {
    when (request) {
        ConfirmRequest.StopDaemon -> SimpleConfirm(
            title = stringResource(R.string.dialog_stop_title),
            body = stringResource(R.string.dialog_stop_body),
            confirmLabel = stringResource(R.string.dialog_stop_confirm),
            destructive = true,
            onConfirm = onConfirm,
            onDismiss = onDismiss,
        )

        is ConfirmRequest.ClearEvents -> AlertDialog(
            onDismissRequest = onDismiss,
            icon = { Icon(Icons.Rounded.WarningAmber, contentDescription = null) },
            title = { Text(stringResource(R.string.dialog_clear_events_title)) },
            text = {
                Text(stringResource(R.string.rd_dialog_clear_events_body, request.total, request.critical))
            },
            confirmButton = {
                TextButton(onClick = onConfirm) {
                    Text(stringResource(R.string.dialog_clear_events_confirm), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = onExportFirst) { Text(stringResource(R.string.rd_action_export_first)) }
                    TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
                }
            },
        )

        is ConfirmRequest.ResetBaseline -> {
            val tampered = request.tamperedPaths
            AlertDialog(
                onDismissRequest = onDismiss,
                icon = { Icon(Icons.Rounded.WarningAmber, contentDescription = null) },
                title = { Text(stringResource(R.string.rd_dialog_reset_baseline_title)) },
                text = {
                    Column {
                        Text(stringResource(R.string.rd_dialog_reset_baseline_body))
                        if (tampered.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(12.dp))
                            WarningBox(
                                title = stringResource(R.string.rd_dialog_reset_baseline_tampered, tampered.size),
                                lines = tampered.take(5) + if (tampered.size > 5) listOf("…") else emptyList(),
                            )
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = onConfirm) {
                        Text(
                            stringResource(
                                if (tampered.isEmpty()) R.string.rd_action_rebuild else R.string.rd_action_rebuild_anyway,
                            ),
                            color = if (tampered.isEmpty()) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                        )
                    }
                },
                dismissButton = {
                    TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
                },
            )
        }

        is ConfirmRequest.PruneHistory -> SimpleConfirm(
            title = stringResource(R.string.rd_dialog_prune_title),
            body = stringResource(R.string.rd_dialog_prune_body, request.estimated),
            confirmLabel = stringResource(R.string.rd_action_prune),
            destructive = true,
            onConfirm = onConfirm,
            onDismiss = onDismiss,
        )

        is ConfirmRequest.AllowUid -> {
            val info = resolvedApps[request.uid] ?: AppInfoResolver.getCachedInfo(request.uid)
            AlertDialog(
                onDismissRequest = onDismiss,
                title = { Text(stringResource(R.string.rd_dialog_allow_title)) },
                text = {
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            AppIconBadge(info = info, icon = AppInfoResolver.getIcon(request.uid), size = 44.dp)
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = request.label,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "${request.packageName ?: "-"} · UID ${request.uid}",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontFamily = FontFamily.Monospace,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(stringResource(R.string.rd_dialog_allow_body, request.escalationCount))
                        Spacer(modifier = Modifier.height(10.dp))
                        WarningBox(
                            title = stringResource(R.string.rd_dialog_allow_warning_title),
                            lines = listOf(stringResource(R.string.rd_dialog_allow_warning_body)),
                        )
                    }
                },
                confirmButton = {
                    TextButton(onClick = onConfirm) {
                        Text(
                            stringResource(R.string.rd_action_allow_app, request.label),
                            color = MaterialTheme.colorScheme.error,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                },
                dismissButton = {
                    TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
                },
            )
        }

        is ConfirmRequest.LeaveUnsaved -> AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(stringResource(R.string.rd_dialog_leave_title, request.changedCount)) },
            text = { Text(stringResource(R.string.rd_dialog_leave_body)) },
            confirmButton = {
                TextButton(onClick = onConfirm) { Text(stringResource(R.string.action_save_reload)) }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = onDiscardAndExit) {
                        Text(stringResource(R.string.rd_action_discard_exit), color = MaterialTheme.colorScheme.error)
                    }
                    TextButton(onClick = onDismiss) { Text(stringResource(R.string.rd_action_keep_editing)) }
                }
            },
        )
    }
}

@Composable
fun TestNotifyChoiceDialog(
    changedCount: Int,
    onSaveAndTest: () -> Unit,
    onTestSaved: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.rd_dialog_test_title)) },
        text = { Text(stringResource(R.string.rd_dialog_test_body, changedCount)) },
        confirmButton = {
            TextButton(onClick = onSaveAndTest) { Text(stringResource(R.string.rd_action_save_and_test)) }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = onTestSaved) { Text(stringResource(R.string.rd_action_test_saved)) }
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
            }
        },
    )
}

@Composable
private fun SimpleConfirm(
    title: String,
    body: String,
    confirmLabel: String,
    destructive: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = if (destructive) {
            { Icon(Icons.Rounded.WarningAmber, contentDescription = null) }
        } else {
            null
        },
        title = { Text(title) },
        text = { Text(body) },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(
                    confirmLabel,
                    color = if (destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}

@Composable
private fun WarningBox(title: String, lines: List<String>) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.errorContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onErrorContainer,
            )
            for (line in lines) {
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = line,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                )
            }
        }
    }
}

// -------------------------------------------------------------------------------------------
// Previews
// -------------------------------------------------------------------------------------------

@Preview(showBackground = true, name = "Busy Status Bar")
@Composable
fun BusyStatusBarPreview() {
    CredGuardTheme(dynamicColor = false) {
        Column {
            BusyStatusBar(loading = true, busyMessage = "正在更新策略配置…")
        }
    }
}

@Preview(showBackground = true, name = "Confirm Stop Daemon Dialog")
@Composable
fun ConfirmStopDaemonPreview() {
    CredGuardTheme(dynamicColor = false) {
        ConfirmDialogHost(
            request = ConfirmRequest.StopDaemon,
            resolvedApps = emptyMap(),
            onConfirm = {},
            onDismiss = {},
            onExportFirst = {},
            onDiscardAndExit = {},
        )
    }
}

@Preview(showBackground = true, name = "Test Notify Choice Dialog")
@Composable
fun TestNotifyChoiceDialogPreview() {
    CredGuardTheme(dynamicColor = false) {
        TestNotifyChoiceDialog(
            changedCount = 3,
            onSaveAndTest = {},
            onTestSaved = {},
            onDismiss = {},
        )
    }
}

