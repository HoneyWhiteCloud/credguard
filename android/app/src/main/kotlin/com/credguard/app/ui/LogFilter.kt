package com.credguard.app.ui

import com.credguard.app.data.AppInfoResolver
import com.credguard.app.data.EventRecord

internal const val MAX_CLIPBOARD_CHARS = 200_000

/** Refuse a large selection before allocating its full text. Never copy a partial record set. */
internal fun List<EventRecord>.clipboardTextOrNull(): String? {
    val result = StringBuilder()
    for ((index, event) in withIndex()) {
        if (index != 0) result.append('\n')
        if (event.rawJson.length > MAX_CLIPBOARD_CHARS - result.length) return null
        result.append(event.rawJson)
    }
    return result.toString()
}

/** The grouping key is the full source UID, including the Android user, or -1 for system events. */
internal fun appLogQuery(uid: Int): String = if (uid < 0) "uid:none" else "uid:$uid"

/** Keep the screen, clipboard and filtered JSONL export on exactly the same set of events. */
internal fun CredGuardUiState.filteredLogEvents(eventNames: Map<String, String> = emptyMap()): List<EventRecord> {
    val query = searchQuery.trim()
    if (eventFilter == EventFilter.ALL && !hideSuppressed && query.isEmpty()) return events

    // Match an app precisely, even when its package name is shared by multiple profiles, missing
    // from the device, or mentioned in an unrelated event's process details.
    val sourceUid = when {
        query.equals("uid:none", ignoreCase = true) -> -1
        query.startsWith("uid:", ignoreCase = true) ->
            query.substring(4).trim().toIntOrNull()?.takeIf { it >= 0 }
        else -> null
    }
    val matchingNames = if (query.isEmpty() || sourceUid != null) emptySet() else {
        eventNames.filterValues { it.contains(query, ignoreCase = true) }.keys
    }
    return events.filter { event ->
        if (hideSuppressed && event.suppressed) return@filter false
        when (eventFilter) {
            EventFilter.ALL -> Unit
            EventFilter.CRITICAL -> if (event.severity != "critical") return@filter false
            EventFilter.INFO -> if (event.suppressed ||
                (event.severity != "info" && event.severity != "warn")
            ) return@filter false
            EventFilter.SUPPRESSED -> if (!event.suppressed) return@filter false
        }
        if (sourceUid != null) return@filter (event.oldUid ?: -1) == sourceUid
        if (query.isEmpty() || event.event in matchingNames) return@filter true
        val app = event.oldUid?.let { resolvedApps[it] ?: AppInfoResolver.getCachedInfo(it) }
        app?.label?.contains(query, ignoreCase = true) == true ||
            app?.packageName?.contains(query, ignoreCase = true) == true ||
            event.rawJson.contains(query, ignoreCase = true)
    }
}
