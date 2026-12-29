package com.credguard.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import com.credguard.app.R
import com.credguard.app.data.EventRecord

// Short labels omit the UID, file path or reason already shown in the record.
private val eventLabels = mapOf(
    "uid_escalation" to R.string.logs_uid_escalation,
    "commit_creds_escalation" to R.string.logs_creds_escalation,
    "uid_restoration" to R.string.logs_uid_restoration,
    "privileged_exec" to R.string.logs_privileged_exec,
    "file_integrity_mismatch" to R.string.logs_integrity_mismatch,
    "module_load" to R.string.notif_title_module_load,
    "selinux_write_enforce" to R.string.notif_title_selinux_write,
    "selinux_permissive" to R.string.notif_title_selinux_permissive,
    "selinux_permissive_initial" to R.string.notif_title_selinux_permissive,
    "ktls_attach" to R.string.notif_title_ktls,
    "cap_escalation" to R.string.notif_title_cap_escalation,
    "seccomp_bypass" to R.string.notif_title_seccomp_bypass,
    "root_persistence_tamper" to R.string.notif_title_root_persistence,
    "root_grant_changed" to R.string.notif_title_root_grant_changed,
    "usermodehelper_tamper" to R.string.notif_title_umh_tamper,
    "test" to R.string.notif_title_test,
)

@Composable
internal fun logEventLabel(event: String): String =
    eventLabels[event]?.let { stringResource(it) } ?: event

/** The list, clipboard and export sheet must use the same translations and search criteria. */
@Composable
internal fun CredGuardUiState.rememberFilteredEvents(enabled: Boolean = true): List<EventRecord> {
    val resources = LocalResources.current
    val locale = LocalLocale.current
    val names = remember(resources, locale) { eventLabels.mapValues { resources.getString(it.value) } }
    return remember(enabled, events, resolvedApps, eventFilter, hideSuppressed, searchQuery, names) {
        if (enabled) filteredLogEvents(names) else emptyList()
    }
}
