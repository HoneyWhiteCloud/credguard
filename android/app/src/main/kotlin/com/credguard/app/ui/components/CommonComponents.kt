@file:OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)

package com.credguard.app.ui.components

import com.credguard.app.ui.designsystem.CgSectionCard
import com.credguard.app.ui.designsystem.CgSwitchRow
import com.credguard.app.ui.designsystem.LocalMotion
import com.credguard.app.ui.designsystem.CgBottomSheet
import com.credguard.app.ui.theme.statusOkDark
import com.credguard.app.ui.theme.statusOkLight
import androidx.compose.ui.graphics.luminance
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.ui.tooling.preview.Preview
import com.credguard.app.ui.theme.CredGuardTheme
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Android
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.FolderZip
import androidx.compose.material.icons.rounded.SaveAlt
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.credguard.app.R
import com.credguard.app.data.ResolvedAppInfo
import com.credguard.app.ui.ExportFormat

fun Modifier.pressScale(enabled: Boolean = true, targetScale: Float = 0.96f): Modifier = composed {
    if (!enabled || !LocalMotion.current) return@composed this
    var pressed by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        targetValue = if (enabled && pressed) targetScale else 1f,
        animationSpec = spring(stiffness = 600f, dampingRatio = 0.85f),
        label = "press_scale",
    )
    this
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
        .pointerInput(enabled) {
            if (!enabled) return@pointerInput
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                pressed = true
                try {
                    waitForUpOrCancellation(pass = PointerEventPass.Initial)
                } finally {
                    pressed = false
                }
            }
        }
}

@Composable
fun PulsingStatusDot(active: Boolean, modifier: Modifier = Modifier) {
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val dotColor = if (active) {
        if (isDark) statusOkDark else statusOkLight
    } else {
        MaterialTheme.colorScheme.error
    }

    if (active && LocalMotion.current) {
        val transition = rememberInfiniteTransition(label = "status_pulse")
        val ringScale by transition.animateFloat(
            initialValue = 1f,
            targetValue = 2.0f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1500),
                repeatMode = RepeatMode.Restart,
            ),
            label = "ring_scale",
        )
        val ringAlpha by transition.animateFloat(
            initialValue = 0.5f,
            targetValue = 0f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1500),
                repeatMode = RepeatMode.Restart,
            ),
            label = "ring_alpha",
        )
        Box(modifier = modifier.size(16.dp), contentAlignment = Alignment.Center) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .graphicsLayer {
                        scaleX = ringScale
                        scaleY = ringScale
                        alpha = ringAlpha
                    }
                    .background(dotColor, CircleShape),
            )
            Box(modifier = Modifier.size(8.dp).background(dotColor, CircleShape))
        }
    } else {
        Box(modifier = modifier.size(16.dp), contentAlignment = Alignment.Center) {
            Box(modifier = Modifier.size(8.dp).background(dotColor, CircleShape))
        }
    }
}

@Composable
fun AppIconBadge(
    info: ResolvedAppInfo?,
    icon: ImageBitmap?,
    modifier: Modifier = Modifier,
    size: Dp = 36.dp,
) {
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val radius = (size.value * 0.28f).dp
    val shape = RoundedCornerShape(radius)
    val outlineColor = if (isDark) Color.White.copy(alpha = 0.1f) else Color.Black.copy(alpha = 0.1f)

    if (icon != null) {
        Image(
            bitmap = icon,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = modifier
                .size(size)
                .clip(shape)
                .border(1.dp, outlineColor, shape),
        )
    } else {
        val appId = info?.uid?.rem(100_000)
        val glyph = when {
            appId == 0 || appId == 2000 -> Icons.Rounded.Terminal
            info?.isSystem == true -> Icons.Rounded.Android
            else -> Icons.Rounded.Apps
        }
        val bg = when (appId) {
            0 -> MaterialTheme.colorScheme.errorContainer
            2000 -> MaterialTheme.colorScheme.tertiaryContainer
            else -> MaterialTheme.colorScheme.secondaryContainer
        }
        val fg = when (appId) {
            0 -> MaterialTheme.colorScheme.onErrorContainer
            2000 -> MaterialTheme.colorScheme.onTertiaryContainer
            else -> MaterialTheme.colorScheme.onSecondaryContainer
        }
        Box(
            modifier = modifier
                .size(size)
                .clip(shape)
                .background(bg)
                .border(1.dp, outlineColor, shape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = glyph,
                contentDescription = null,
                tint = fg,
                modifier = Modifier.fillMaxSize(0.56f),
            )
        }
    }
}

@Composable
fun SectionCard(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    CgSectionCard(title, modifier, subtitle, content = content)
}

@Composable
fun ExpandableRowSection(
    title: String,
    initialExpanded: Boolean = false,
    isError: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    var expanded by rememberSaveable { mutableStateOf(initialExpanded) }
    val description = stringResource(if (expanded) R.string.edit_expanded else R.string.edit_collapsed)
    val chevronRot by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = tween(200),
        label = "expand_chevron",
    )

    Column(modifier = Modifier.fillMaxWidth()) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = if (isError) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surfaceContainer,
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .semantics {
                    stateDescription = description
                    if (isError) error(title)
                }
                .clickable(role = Role.Button) { expanded = !expanded },
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelLarge,
                    color = if (isError) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                Icon(
                    imageVector = Icons.Rounded.ExpandMore,
                    contentDescription = null,
                    tint = if (isError) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurfaceVariant,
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
                content()
            }
        }
    }
}

