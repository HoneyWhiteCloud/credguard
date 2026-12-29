package com.credguard.app.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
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
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.WarningAmber
import com.credguard.app.ui.designsystem.CgDialog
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
import com.credguard.app.ui.ANDROID_USER_OFFSET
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
    saveIssue: String? = null,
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

        is ConfirmRequest.ClearEvents, ConfirmRequest.PruneHistory -> {
            val clear = request as? ConfirmRequest.ClearEvents
            ActionDialog(
                title = stringResource(if (clear == null) R.string.rd_dialog_prune_title else R.string.dialog_clear_events_title),
                message = stringResource(if (clear == null) R.string.rd_dialog_prune_body else R.string.rd_dialog_clear_events_body),
                onDismiss = onDismiss,
                icon = Icons.Rounded.DeleteOutline,
                alternate = DialogAction(stringResource(R.string.rd_action_export_first), onExportFirst, icon = Icons.Rounded.FileDownload),
                confirm = DialogAction(
                    stringResource(if (clear == null) R.string.rd_action_prune else R.string.dialog_clear_events_confirm),
                    onConfirm,
                    destructive = true,
                ),
            ) {
                if (clear != null) EventLogCounts(clear)
            }
        }

        is ConfirmRequest.ResetBaseline -> {
            val tampered = request.tamperedPaths
            CgDialog(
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
                                lines = tampered,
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

        is ConfirmRequest.AllowUid -> {
            val info = resolvedApps[request.uid] ?: AppInfoResolver.getCachedInfo(request.uid)
            val uidLabel = "UID ${request.uid}"
            val label = request.label.ifBlank { uidLabel }
            val details = listOfNotNull(
                uidLabel.takeUnless { it == label },
                request.packageName?.takeIf { it.isNotBlank() },
            )
            CgDialog(
                onDismissRequest = onDismiss,
                title = { Text(stringResource(R.string.rd_dialog_allow_title)) },
                text = {
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            AppIconBadge(info = info, icon = AppInfoResolver.getIcon(request.uid), size = 44.dp)
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (details.isNotEmpty()) {
                                    Text(
                                        text = details.joinToString("\n"),
                                        style = MaterialTheme.typography.bodySmall,
                                        fontFamily = FontFamily.Monospace,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            stringResource(
                                if (request.uid < ANDROID_USER_OFFSET) R.string.rd_dialog_allow_body
                                else R.string.refine_allow_profile,
                                request.escalationCount,
                            ),
                        )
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
                            stringResource(R.string.rd_action_allow_app, uidLabel),
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                },
                dismissButton = {
                    TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
                },
            )
        }

        is ConfirmRequest.LeaveUnsaved -> ActionDialog(
            title = if (saveIssue != null) stringResource(R.string.edit_invalid)
                else stringResource(R.string.rd_dialog_leave_title, request.changedCount),
            message = saveIssue ?: stringResource(request.action.hint),
            onDismiss = onDismiss,
            cancelLabel = stringResource(R.string.rd_action_keep_editing),
            alternate = DialogAction(stringResource(R.string.rd_action_discard_exit), onDiscardAndExit, destructive = true),
            confirm = if (saveIssue == null) DialogAction(stringResource(R.string.edit_save_and_exit), onConfirm) else null,
        )
    }
}

@Composable
fun TestNotifyChoiceDialog(
    changedCount: Int,
    onSaveAndTest: () -> Unit,
    onTestSaved: () -> Unit,
    saveIssue: String? = null,
    onDismiss: () -> Unit,
) {
    ActionDialog(
        title = stringResource(R.string.rd_dialog_test_title),
        message = saveIssue ?: stringResource(R.string.rd_dialog_test_body, changedCount),
        onDismiss = onDismiss,
        alternate = DialogAction(stringResource(R.string.rd_action_test_saved), onTestSaved),
        confirm = if (saveIssue == null) DialogAction(stringResource(R.string.rd_action_save_and_test), onSaveAndTest) else null,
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
    CgDialog(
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

