@file:OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)

package com.credguard.app.ui.screens

import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.foundation.lazy.rememberLazyListState
import com.credguard.app.ui.theme.CredGuardTheme
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.FolderZip
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.credguard.app.R
import com.credguard.app.data.AppInfoResolver
import com.credguard.app.data.EventRecord
import com.credguard.app.data.ResolvedAppInfo
import com.credguard.app.data.allowSourceLabelRes
import com.credguard.app.ui.CredGuardUiState
import com.credguard.app.ui.EventFilter
import com.credguard.app.ui.LogSourceTab
import com.credguard.app.ui.components.AppIconBadge
import com.credguard.app.ui.components.pressScale
import com.credguard.app.ui.theme.TabularTextStyle
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.delay

private data class AppEventGroup(
    val uid: Int,
    val info: ResolvedAppInfo?,
    val events: List<EventRecord>,
    val criticalCount: Int,
    val latestTsMs: Long,
)

@Composable
fun LogsScreen(
    state: CredGuardUiState,
    listState: LazyListState,
    onSelectLogSource: (LogSourceTab) -> Unit,
    onSetFilter: (EventFilter) -> Unit,
    onToggleHideSuppressed: (Boolean) -> Unit,
    onSearchChange: (String) -> Unit,
    onClearFilters: () -> Unit,
    onRefresh: () -> Unit,
    onOpenExportSheet: () -> Unit,
    onOpenSettings: () -> Unit,
    onRequestClearEvents: () -> Unit,
    onCopyText: (String, String) -> Unit,
    onAllowUidNow: (Int) -> Unit,
    onShowAllForApp: (Int, String?) -> Unit,
    onFocusHandled: (Boolean) -> Unit,
) {
    val q = state.searchQuery.trim().lowercase(Locale.getDefault())
    val filteredEvents = remember(state.events, state.resolvedApps, state.eventFilter, state.hideSuppressed, q) {
        state.events.filter { ev ->
            if (state.hideSuppressed && ev.suppressed) return@filter false
            when (state.eventFilter) {
                EventFilter.ALL -> {}
                EventFilter.CRITICAL -> if (ev.severity != "critical") return@filter false
                EventFilter.INFO -> if ((ev.severity != "info" && ev.severity != "warn") || ev.suppressed) return@filter false
                EventFilter.SUPPRESSED -> if (!ev.suppressed) return@filter false
            }
            if (q.isEmpty()) return@filter true
            val app = ev.oldUid?.let { state.resolvedApps[it] ?: AppInfoResolver.getCachedInfo(it) }
            ev.rawJson.lowercase(Locale.getDefault()).contains(q) ||
                app?.label?.lowercase(Locale.getDefault())?.contains(q) == true ||
                app?.packageName?.lowercase(Locale.getDefault())?.contains(q) == true
        }
    }

    val groupedByApp = remember(filteredEvents, state.resolvedApps) {
        filteredEvents
            .groupBy { it.oldUid ?: -1 }
            .map { (uid, list) ->
                val info = if (uid >= 0) state.resolvedApps[uid] ?: AppInfoResolver.getCachedInfo(uid) else null
                AppEventGroup(
                    uid = uid,
                    info = info,
                    events = list,
                    criticalCount = list.count { it.severity == "critical" && !it.suppressed },
                    latestTsMs = list.maxOfOrNull { it.unixTsMs } ?: 0L,
                )
            }
            .sortedWith(
                compareByDescending<AppEventGroup> { it.criticalCount }
                    .thenByDescending { it.latestTsMs },
            )
    }

    // Keys are position-independent (event_id or content hash), so a refresh that prepends new
    // events keeps the right card expanded instead of shifting state to a neighbour.
    var expandedKey by rememberSaveable { mutableStateOf<String?>(null) }
    var expandedAppUid by rememberSaveable { mutableStateOf<Int?>(null) }
    var highlightKey by remember { mutableStateOf<String?>(null) }

    val bufferCapReached = state.logSource != LogSourceTab.DAEMON &&
        state.events.size >= state.appPrefs.eventBufferSize
    // Items rendered before the first event row: top spacer, toolbar card, optional cap banner.
    val headerCount = 2 + if (bufferCapReached) 1 else 0

    // Scroll to + expand + briefly highlight the event requested by a notification / Overview.
    val focusKey = state.focusEventKey
    LaunchedEffect(focusKey, filteredEvents, state.refreshingLogs, state.logSource) {
        if (focusKey == null || state.logSource != LogSourceTab.EVENTS) return@LaunchedEffect
        val idx = filteredEvents.indexOfFirst { it.key == focusKey }
        if (idx >= 0) {
            expandedKey = focusKey
            highlightKey = focusKey
            listState.animateScrollToItem(headerCount + idx)
            onFocusHandled(true)
        } else if (!state.refreshingLogs) {
            onFocusHandled(false)
        }
    }
    LaunchedEffect(highlightKey) {
        if (highlightKey != null) {
            delay(1_800)
            highlightKey = null
        }
    }

    PullToRefreshBox(
        isRefreshing = state.refreshingLogs,
        onRefresh = onRefresh,
        modifier = Modifier.fillMaxSize(),
    ) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item(key = "top_spacer") { Spacer(modifier = Modifier.height(4.dp)) }

            item(key = "toolbar") {
                ElevatedCard(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.elevatedCardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    ),
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                            LogSourceTab.entries.forEachIndexed { index, tab ->
                                SegmentedButton(
                                    selected = state.logSource == tab,
                                    onClick = { onSelectLogSource(tab) },
                                    shape = SegmentedButtonDefaults.itemShape(index = index, count = LogSourceTab.entries.size),
                                ) {
                                    val text = when (tab) {
                                        LogSourceTab.EVENTS -> stringResource(tab.labelRes, state.events.size)
                                        LogSourceTab.BY_APP, LogSourceTab.DAEMON -> stringResource(tab.labelRes)
                                    }
                                    Text(text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(8.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            FilledTonalButton(
                                onClick = onOpenExportSheet,
                                enabled = state.busyMessage == null,
                                modifier = Modifier.weight(1f).pressScale(state.busyMessage == null),
                            ) {
                                Icon(Icons.Rounded.FolderZip, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(stringResource(R.string.action_export), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            OutlinedButton(
                                onClick = {
                                    val payload = if (state.logSource != LogSourceTab.DAEMON) {
                                        filteredEvents.joinToString("\n") { it.rawJson }
                                    } else {
                                        state.daemonLog
                                    }
                                    onCopyText("CredGuard Logs", payload)
                                },
                                modifier = Modifier.weight(1f).pressScale(),
                            ) {
                                Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(stringResource(R.string.action_copy), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            if (state.logSource != LogSourceTab.DAEMON) {
                                OutlinedButton(
                                    onClick = onRequestClearEvents,
                                    enabled = state.busyMessage == null,
                                    modifier = Modifier.weight(1f).pressScale(state.busyMessage == null),
                                ) {
                                    Icon(Icons.Rounded.DeleteOutline, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(stringResource(R.string.action_clear), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }

                        AnimatedVisibility(
                            visible = state.logSource != LogSourceTab.DAEMON,
                            enter = fadeIn(tween(180)) + expandVertically(),
                            exit = fadeOut(tween(140)) + shrinkVertically(),
                        ) {
                            Column {
                                Spacer(modifier = Modifier.height(8.dp))
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    for (filter in EventFilter.entries) {
                                        FilterChip(
                                            selected = state.eventFilter == filter,
                                            onClick = { onSetFilter(filter) },
                                            label = { Text(stringResource(filter.labelRes)) },
                                        )
                                    }
                                    FilterChip(
                                        selected = state.hideSuppressed,
                                        enabled = state.eventFilter != EventFilter.SUPPRESSED,
                                        onClick = { onToggleHideSuppressed(!state.hideSuppressed) },
                                        label = { Text(stringResource(R.string.filter_hide_suppressed)) },
                                    )
                                }

                                Spacer(modifier = Modifier.height(4.dp))
                                OutlinedTextField(
                                    value = state.searchQuery,
                                    onValueChange = onSearchChange,
                                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                                    trailingIcon = {
                                        if (state.searchQuery.isNotEmpty()) {
                                            IconButton(onClick = { onSearchChange("") }) {
                                                Icon(
                                                    Icons.Rounded.Close,
                                                    contentDescription = stringResource(R.string.action_clear_search),
                                                )
                                            }
                                        }
                                    },
                                    placeholder = { Text(stringResource(R.string.search_logs_placeholder)) },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }
                    }
                }
            }

            if (bufferCapReached) {
                item(key = "buffer_cap_banner") {
                    val bannerShape = RoundedCornerShape(14.dp)
                    val bannerText = if (state.status.totalEvents > state.events.size) {
                        stringResource(
                            R.string.logs_buffer_cap_banner,
                            state.events.size,
                            state.status.totalEvents,
                            state.appPrefs.eventBufferSize,
                        )
                    } else {
                        stringResource(
                            R.string.logs_buffer_cap_simple,
                            state.appPrefs.eventBufferSize,
                        )
                    }
                    Surface(
                        shape = bannerShape,
                        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.72f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(bannerShape)
                            .clickable(onClick = onOpenSettings),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Tune,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = bannerText,
                                style = MaterialTheme.typography.bodySmall.merge(TabularTextStyle),
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.weight(1f),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                contentDescription = stringResource(R.string.action_adjust),
                                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }

            when {
                state.logSource == LogSourceTab.DAEMON -> {
                    item {
                        ElevatedCard(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(18.dp),
                            colors = CardDefaults.elevatedCardColors(
                                containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
                            ),
                        ) {
                            Text(
                                text = state.daemonLog.ifBlank { stringResource(R.string.daemon_log_empty) },
                                fontFamily = FontFamily.Monospace,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier
                                    .padding(14.dp)
                                    .horizontalScroll(rememberScrollState()),
                            )
                        }
                    }
                }

                filteredEvents.isEmpty() -> {
                    item(key = "empty") {
                        ElevatedCard(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(18.dp),
                        ) {
                            Column(modifier = Modifier.padding(18.dp)) {
                                if (state.events.isEmpty()) {
                                    Text(
                                        text = stringResource(R.string.rd_logs_empty_none),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                } else {
                                    // Distinguish "nothing happened" from "filters hide everything".
                                    Text(
                                        text = stringResource(R.string.rd_logs_empty_filtered, state.events.size),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    Spacer(modifier = Modifier.height(6.dp))
                                    FilledTonalButton(onClick = onClearFilters) {
                                        Text(stringResource(R.string.rd_action_clear_filters))
                                    }
                                }
                            }
                        }
                    }
                }

                state.logSource == LogSourceTab.BY_APP -> {
                    items(
                        items = groupedByApp,
                        key = { "app_${it.uid}" },
                    ) { group ->
                        AppGroupCard(
                            group = group,
                            expanded = expandedAppUid == group.uid,
                            onToggleExpand = {
                                expandedAppUid = if (expandedAppUid == group.uid) null else group.uid
                            },
                            onAllowUidNow = onAllowUidNow,
                            onShowAll = { onShowAllForApp(group.uid, group.info?.packageName) },
                            modifier = Modifier.animateItem(),
                        )
                    }
                }

                else -> {
                    items(
                        items = filteredEvents,
                        key = { ev -> ev.key },
                    ) { ev ->
                        val appInfo = ev.oldUid?.let { state.resolvedApps[it] ?: AppInfoResolver.getCachedInfo(it) }
                        val appIcon = ev.oldUid?.let { AppInfoResolver.getIcon(it) }
                        EventCard(
                            ev = ev,
                            appInfo = appInfo,
                            appIcon = appIcon,
                            expanded = expandedKey == ev.key,
                            highlighted = highlightKey == ev.key,
                            onToggleExpand = {
                                expandedKey = if (expandedKey == ev.key) null else ev.key
                            },
                            onCopyJson = { onCopyText("CredGuard Event JSON", ev.rawJson) },
                            onAllowUidNow = onAllowUidNow,
                            modifier = Modifier.animateItem(),
                        )
                    }
                }
            }

            item(key = "bottom_spacer") { Spacer(modifier = Modifier.height(20.dp)) }
        }
    }
}

@Composable
private fun AppGroupCard(
    group: AppEventGroup,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    onAllowUidNow: (Int) -> Unit,
    onShowAll: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val icon = if (group.uid >= 0) AppInfoResolver.getIcon(group.uid) else null
    val chevronRot by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = tween(220),
        label = "app_group_chevron",
    )
    val cardShape = RoundedCornerShape(18.dp)
    val hasCritical = group.criticalCount > 0

    ElevatedCard(
        modifier = modifier
            .fillMaxWidth()
            .clip(cardShape)
            .clickable { onToggleExpand() },
        shape = cardShape,
        colors = CardDefaults.elevatedCardColors(
            containerColor = if (hasCritical) {
                MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.28f)
            } else {
                MaterialTheme.colorScheme.surfaceContainerLow
            },
        ),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AppIconBadge(info = group.info, icon = icon, size = 40.dp)
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = group.info?.label ?: if (group.uid >= 0) "UID ${group.uid}" else stringResource(R.string.app_label_system_event),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val meta = buildString {
                        group.info?.packageName?.let { append("$it · ") }
                        if (group.uid >= 0) append("UID ${group.uid} · ")
                        append(formatDateTime(group.latestTsMs))
                    }
                    Text(
                        text = meta,
                        style = MaterialTheme.typography.bodySmall.merge(TabularTextStyle),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (hasCritical) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.error,
                        ) {
                            Text(
                                text = stringResource(R.string.badge_critical_count, group.criticalCount),
                                style = MaterialTheme.typography.labelSmall.merge(TabularTextStyle),
                                color = MaterialTheme.colorScheme.onError,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                            )
                        }
                    }
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer,
                    ) {
                        Text(
                            text = "${group.events.size}",
                            style = MaterialTheme.typography.labelSmall.merge(TabularTextStyle),
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                        )
                    }
                    Icon(
                        imageVector = Icons.Rounded.ExpandMore,
                        contentDescription = null,
                        modifier = Modifier
                            .size(20.dp)
                            .graphicsLayer { rotationZ = chevronRot },
                    )
                }
            }

            AnimatedVisibility(
                visible = expanded,
                enter = fadeIn(tween(180)) + expandVertically(),
                exit = fadeOut(tween(130)) + shrinkVertically(),
            ) {
                Column(modifier = Modifier.padding(top = 10.dp)) {
                    HorizontalDivider()
                    Spacer(modifier = Modifier.height(10.dp))

                    val timelineItems = group.events.take(25)
                    timelineItems.forEachIndexed { idx, ev ->
                        val isLast = idx == timelineItems.lastIndex
                        val isCrit = ev.severity == "critical"
                        val isWarn = ev.severity == "warn"
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(bottom = if (isLast) 0.dp else 10.dp),
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.width(18.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .padding(top = 5.dp)
                                        .size(8.dp)
                                        .background(
                                            when {
                                                isCrit -> MaterialTheme.colorScheme.error
                                                isWarn -> MaterialTheme.colorScheme.tertiary
                                                else -> MaterialTheme.colorScheme.primary
                                            },
                                            CircleShape,
                                        ),
                                )
                                if (!isLast) {
                                    Box(
                                        modifier = Modifier
                                            .width(2.dp)
                                            .height(26.dp)
                                            .background(MaterialTheme.colorScheme.outlineVariant),
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = ev.event,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (isCrit) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                                    )
                                    Text(
                                        text = formatShortTime(ev.unixTsMs),
                                        style = MaterialTheme.typography.labelSmall.merge(TabularTextStyle),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                val detail = buildString {
                                    ev.comm?.let { append("$it ") }
                                    if (ev.oldUid != null && ev.newUid != null) append("UID ${ev.oldUid}→${ev.newUid} ")
                                    ev.reason?.let { append("· $it ") }
                                    ev.proc?.exe?.let { append("· $it") }
                                }.trim()
                                if (detail.isNotEmpty()) {
                                    Text(
                                        text = detail,
                                        style = MaterialTheme.typography.bodySmall.merge(TabularTextStyle),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }

                    if (group.events.size > 25) {
                        TextButton(onClick = onShowAll, modifier = Modifier.padding(top = 2.dp)) {
                            Text(stringResource(R.string.rd_action_view_all_events, group.events.size))
                        }
                    }

                    val canQuickAllow = group.uid > 0 && group.events.any { !it.suppressed && it.isEscalation }
                    if (canQuickAllow) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                        ) {
                            TextButton(onClick = { onAllowUidNow(group.uid) }) {
                                Text(stringResource(R.string.btn_allow_uid_now, group.uid))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EventCard(
    ev: EventRecord,
    appInfo: ResolvedAppInfo?,
    appIcon: androidx.compose.ui.graphics.ImageBitmap?,
    expanded: Boolean,
    highlighted: Boolean,
    onToggleExpand: () -> Unit,
    onCopyJson: () -> Unit,
    onAllowUidNow: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val isCritical = ev.severity == "critical"
    val isWarn = ev.severity == "warn"
    val isEscalation = ev.isEscalation
    val containerColor = when {
        highlighted -> MaterialTheme.colorScheme.primaryContainer
        isCritical -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.35f)
        isWarn -> MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.45f)
        else -> MaterialTheme.colorScheme.surfaceContainerLow
    }
    val chevronRot by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = tween(220),
        label = "event_chevron",
    )
    val cardShape = RoundedCornerShape(18.dp)

    ElevatedCard(
        modifier = modifier
            .fillMaxWidth()
            .clip(cardShape)
            .clickable { onToggleExpand() },
        shape = cardShape,
        colors = CardDefaults.elevatedCardColors(containerColor = containerColor),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = when {
                            isCritical -> MaterialTheme.colorScheme.error
                            isWarn -> MaterialTheme.colorScheme.tertiary
                            else -> MaterialTheme.colorScheme.secondaryContainer
                        },
                    ) {
                        Text(
                            text = ev.event,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = when {
                                isCritical -> MaterialTheme.colorScheme.onError
                                isWarn -> MaterialTheme.colorScheme.onTertiary
                                else -> MaterialTheme.colorScheme.onSecondaryContainer
                            },
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        )
                    }
                    ev.reason?.let { BadgePill(it) }
                    if (ev.suppressed) {
                        BadgePill(stringResource(allowSourceLabelRes(ev.allowSource)))
                    }
                    ev.suppressedRepeats?.let {
                        BadgePill(stringResource(R.string.badge_repeats, it))
                    }
                }

                Icon(
                    imageVector = Icons.Rounded.ExpandMore,
                    contentDescription = null,
                    modifier = Modifier
                        .size(20.dp)
                        .graphicsLayer { rotationZ = chevronRot },
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

            Row(verticalAlignment = Alignment.CenterVertically) {
                if (ev.oldUid != null || appInfo != null) {
                    AppIconBadge(info = appInfo, icon = appIcon, size = 36.dp)
                    Spacer(modifier = Modifier.width(10.dp))
                }
                Column(modifier = Modifier.weight(1f)) {
                    val primaryLine = buildString {
                        appInfo?.let {
                            append(it.label)
                            it.packageName?.let { pkg -> append(" ($pkg)") }
                        } ?: ev.comm?.let { append(it) } ?: ev.integrity?.let { append(it.path) } ?: ev.auxPath?.let { append(it) }
                    }
                    if (primaryLine.isNotEmpty()) {
                        Text(
                            text = primaryLine,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    val subLine = buildString {
                        append(formatDateTime(ev.unixTsMs))
                        ev.pid?.let { pid ->
                            val tidSuffix = if (ev.tid != null && ev.tid != pid) "/TID ${ev.tid}" else ""
                            append(" · PID $pid$tidSuffix (${ev.comm ?: "?"}) · UID ${ev.oldUid}→${ev.newUid}")
                        }
                        if (ev.pid == null) {
                            if (ev.oldUid != null && ev.newUid != null) append(" · UID ${ev.oldUid}→${ev.newUid}")
                            if (ev.integrity != null) {
                                append(" · ${ev.integrity.path}")
                            } else if (ev.auxPath != null) {
                                append(" · ${ev.auxPath}")
                            }
                        }
                    }
                    Text(
                        text = subLine,
                        style = MaterialTheme.typography.bodySmall.merge(TabularTextStyle),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            ev.proc?.exe?.let { exe ->
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = exe,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            AnimatedVisibility(
                visible = expanded,
                enter = fadeIn(tween(180)) + expandVertically(),
                exit = fadeOut(tween(130)) + shrinkVertically(),
            ) {
                Column {
                    Spacer(modifier = Modifier.height(8.dp))
                    HorizontalDivider()
                    Spacer(modifier = Modifier.height(8.dp))
                    if (ev.oldCredQuad != null && ev.newCredQuad != null) {
                        val extra = buildString {
                            ev.realCredUid?.let { append(" · real_uid=$it") }
                            if (ev.credOverridden) append(" · override_creds")
                            if (ev.tidRootOrigin) append(" · tid_root_origin")
                        }
                        DetailLine("creds", "${ev.oldCredQuad} → ${ev.newCredQuad}$extra")
                    }
                    ev.matchedRule?.let { DetailLine("rule", it) }
                    ev.proc?.cmdline?.let { DetailLine("cmdline", it) }
                    ev.proc?.ppid?.let { ppid ->
                        val parentInfo = "PID $ppid (${ev.proc.parentComm ?: "?"}) ${ev.proc.parentExe.orEmpty()} ${ev.proc.parentSelinux.orEmpty()}".trim()
                        DetailLine("parent", parentInfo)
                    }
                    ev.proc?.selinux?.let { DetailLine("selinux", it) }
                    val notableFds = ev.proc?.notableFds.orEmpty()
                    if (notableFds.isNotEmpty()) {
                        DetailLine("notable_fds", notableFds.joinToString(", "))
                    }
                    if (ev.capOld != null && ev.capNew != null) {
                        DetailLine("cap_eff", "${ev.capOld} → ${ev.capNew}")
                    }
                    ev.targetPid?.let { DetailLine("target_pid", "$it") }
                    ev.auxPath?.let { DetailLine("path", it) }
                    ev.integrity?.let {
                        DetailLine("SHA-256", "${it.expectedSha256.take(16)}… → ${it.actualSha256.take(16)}…")
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        if (isEscalation && !ev.suppressed && ev.oldUid != null && ev.oldUid > 0) {
                            TextButton(onClick = { onAllowUidNow(ev.oldUid) }) {
                                Text(stringResource(R.string.btn_allow_uid_now, ev.oldUid))
                            }
                        }
                        TextButton(onClick = onCopyJson) {
                            Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(stringResource(R.string.btn_copy_json))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BadgePill(text: String) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall.merge(TabularTextStyle),
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
        )
    }
}

@Composable
private fun DetailLine(label: String, value: String) {
    Text(
        text = "$label: $value",
        style = MaterialTheme.typography.bodySmall,
        fontFamily = FontFamily.Monospace,
        modifier = Modifier.padding(vertical = 2.dp),
    )
}

private fun formatDateTime(tsMs: Long): String = runCatching {
    SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date(tsMs))
}.getOrDefault(tsMs.toString())

private fun formatShortTime(tsMs: Long): String = runCatching {
    SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(tsMs))
}.getOrDefault(tsMs.toString())

// -------------------------------------------------------------------------------------------
// Previews
// -------------------------------------------------------------------------------------------

@Preview(showBackground = true, name = "Logs Screen Light")
@Composable
fun LogsScreenPreview() {
    val sampleState = CredGuardUiState(
        showSplash = false,
        events = listOf(
            EventRecord(
                unixTsMs = System.currentTimeMillis() - 120000,
                severity = "critical",
                event = "uid_escalation",
                comm = "su",
                rawJson = "{}",
                reason = "尝试提升至 root 权限",
                newUid = 0,
            ),
            EventRecord(
                unixTsMs = System.currentTimeMillis() - 600000,
                severity = "info",
                event = "ptrace",
                comm = "system_server",
                rawJson = "{}",
                reason = "进程检测与调试",
            ),
        ),
        resolvedApps = mapOf(
            10182 to ResolvedAppInfo(
                uid = 10182,
                label = "Termux",
                packageName = "com.termux",
                isSystem = false,
            ),
        ),
    )

    CredGuardTheme(dynamicColor = false) {
        Surface {
            LogsScreen(
                state = sampleState,
                listState = rememberLazyListState(),
                onSelectLogSource = {},
                onSetFilter = {},
                onToggleHideSuppressed = {},
                onSearchChange = {},
                onClearFilters = {},
                onRefresh = {},
                onOpenExportSheet = {},
                onOpenSettings = {},
                onRequestClearEvents = {},
                onCopyText = { _, _ -> },
                onAllowUidNow = {},
                onShowAllForApp = { _, _ -> },
                onFocusHandled = {},
            )
        }
    }
}