@Composable
fun SettingSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit,
) {
    CgSwitchRow(title, subtitle, checked, enabled, onCheckedChange)
}

/** Tracks inputs whose current text is invalid so the save bar can block saving. */
class InputValidityTracker(
    val invalid: Map<Int, String>,
    val onInvalidChange: (Int, String?) -> Unit,
)

val LocalInputValidity = compositionLocalOf<InputValidityTracker?> { null }

/**
 * Numeric field that never rewrites what the user is typing. Valid in-range values are committed
 * immediately; empty / out-of-range text is kept as typed, flagged with an error and reported to
 * [LocalInputValidity] (which disables "保存并重载") instead of being silently clamped.
 */
@Composable
fun NumberInputField(
    @StringRes field: Int,
    value: Long,
    onValueCommit: (Long) -> Unit,
    modifier: Modifier = Modifier,
    min: Long = 0L,
    max: Long = Long.MAX_VALUE,
) {
    val tracker = LocalInputValidity.current
    // Invalid text belongs to the draft, even if the LazyColumn recycles this field.
    val invalid = tracker?.invalid?.get(field)
    var localText by remember(field, value, invalid) { mutableStateOf(invalid ?: value.toString()) }
    val text = invalid ?: localText
    val parsed = text.takeIf { it.all(Char::isDigit) }?.toLongOrNull()
    val error = when {
        parsed == null -> stringResource(R.string.rd_err_number)
        parsed !in min..max -> stringResource(R.string.rd_err_range, min, max)
        else -> null
    }

    OutlinedTextField(
        value = text,
        onValueChange = { raw ->
            // Keep invalid pasted text visible rather than silently saving the previous value.
            if (raw.length > 32) return@OutlinedTextField
            localText = raw
            val valid = raw.takeIf { it.all(Char::isDigit) }?.toLongOrNull()?.takeIf { it in min..max }
            tracker?.onInvalidChange(field, if (valid == null) raw else null)
            if (valid != null) onValueCommit(valid)
        },
        label = { Text(stringResource(field)) },
        isError = error != null,
        supportingText = {
            Text(
                text = error ?: stringResource(R.string.rd_hint_range, min, max),
            )
        },
        singleLine = true,
        keyboardOptions = KeyboardOptions(
            keyboardType = KeyboardType.Number,
            imeAction = ImeAction.Done,
        ),
        modifier = modifier.semantics { if (error != null) this.error(error) },
    )
}

