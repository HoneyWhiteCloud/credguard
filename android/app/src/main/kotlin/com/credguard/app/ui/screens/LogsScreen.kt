@file:OptIn(ExperimentalLayoutApi::class)

package com.credguard.app.ui.screens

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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.credguard.app.data.AppInfoResolver
import com.credguard.app.data.EventRecord
import com.credguard.app.data.ResolvedAppInfo
import com.credguard.app.ui.CredGuardUiState
import com.credguard.app.ui.EventFilter
import com.credguard.app.ui.LogSourceTab
import com.credguard.app.ui.components.AppIconBadge
import com.credguard.app.ui.components.pressScale
import com.credguard.app.ui.theme.TabularTextStyle
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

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
    onSelectLogSource: (LogSourceTab) -> Unit,
    onSetFilter: (EventFilter) -> Unit,
    onToggleHideSuppressed: (Boolean) -> Unit,
    onSearchChange: (String) -> Unit,
    onRefresh: () -> Unit,
    onRequestClearEvents: () -> Unit,
    onCopyText: (String, String) -> Unit,
    onQuickAllowUid: (Int) -> Unit,
) {
    val q = state.searchQuery.trim().lowercase(Locale.getDefault())
    val filteredEvents = remember(state.events, state.resolvedApps, state.eventFilter, state.hideSuppressed, q) {
        state.events.filter { ev ->
            if (state.hideSuppressed && ev.suppressed) return@filter false
            when (state.eventFilter) {
                EventFilter.ALL -> {}
                EventFilter.CRITICAL -> if (ev.severity != "critical") return@filter false
                EventFilter.INFO -> if (ev.severity != "info" || ev.suppressed) return@filter false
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

    var expandedKey by remember { mutableStateOf<String?>(null) }
    var expandedAppUid by remember { mutableStateOf<Int?>(null) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item { Spacer(modifier = Modifier.height(4.dp)) }

        item {
            ElevatedCard(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.elevatedCardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                ),
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        LogSourceTab.entries.forEachIndexed { index, tab ->
                            SegmentedButton(
                                selected = state.logSource == tab,
                                onClick = { onSelectLogSource(tab) },
                                shape = SegmentedButtonDefaults.itemShape(index = index, count = LogSourceTab.entries.size),
                            ) {
                                val text = when (tab) {
                                    LogSourceTab.EVENTS -> "${tab.label} (${state.events.size})"
                                    LogSourceTab.BY_APP -> tab.label
                                    LogSourceTab.DAEMON -> tab.label
                                }
                                Text(text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(
                            onClick = onRefresh,
                            modifier = Modifier.weight(1f).pressScale(),
                        ) {
                            Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("刷新")
                        }
                        OutlinedButton(
                            onClick = {
                                val payload = if (state.logSource != LogSourceTab.DAEMON) {
                                    filteredEvents.joinToString("\n") { it.rawJson }
                                } else {
                                    state.daemonLog
                                }
                                onCopyText("CredGuard 日志", payload)
                            },
                            modifier = Modifier.weight(1f).pressScale(),
                        ) {
                            Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("复制")
                        }
                        if (state.logSource != LogSourceTab.DAEMON) {
                            OutlinedButton(
                                onClick = onRequestClearEvents,
                                enabled = state.busyMessage == null,
                                modifier = Modifier.weight(1f).pressScale(state.busyMessage == null),
                            ) {
                                Icon(Icons.Rounded.DeleteOutline, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("清空")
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
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                for (filter in EventFilter.entries) {
                                    FilterChip(
                                        selected = state.eventFilter == filter,
                                        onClick = { onSetFilter(filter) },
                                        label = { Text(filter.label) },
                                    )
                                }
                                FilterChip(
                                    selected = state.hideSuppressed,
                                    onClick = { onToggleHideSuppressed(!state.hideSuppressed) },
                                    label = { Text("隐藏白名单放行") },
                                )
                            }

                            Spacer(modifier = Modifier.height(6.dp))
                            OutlinedTextField(
                                value = state.searchQuery,
                                onValueChange = onSearchChange,
                                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                                placeholder = { Text("搜索应用名、包名、进程名、UID、路径...") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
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
                            text = state.daemonLog.ifBlank { "daemon.log 暂无内容" },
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
                item {
                    ElevatedCard(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(18.dp),
                    ) {
                        Text(
                            text = "当前筛选条件下暂无事件记录。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(18.dp),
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
                        onQuickAllowUid = onQuickAllowUid,
                        modifier = Modifier.animateItem(),
                    )
                }
            }

            else -> {
                itemsIndexed(
                    items = filteredEvents,
                    key = { idx, ev -> "${ev.unixTsMs}:${ev.pid ?: 0}:${ev.event}:$idx" },
                ) { idx, ev ->
                    val itemKey = "${ev.unixTsMs}:${ev.pid ?: 0}:${ev.event}:$idx"
                    val appInfo = ev.oldUid?.let { state.resolvedApps[it] ?: AppInfoResolver.getCachedInfo(it) }
                    val appIcon = ev.oldUid?.let { AppInfoResolver.getIcon(it) }
                    EventCard(
                        ev = ev,
                        appInfo = appInfo,
                        appIcon = appIcon,
                        expanded = expandedKey == itemKey,
                        onToggleExpand = {
                            expandedKey = if (expandedKey == itemKey) null else itemKey
                        },
                        onCopyJson = { onCopyText("CredGuard 事件 JSON", ev.rawJson) },
                        onQuickAllowUid = onQuickAllowUid,
                        modifier = Modifier.animateItem(),
                    )
                }
            }
        }

        item { Spacer(modifier = Modifier.height(if (state.isDirty) 88.dp else 16.dp)) }
    }
}

@Composable
private fun AppGroupCard(
    group: AppEventGroup,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    onQuickAllowUid: (Int) -> Unit,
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
                        text = group.info?.label ?: if (group.uid >= 0) "UID ${group.uid}" else "系统事件",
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
                                text = "${group.criticalCount} 高危",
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
                                            if (isCrit) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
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
                                    if (ev.oldUid != null && ev.newUid != null) append("UID ${ev.oldUid}->${ev.newUid} ")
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
                        Text(
                            text = "仅展示最近 25 条，共 ${group.events.size} 条记录",
                            style = MaterialTheme.typography.labelSmall.merge(TabularTextStyle),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    }

                    val canQuickAllow = group.uid > 0 && group.events.any {
                        !it.suppressed && (it.event == "uid_escalation" || it.event == "commit_creds_escalation")
                    }
                    if (canQuickAllow) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                        ) {
                            TextButton(onClick = { onQuickAllowUid(group.uid) }) {
                                Text("放行 UID ${group.uid}")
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
    onToggleExpand: () -> Unit,
    onCopyJson: () -> Unit,
    onQuickAllowUid: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val isCritical = ev.severity == "critical"
    val isEscalation = ev.event == "uid_escalation" || ev.event == "commit_creds_escalation"
    val containerColor = if (isCritical) {
        MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.35f)
    } else {
        MaterialTheme.colorScheme.surfaceContainerLow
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
                        color = if (isCritical) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.secondaryContainer,
                    ) {
                        Text(
                            text = ev.event,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = if (isCritical) MaterialTheme.colorScheme.onError else MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        )
                    }
                    ev.reason?.let { BadgePill(it) }
                    if (ev.suppressed) BadgePill("白名单放行")
                    ev.suppressedRepeats?.let { BadgePill("+$it 合并") }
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
                        } ?: ev.comm?.let { append(it) } ?: ev.integrity?.let { append(it.path) }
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
                        ev.pid?.let { append(" · PID $it (${ev.comm ?: "?"}) · UID ${ev.oldUid}->${ev.newUid}") }
                        if (ev.pid == null && ev.integrity != null) append(" · ${ev.integrity.path}")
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
                    ev.integrity?.let {
                        DetailLine("SHA-256", "${it.expectedSha256.take(16)}… -> ${it.actualSha256.take(16)}…")
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        if (isEscalation && !ev.suppressed && ev.oldUid != null && ev.oldUid > 0) {
                            TextButton(onClick = { onQuickAllowUid(ev.oldUid) }) {
                                Text("放行 UID ${ev.oldUid}")
                            }
                        }
                        TextButton(onClick = onCopyJson) {
                            Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("复制 JSON")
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
