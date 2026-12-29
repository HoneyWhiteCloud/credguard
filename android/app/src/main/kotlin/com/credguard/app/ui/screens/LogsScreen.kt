@file:OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)

package com.credguard.app.ui.screens

import com.credguard.app.data.summary
import com.credguard.app.data.capabilityDelta
import com.credguard.app.data.diagnosticFields
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.FolderZip
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.credguard.app.R
import com.credguard.app.data.AppInfoResolver
import com.credguard.app.data.EventRecord
import com.credguard.app.data.MainTab
import com.credguard.app.data.ResolvedAppInfo
import com.credguard.app.data.allowSourceLabelRes
import com.credguard.app.ui.CredGuardUiState
import com.credguard.app.ui.EventFilter
import com.credguard.app.ui.LogSourceTab
import com.credguard.app.ui.appLogQuery
import com.credguard.app.ui.components.AppIconBadge
import com.credguard.app.ui.clipboardTextOrNull
import com.credguard.app.ui.logEventLabel
import com.credguard.app.ui.rememberFilteredEvents
import com.credguard.app.ui.theme.CredGuardTheme
import com.credguard.app.ui.theme.TabularTextStyle
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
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
    onCopyText: (String, String?) -> Unit,
    onAllowUidNow: (Int) -> Unit,
    onShowAllForApp: (Int) -> Unit,
    onFocusHandled: (Boolean) -> Unit,
) {
    val isDaemon = state.logSource == LogSourceTab.DAEMON
    val filteredEvents = state.rememberFilteredEvents(enabled = !isDaemon)
    val daemonLines = remember(isDaemon, state.daemonLog) {
        if (isDaemon) state.daemonLog.lines() else emptyList()
    }
    val groupedByApp = remember(state.logSource, filteredEvents, state.resolvedApps) {
        if (state.logSource != LogSourceTab.BY_APP) return@remember emptyList()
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
    val headerCount = 1 + if (bufferCapReached) 1 else 0
    val focusManager = LocalFocusManager.current
    var previousQuery by rememberSaveable { mutableStateOf<String?>(null) }
    var previousFilter by rememberSaveable { mutableStateOf(EventFilter.ALL) }
    var previousHideAllowed by rememberSaveable { mutableStateOf(false) }
    var timelineFocus by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(filteredEvents, state.logSource) {
        if (state.logSource == LogSourceTab.EVENTS && expandedKey != null &&
            filteredEvents.none { it.key == expandedKey }
        ) expandedKey = null
        if (state.logSource == LogSourceTab.BY_APP && expandedAppUid != null &&
            groupedByApp.none { it.uid == expandedAppUid }
        ) expandedAppUid = null
    }
    val canReturnToGroup = previousQuery != null && state.logSource == LogSourceTab.EVENTS &&
        expandedAppUid?.let { state.searchQuery == appLogQuery(it) } == true

    fun returnToGroup() {
        expandedKey = null
        timelineFocus = null
        onSearchChange(previousQuery.orEmpty())
        onSetFilter(previousFilter)
        onToggleHideSuppressed(previousHideAllowed)
        previousQuery = null
        onSelectLogSource(LogSourceTab.BY_APP)
    }

    // A timeline can exceed the height of the screen. Back should first close the detail and
    // restore the corresponding header, even if the user has scrolled past it.
    var restoreGroup by rememberSaveable { mutableStateOf<Int?>(null) }
    LaunchedEffect(restoreGroup, groupedByApp) {
        val uid = restoreGroup ?: return@LaunchedEffect
        val index = groupedByApp.indexOfFirst { it.uid == uid }
        if (state.logSource == LogSourceTab.BY_APP) {
            if (index >= 0) listState.scrollToItem(headerCount + index)
            restoreGroup = null
        }
    }
    BackHandler(
        enabled = state.selectedTab == MainTab.LOGS && !state.showSettings && !state.showSplash &&
            !state.showProjectAbout && !state.showExportSheet && state.confirm == null &&
            (canReturnToGroup || (state.logSource == LogSourceTab.EVENTS && expandedKey != null) ||
                (state.logSource == LogSourceTab.BY_APP && expandedAppUid != null)),
    ) {
        when {
            state.logSource == LogSourceTab.EVENTS && expandedKey != null -> {
                val index = filteredEvents.indexOfFirst { it.key == expandedKey }
                expandedKey = null
                if (index >= 0) listState.requestScrollToItem(headerCount + index)
            }
            canReturnToGroup -> {
                restoreGroup = expandedAppUid
                returnToGroup()
            }
            else -> {
                restoreGroup = expandedAppUid
                expandedAppUid = null
            }
        }
    }

    // Scroll to + expand + briefly highlight the event requested by a notification / Overview.
    val focusKey = state.focusEventKey ?: timelineFocus
    LaunchedEffect(focusKey, filteredEvents, state.refreshingLogs, state.loading, state.logSource, state.logsReadFailed) {
        if (focusKey == null || state.logSource != LogSourceTab.EVENTS) return@LaunchedEffect
        val idx = filteredEvents.indexOfFirst { it.key == focusKey }
        if (idx >= 0) {
            if (state.focusEventKey != null) previousQuery = null
            expandedKey = focusKey
            highlightKey = focusKey
            listState.scrollToItem(headerCount + idx)
            if (state.focusEventKey != null) onFocusHandled(true)
            timelineFocus = null
        } else if (!state.refreshingLogs && !state.loading && state.rootGranted == true && !state.logsReadFailed) {
            timelineFocus = null
            onFocusHandled(false)
        }
    }
    LaunchedEffect(highlightKey) {
        if (highlightKey != null) {
            delay(1_800)
            highlightKey = null
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        PrimaryTabRow(selectedTabIndex = state.logSource.ordinal) {
            LogSourceTab.entries.forEach { tab ->
                val selected = state.logSource == tab
                Tab(
                    selected = selected,
                    onClick = {
                        focusManager.clearFocus()
                        if (canReturnToGroup && tab == LogSourceTab.BY_APP) {
                            restoreGroup = expandedAppUid
                            returnToGroup()
                        } else {
                            if (!selected) {
                                previousQuery = null
                                timelineFocus = null
                                expandedAppUid = null
                                expandedKey = null
                                onSelectLogSource(tab)
                            }
                            listState.requestScrollToItem(0)
                        }
                    },
                    modifier = Modifier.heightIn(min = 48.dp),
                    unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                ) {
                    Text(
                        stringResource(if (tab == LogSourceTab.EVENTS) R.string.logs_events else tab.labelRes),
                        textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        modifier = Modifier.padding(vertical = 8.dp),
                    )
                }
            }
        }
        PullToRefreshBox(
            isRefreshing = state.refreshingLogs,
            onRefresh = onRefresh,
            modifier = Modifier.fillMaxSize(),
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, top = 12.dp, end = 16.dp, bottom = 20.dp),
                verticalArrangement = Arrangement.spacedBy(if (isDaemon) 0.dp else 12.dp),
            ) {
                item(key = "toolbar") {
                    LogToolbar(
                        state = state,
                        filteredCount = filteredEvents.size,
                        onSetFilter = onSetFilter,
                        onToggleHideSuppressed = onToggleHideSuppressed,
                        onSearchChange = onSearchChange,
                        onOpenExportSheet = onOpenExportSheet,
                        onCopy = {
                            val payload = if (isDaemon) state.daemonLog else filteredEvents.clipboardTextOrNull()
                            onCopyText("CredGuard Logs", payload)
                        },
                        onRequestClearEvents = onRequestClearEvents,
                    )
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
                            onClick = onOpenSettings,
                            shape = bannerShape,
                            color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.72f),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp),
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
                    (isDaemon && state.daemonLog.isBlank()) || (!isDaemon && filteredEvents.isEmpty()) -> {
                        item(key = "empty") {
                            LogEmptyState(state, onClearFilters, onRefresh)
                        }
                    }

                    isDaemon -> {
                        // Keep text layout bounded even with a 5,000-line tail. Wrap long command
                        // lines so inspecting a record doesn't require scrolling in two directions.
                        items(daemonLines) { line ->
                            SelectionContainer {
                                Text(
                                    text = line,
                                    fontFamily = FontFamily.Monospace,
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(MaterialTheme.colorScheme.surfaceContainerLow)
                                        .padding(horizontal = 12.dp, vertical = 4.dp),
                                )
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
                                allowEnabled = state.configReady && !state.loading && state.busyMessage == null && !state.logsReadFailed,
                                onShowEvents = { key ->
                                    previousQuery = state.searchQuery
                                    previousFilter = state.eventFilter
                                    previousHideAllowed = state.hideSuppressed
                                    expandedKey = null
                                    timelineFocus = key
                                    onShowAllForApp(group.uid)
                                    if (key == null) listState.requestScrollToItem(0)
                                },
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
                                onCopySummary = { onCopyText("CredGuard", ev.summary()) },
                                apatch = state.status.rootProfile.apatch,
                                onCopyJson = { onCopyText("CredGuard Event JSON", ev.rawJson) },
                                onAllowUidNow = onAllowUidNow,
                                allowEnabled = state.configReady && !state.loading && state.busyMessage == null && !state.logsReadFailed,
                                modifier = Modifier.animateItem(),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LogToolbar(
    state: CredGuardUiState,
    filteredCount: Int,
    onSetFilter: (EventFilter) -> Unit,
    onToggleHideSuppressed: (Boolean) -> Unit,
    onSearchChange: (String) -> Unit,
    onOpenExportSheet: () -> Unit,
    onCopy: () -> Unit,
    onRequestClearEvents: () -> Unit,
) {
    val isDaemon = state.logSource == LogSourceTab.DAEMON
    val focusManager = LocalFocusManager.current
    Column {
        if (!isDaemon) {
            OutlinedTextField(
                value = state.searchQuery,
                onValueChange = onSearchChange,
                label = { Text(stringResource(R.string.logs_search)) },
                placeholder = {
                    Text(stringResource(R.string.search_logs_placeholder), maxLines = 1, overflow = TextOverflow.Ellipsis)
                },
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                trailingIcon = if (state.searchQuery.isNotEmpty()) {
                    {
                        IconButton(onClick = { onSearchChange("") }) {
                            Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.action_clear_search))
                        }
                    }
                } else null,
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(modifier = Modifier.height(4.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                var menuOpen by remember { mutableStateOf(false) }
                Box {
                    FilterChip(
                        selected = state.eventFilter != EventFilter.ALL,
                        onClick = {
                            focusManager.clearFocus()
                            menuOpen = true
                        },
                        label = { Text(filterLabel(state.eventFilter)) },
                        trailingIcon = { Icon(Icons.Rounded.ExpandMore, null, Modifier.size(18.dp)) },
                    )
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        EventFilter.entries.forEach { filter ->
                            val selected = filter == state.eventFilter
                            DropdownMenuItem(
                                text = { Text(filterLabel(filter)) },
                                trailingIcon = { if (selected) Icon(Icons.Rounded.Check, null) },
                                modifier = Modifier.semantics { this.selected = selected },
                                onClick = {
                                    menuOpen = false
                                    onSetFilter(filter)
                                },
                            )
                        }
                    }
                }
                FilterChip(
                    selected = state.hideSuppressed,
                    enabled = state.eventFilter != EventFilter.SUPPRESSED && state.eventFilter != EventFilter.INFO,
                    onClick = { onToggleHideSuppressed(!state.hideSuppressed) },
                    label = { Text(stringResource(R.string.filter_hide_suppressed)) },
                    leadingIcon = if (state.hideSuppressed) {
                        { Icon(Icons.Rounded.Check, null, Modifier.size(18.dp)) }
                    } else null,
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = when {
                    isDaemon -> "daemon.log"
                    filteredCount == state.events.size -> stringResource(R.string.log_tab_events, filteredCount)
                    else -> stringResource(R.string.logs_matches, filteredCount, state.events.size)
                },
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.titleSmall.merge(TabularTextStyle),
            )
            LogAction(
                label = stringResource(R.string.export_sheet_title),
                icon = Icons.Rounded.FolderZip,
                enabled = state.busyMessage == null && !state.loading && (state.rootGranted == true || filteredCount > 0),
                onClick = onOpenExportSheet,
            )
            LogAction(
                label = stringResource(if (isDaemon) R.string.logs_copy_daemon else R.string.logs_copy_events),
                icon = Icons.Rounded.ContentCopy,
                enabled = if (isDaemon) state.daemonLog.isNotBlank() else filteredCount > 0,
                onClick = onCopy,
            )
            if (!isDaemon) {
                LogAction(
                    label = stringResource(R.string.logs_clear_all),
                    icon = Icons.Rounded.DeleteOutline,
                    enabled = state.busyMessage == null && state.rootGranted == true && !state.logsReadFailed &&
                        !state.loading && !state.refreshingLogs &&
                        (filteredCount > 0 || (state.events.isEmpty() && state.status.totalEvents > 0)),
                    onClick = onRequestClearEvents,
                )
            }
        }
        if ((state.rootGranted == false || state.logsReadFailed) &&
            (if (isDaemon) state.daemonLog.isNotBlank() else state.events.isNotEmpty())
        ) {
            Text(
                text = stringResource(R.string.logs_stale),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

@Composable
private fun filterLabel(filter: EventFilter): String = stringResource(
    when (filter) {
        EventFilter.ALL -> R.string.logs_all_events
        EventFilter.INFO -> R.string.logs_info_warn
        else -> filter.labelRes
    },
)

@Composable
private fun LogAction(label: String, icon: ImageVector, enabled: Boolean, onClick: () -> Unit) {
    TooltipBox(
        positionProvider = TooltipDefaults.rememberTooltipPositionProvider(androidx.compose.material3.TooltipAnchorPosition.Above),
        tooltip = { PlainTooltip { Text(label) } },
        state = rememberTooltipState(),
    ) {
        IconButton(onClick = onClick, enabled = enabled) {
            Icon(icon, contentDescription = label)
        }
    }
}

@Composable
private fun LogEmptyState(state: CredGuardUiState, onClearFilters: () -> Unit, onRefresh: () -> Unit) {
    val isDaemon = state.logSource == LogSourceTab.DAEMON
    val filtered = !isDaemon && state.events.isNotEmpty()
    val message = when {
        filtered -> stringResource(R.string.rd_logs_empty_filtered, state.events.size)
        state.loading || state.refreshingLogs -> stringResource(R.string.logs_loading)
        state.rootGranted == false -> stringResource(state.rootIssueBody)
        state.statusReadFailed -> stringResource(R.string.overview_failed_body)
        state.logsReadFailed -> stringResource(R.string.logs_failed)
        !state.status.moduleInstalled -> stringResource(R.string.banner_no_module_body)
        isDaemon -> stringResource(R.string.daemon_log_empty)
        else -> stringResource(R.string.logs_none)
    }
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (filtered) {
                Spacer(modifier = Modifier.height(8.dp))
                FilledTonalButton(onClick = onClearFilters) {
                    Text(stringResource(R.string.rd_action_clear_filters))
                }
            } else if (!state.loading && !state.refreshingLogs &&
                (state.rootGranted == false || state.statusReadFailed || state.logsReadFailed || !state.status.moduleInstalled)
            ) {
                Spacer(modifier = Modifier.height(8.dp))
                FilledTonalButton(onClick = onRefresh, enabled = state.busyMessage == null) {
                    Text(stringResource(R.string.rd_action_recheck))
                }
            }
        }
    }
}

@Composable
private fun AppGroupCard(
    group: AppEventGroup,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    onAllowUidNow: (Int) -> Unit,
    allowEnabled: Boolean,
    onShowEvents: (String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val icon = if (group.uid >= 0) AppInfoResolver.getIcon(group.uid) else null
    val chevronRot by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = tween(220),
        label = "app_group_chevron",
    )
    val cardShape = RoundedCornerShape(20.dp)
    val hasCritical = group.criticalCount > 0

    val expansionLabel = stringResource(if (expanded) R.string.edit_expanded else R.string.edit_collapsed)
    Card(
        onClick = onToggleExpand,
        modifier = modifier.fillMaxWidth().semantics { stateDescription = expansionLabel },
        shape = cardShape,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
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
                        maxLines = if (expanded) Int.MAX_VALUE else 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    group.info?.packageName?.let {
                        Text(
                            text = it,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = if (expanded) Int.MAX_VALUE else 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Text(
                        text = buildString {
                            if (group.uid >= 0 && group.info != null) append("UID ${group.uid} · ")
                            append(formatDateTime(group.latestTsMs))
                        },
                        style = MaterialTheme.typography.bodySmall.merge(TabularTextStyle),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Icon(
                    imageVector = Icons.Rounded.ExpandMore,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp).graphicsLayer { rotationZ = chevronRot },
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (hasCritical) {
                    BadgePill(
                        text = stringResource(R.string.badge_critical_count, group.criticalCount),
                        background = MaterialTheme.colorScheme.error,
                    )
                }
                BadgePill(stringResource(R.string.log_tab_events, group.events.size))
            }

            AnimatedVisibility(
                visible = expanded,
                enter = fadeIn(tween(180)) + expandVertically(),
                exit = fadeOut(tween(130)) + shrinkVertically(),
            ) {
                Column(modifier = Modifier.padding(top = 10.dp)) {
                    HorizontalDivider()
                    TextButton(onClick = { onShowEvents(null) }) {
                        Text(stringResource(R.string.logs_view_app_events))
                    }

                    if (group.events.size > 25) {
                        Text(
                            text = stringResource(R.string.timeline_truncated, group.events.size),
                            style = MaterialTheme.typography.bodySmall.merge(TabularTextStyle),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(bottom = 8.dp),
                        )
                    }
                    val timelineItems = group.events.take(25)
                    timelineItems.forEachIndexed { idx, ev ->
                        val isLast = idx == timelineItems.lastIndex
                        val isCrit = ev.severity == "critical"
                        val isWarn = ev.severity == "warn"
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clickable(
                                    role = Role.Button,
                                    onClickLabel = stringResource(R.string.rd_a11y_open_event),
                                    onClick = { onShowEvents(ev.key) },
                                )
                                .padding(vertical = 6.dp),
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
                                FlowRow(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(
                                        text = logEventLabel(ev.event),
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (isCrit) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                                    )
                                    Text(
                                        text = formatDateTime(ev.unixTsMs),
                                        style = MaterialTheme.typography.labelSmall.merge(TabularTextStyle),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                val allowedLabel = if (ev.suppressed) stringResource(allowSourceLabelRes(ev.allowSource)) else null
                                val detail = buildString {
                                    allowedLabel?.let { append("$it · ") }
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
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp).align(Alignment.CenterVertically),
                            )
                        }
                    }

                    val canQuickAllow = group.uid > 0 && group.events.any { !it.suppressed && it.isEscalation }
                    if (canQuickAllow) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                        ) {
                            TextButton(enabled = allowEnabled, onClick = { onAllowUidNow(group.uid) }) {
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
    onCopySummary: () -> Unit,
    apatch: Boolean,
    onCopyJson: () -> Unit,
    allowEnabled: Boolean,
    onAllowUidNow: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val isCritical = ev.severity == "critical"
    val isWarn = ev.severity == "warn"
    val isEscalation = ev.isEscalation
    val containerColor = when {
        highlighted -> MaterialTheme.colorScheme.primaryContainer
        else -> MaterialTheme.colorScheme.surfaceContainerLow
    }
    val chevronRot by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = tween(220),
        label = "event_chevron",
    )
    val cardShape = RoundedCornerShape(20.dp)

    val expansionLabel = stringResource(if (expanded) R.string.edit_expanded else R.string.edit_collapsed)
    Card(
        onClick = onToggleExpand,
        modifier = modifier.fillMaxWidth().semantics { stateDescription = expansionLabel },
        shape = cardShape,
        colors = CardDefaults.cardColors(containerColor = containerColor),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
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
                    BadgePill(
                        text = when {
                            isCritical -> stringResource(R.string.logs_critical)
                            isWarn -> stringResource(R.string.logs_warning)
                            ev.severity == "info" -> stringResource(R.string.filter_info)
                            else -> ev.severity
                        },
                        background = when {
                            isCritical -> MaterialTheme.colorScheme.error
                            isWarn -> MaterialTheme.colorScheme.tertiary
                            else -> MaterialTheme.colorScheme.secondaryContainer
                        },
                    )
                    Text(
                        text = logEventLabel(ev.event),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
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
                            maxLines = if (expanded) Int.MAX_VALUE else 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    val subLine = buildString {
                        append(formatDateTime(ev.unixTsMs))
                        ev.pid?.let { pid ->
                            append(" · PID $pid")
                            if (ev.tid != null && ev.tid != pid) append("/TID ${ev.tid}")
                            ev.comm?.let { append(" ($it)") }
                        }
                        ev.oldUid?.let { uid ->
                            append(" · UID $uid")
                            ev.newUid?.let { append(" → $it") }
                        }
                    }
                    Text(
                        text = subLine,
                        style = MaterialTheme.typography.bodySmall.merge(TabularTextStyle),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            ev.reason?.let {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = if (expanded) Int.MAX_VALUE else 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            ev.proc?.exe?.let { exe ->
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = exe,
                    maxLines = if (expanded) Int.MAX_VALUE else 2,
                    overflow = TextOverflow.Ellipsis,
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
                    DetailLine("event", ev.event)
                    if (ev.oldCredQuad != null && ev.newCredQuad != null) {
                        val extra = buildString {
                            ev.realCredUid?.let { append(" · real_uid=$it") }
                            if (ev.credOverridden) append(" · override_creds")
                            if (ev.tidRootOrigin) append(" · tid_root_origin")
                        }
                        DetailLine("creds", "${ev.oldCredQuad} → ${ev.newCredQuad}$extra")
                    }
                    if (apatch && ev.event == "module_load") Text(stringResource(R.string.cg_apatch))
                    ev.diagnosticFields()?.let { DetailLine("diag", it) }
                    ev.capabilityDelta().takeIf { it.isNotEmpty() }?.let { DetailLine("Δ cap_effective", it) }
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
                        DetailLine("path", it.path)
                        DetailLine("expected_sha256", it.expectedSha256)
                        DetailLine("actual_sha256", it.actualSha256)
                    }

                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        if (isEscalation && !ev.suppressed && ev.oldUid != null && ev.oldUid > 0) {
                            TextButton(enabled = allowEnabled, onClick = { onAllowUidNow(ev.oldUid) }) {
                                Text(stringResource(R.string.btn_allow_uid_now, ev.oldUid))
                            }
                        }
                        TextButton(onClick = onCopySummary) { Text(stringResource(R.string.cg_summary)) }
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
private fun BadgePill(text: String, background: Color = MaterialTheme.colorScheme.surfaceContainerHighest) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = background,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium.merge(TabularTextStyle),
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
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

private val eventTimestamp = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

private fun formatDateTime(tsMs: Long): String = runCatching {
    eventTimestamp.format(Instant.ofEpochMilli(tsMs).atZone(ZoneId.systemDefault()))
}.getOrDefault(tsMs.toString())

// -------------------------------------------------------------------------------------------
// Previews
// -------------------------------------------------------------------------------------------

@Preview(showBackground = true, name = "Logs Screen Light")
@Preview(showBackground = true, name = "Logs Compact", widthDp = 320, fontScale = 1.4f)
@Composable
fun LogsScreenPreview() {
    val sampleState = CredGuardUiState(
        selectedTab = MainTab.LOGS,
        loading = false,
        rootGranted = true,
        showSplash = false,
        events = listOf(
            EventRecord(
                unixTsMs = System.currentTimeMillis() - 120000,
                severity = "critical",
                event = "uid_escalation",
                comm = "su",
                rawJson = "{}",
                reason = "尝试提升至 root 权限",
                oldUid = 10182,
                newUid = 0,
            ),
            EventRecord(
                unixTsMs = System.currentTimeMillis() - 600000,
                oldUid = 1000,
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
                onShowAllForApp = {},
                onFocusHandled = {},
            )
        }
    }
}