@Composable
fun ChipListEditor(
    title: String,
    items: List<String>,
    placeholder: String,
    numericOnly: Boolean = false,
    labelFormatter: (String) -> String = { it },
    validator: (String) -> String? = { null },
    onAdd: (String) -> Unit,
    onRemove: (String) -> Unit,
) {
    var input by rememberSaveable { mutableStateOf("") }
    val focus = LocalFocusManager.current
    val duplicateMsg = stringResource(R.string.rd_err_duplicate)
    val numberMsg = stringResource(R.string.rd_err_number)
    val fieldLabel = title.ifBlank { "UID" }
    val clean = input.trim()
    val error = when {
        clean.isEmpty() -> null
        numericOnly && (!clean.all(Char::isDigit) || clean.toIntOrNull() == null) -> numberMsg
        clean in items -> duplicateMsg
        else -> validator(clean)
    }
    val helper = error ?: if (clean.isNotEmpty()) stringResource(R.string.refine_pending_item) else null

    fun submit() {
        if (error != null || clean != input.trim()) return
        if (clean.isNotEmpty()) {
            onAdd(clean)
            input = ""
        }
        focus.clearFocus()
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .animateContentSize(animationSpec = spring(stiffness = 450f, dampingRatio = 0.95f))
            .padding(vertical = 6.dp),
    ) {
        if (title.isNotBlank()) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.height(6.dp))
        }
        if (items.isNotEmpty()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                for (item in items) {
                    val display = labelFormatter(item)
                    val removeLabel = stringResource(R.string.action_remove, display)
                    // Only the trailing × removes an entry; tapping the chip body is inert so a
                    // scroll / mis-tap can no longer silently delete a security rule.
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    ) {
                        Row(
                            modifier = Modifier.padding(start = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = display,
                                style = MaterialTheme.typography.labelLarge,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            IconButton(onClick = { onRemove(item) }) {
                                Icon(Icons.Rounded.Close, contentDescription = removeLabel, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(6.dp))
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                placeholder = { Text(placeholder) },
                singleLine = true,
                isError = error != null,
                supportingText = helper?.let { msg -> { Text(msg) } },
                keyboardOptions = KeyboardOptions(
                    keyboardType = if (numericOnly) KeyboardType.Number else KeyboardType.Text,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(onDone = { submit() }),
                modifier = Modifier.weight(1f).semantics {
                    contentDescription = fieldLabel
                    if (error != null) this.error(error)
                },
            )
            FilledTonalIconButton(
                onClick = { submit() },
                enabled = clean.isNotEmpty() && error == null,
                modifier = Modifier.padding(top = 4.dp).pressScale(clean.isNotEmpty() && error == null),
            ) {
                Icon(Icons.Rounded.Add, contentDescription = "${stringResource(R.string.action_add)} $fieldLabel")
            }
        }
    }
}

/** Validator for absolute filesystem paths / prefixes. */
@Composable
fun rememberAbsolutePathValidator(): (String) -> String? {
    val msg = stringResource(R.string.rd_err_path_must_be_absolute)
    return remember(msg) { { v: String -> if (v.startsWith("/")) null else msg } }
}

@Composable
fun ExportLogsBottomSheet(
    filteredCount: Int,
    busy: Boolean,
    onDismiss: () -> Unit,
    onSaveToDevice: (ExportFormat) -> Unit,
    onShare: (ExportFormat) -> Unit,
    fullAvailable: Boolean = true,
) {
    var selectedFormat by rememberSaveable(fullAvailable) {
        mutableStateOf(if (fullAvailable) ExportFormat.FULL_ZIP else ExportFormat.FILTERED_JSONL)
    }

    CgBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Rounded.FolderZip,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(26.dp),
                )
                Spacer(modifier = Modifier.width(10.dp))
                Column {
                    Text(
                        text = stringResource(R.string.export_sheet_title),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = stringResource(R.string.edit_export_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            Column(Modifier.selectableGroup()) {
                ExportFormatOption(
                    title = stringResource(R.string.export_format_zip_title),
                    description = stringResource(if (fullAvailable) R.string.export_format_zip_desc else R.string.export_root_required),
                    selected = selectedFormat == ExportFormat.FULL_ZIP,
                    enabled = fullAvailable,
                    onClick = { selectedFormat = ExportFormat.FULL_ZIP },
                )
                Spacer(modifier = Modifier.height(10.dp))
                ExportFormatOption(
                    title = stringResource(R.string.export_format_filtered_title),
                    description = if (filteredCount == 0) stringResource(R.string.export_no_matches)
                    else stringResource(R.string.export_format_filtered_desc, filteredCount),
                    selected = selectedFormat == ExportFormat.FILTERED_JSONL,
                    onClick = { selectedFormat = ExportFormat.FILTERED_JSONL },
                )
            }
            Spacer(modifier = Modifier.height(18.dp))
            HorizontalDivider()
            Spacer(modifier = Modifier.height(14.dp))

            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val stack = maxWidth < 320.dp * LocalDensity.current.fontScale
                val enabled = !busy && when (selectedFormat) {
                    ExportFormat.FULL_ZIP -> fullAvailable
                    ExportFormat.FILTERED_JSONL -> filteredCount > 0
                }
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    maxItemsInEachRow = if (stack) 1 else 2,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Button(
                        onClick = { onSaveToDevice(selectedFormat) },
                        enabled = enabled,
                        modifier = Modifier.weight(1f).pressScale(enabled),
                    ) {
                        Icon(Icons.Rounded.SaveAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(stringResource(R.string.export_action_save))
                    }
                    OutlinedButton(
                        onClick = { onShare(selectedFormat) },
                        enabled = enabled,
                        modifier = Modifier.weight(1f).pressScale(enabled),
                    ) {
                        Icon(Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(stringResource(R.string.export_action_share))
                    }
                }
            }
        }
    }
}

@Composable
private fun ExportFormatOption(
    title: String,
    description: String,
    selected: Boolean,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(14.dp)
    Surface(
        shape = shape,
        color = if (selected) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        },
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.Top,
        ) {
            RadioButton(selected = selected, enabled = enabled, onClick = null)
            Spacer(modifier = Modifier.width(6.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

// -------------------------------------------------------------------------------------------
// Previews
// -------------------------------------------------------------------------------------------

@Preview(showBackground = true, name = "Section Card & Switch Row")
@Composable
fun SectionCardPreview() {
    CredGuardTheme(dynamicColor = false) {
        Column(modifier = Modifier.padding(16.dp)) {
            SectionCard(
                title = "核心防护",
                subtitle = "管理基础策略与事件过滤",
            ) {
                SettingSwitchRow(
                    title = "硬化保护",
                    subtitle = "限制未授权的权限提升尝试",
                    checked = true,
                    onCheckedChange = {},
                )
            }
        }
    }
}

@Preview(showBackground = true, name = "Chip List Editor")
@Composable
fun ChipListEditorPreview() {
    CredGuardTheme(dynamicColor = false) {
        Column(modifier = Modifier.padding(16.dp)) {
            ChipListEditor(
                title = "自动放行 App UID",
                items = listOf("10182", "1000"),
                placeholder = "输入 UID (如 10182)",
                numericOnly = true,
                onAdd = {},
                onRemove = {},
            )
        }
    }
}

