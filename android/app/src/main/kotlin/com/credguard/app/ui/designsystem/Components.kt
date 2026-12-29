@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
package com.credguard.app.ui.designsystem

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import com.credguard.app.ui.components.pressScale
import com.credguard.app.ui.theme.TabularTextStyle

/** Cubic continuous corners, tangent to the straight edges. */
private object ContinuousShape : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val w = size.width
        val h = size.height
        val r = minOf(with(density) { 24.dp.toPx() }, w / 2, h / 2)
        return Outline.Generic(Path().apply {
            moveTo(r, 0f)
            lineTo(w - r, 0f)
            cubicTo(w, 0f, w, 0f, w, r)
            lineTo(w, h - r)
            cubicTo(w, h, w, h, w - r, h)
            lineTo(r, h)
            cubicTo(0f, h, 0f, h, 0f, h - r)
            lineTo(0f, r)
            cubicTo(0f, 0f, 0f, 0f, r, 0f)
            close()
        })
    }
}

@Composable
fun CgCard(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(20.dp),
    tint: Color = MaterialTheme.colorScheme.surfaceContainerLow,
    content: @Composable ColumnScope.() -> Unit,
) {
    val traits = LocalThemeTraits.current
    val glass = traits.style == UiStyle.MORPHE_GLASS
    val outline = if (traits.style == UiStyle.MIUIX) ContinuousShape else shape
    val rim = if (glass && traits.outlines) Modifier.border(1.dp, rimBrush(), outline) else Modifier
    val color = tint
    val shade = if (glass) Modifier.dropShadow(
        outline, androidx.compose.ui.graphics.shadow.Shadow(radius = 8.dp, spread = (-2).dp,
            color = Color.Black.copy(alpha = 0.08f), offset = DpOffset(0.dp, 3.dp)),
    ) else Modifier
    val bg = if (glass) Modifier.background(Brush.linearGradient(listOf(
        color.copy(alpha = 0.91f), color.copy(alpha = 0.78f)))) else Modifier.background(color)
    CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
        Column(modifier.then(shade).clip(outline).then(bg).then(rim), content = content)
    }
}

@Composable
fun CgHeroStatusCard(modifier: Modifier, tint: Color, content: @Composable ColumnScope.() -> Unit) =
    CgCard(modifier, RoundedCornerShape(28.dp), tint, content)

@Composable
fun CgChip(selected: Boolean, onClick: () -> Unit, label: @Composable () -> Unit,
    modifier: Modifier = Modifier, enabled: Boolean = true, leadingIcon: @Composable (() -> Unit)? = null) {
    val rounded = LocalUiStyle.current != UiStyle.MD3_EXPRESSIVE
    FilterChip(selected, onClick, label, modifier.pressScale(enabled), enabled, leadingIcon = leadingIcon,
        shape = if (rounded) CircleShape else RoundedCornerShape(10.dp),
        border = if (rounded) null else FilterChipDefaults.filterChipBorder(enabled, selected),
        colors = FilterChipDefaults.filterChipColors(containerColor = MaterialTheme.colorScheme.surfaceContainer))
}

@Composable
fun CgSegmentedRow(modifier: Modifier = Modifier, content: @Composable SingleChoiceSegmentedButtonRowScope.() -> Unit) {
    SingleChoiceSegmentedButtonRow(modifier, content = content)
}

@Composable
fun CgButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit) {
    Button(onClick, modifier, enabled, shape = if (LocalUiStyle.current == UiStyle.MIUIX)
        RoundedCornerShape(18.dp) else CircleShape, content = content)
}

@Composable
fun CgBottomSheet(onDismissRequest: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val radius = if (LocalUiStyle.current == UiStyle.MIUIX) 32.dp else 24.dp
    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        sheetState = rememberBottomSheetState(
            initialValue = SheetValue.Hidden,
            enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
        ),
        shape = RoundedCornerShape(topStart = radius, topEnd = radius),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        content = content,
    )
}

@Composable
fun CgDialog(onDismissRequest: () -> Unit, confirmButton: @Composable () -> Unit,
    dismissButton: @Composable (() -> Unit)? = null, icon: @Composable (() -> Unit)? = null,
    title: @Composable () -> Unit, text: @Composable () -> Unit) {
    if (LocalUiStyle.current == UiStyle.MIUIX) {
        CgBottomSheet(onDismissRequest) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
                icon?.invoke()
                ProvideTextStyle(MaterialTheme.typography.titleLarge, title)
                text()
                FlowRow(horizontalArrangement = Arrangement.Center) {
                    dismissButton?.invoke()
                    confirmButton()
                }
            }
        }
    } else {
        AlertDialog(
            onDismissRequest = onDismissRequest,
            confirmButton = confirmButton,
            dismissButton = dismissButton,
            title = title,
            icon = icon,
            text = { Box(Modifier.verticalScroll(rememberScrollState())) { text() } },
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        )
    }
}

@Composable
fun CgSectionCard(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    trailing: @Composable (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val sizing = if (LocalMotion.current) {
        Modifier.animateContentSize(animationSpec = spring(stiffness = 450f, dampingRatio = 0.95f))
    } else Modifier
    CgCard(
        modifier = modifier.fillMaxWidth().then(sizing),
        shape = RoundedCornerShape(20.dp),
        tint = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        modifier = Modifier.semantics { heading() },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    if (!subtitle.isNullOrBlank()) {
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (trailing != null) {
                    Spacer(modifier = Modifier.width(8.dp))
                    trailing()
                }
            }
            Spacer(modifier = Modifier.height(12.dp))
            content()
        }
    }
}

@Composable
fun CgSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit,
) {
    // Single toggleable node with Role.Switch: TalkBack announces one control instead of a
    // clickable row plus a separately focusable Switch.
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .toggleable(
                value = checked,
                enabled = enabled,
                role = Role.Switch,
                onValueChange = onCheckedChange,
            )
            .padding(vertical = 8.dp, horizontal = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (subtitle.isNotBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (LocalUiStyle.current == UiStyle.MIUIX) {
            val travel = if (checked) 21.dp else 3.dp
            val offset = if (LocalMotion.current) {
                animateDpAsState(travel, spring(0.76f, 580f), label = "switch").value
            } else travel
            val active = MaterialTheme.colorScheme.primary
            val thumb = if (checked) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.surface
            Box(Modifier.size(50.dp, 32.dp).alpha(if (enabled) 1f else 0.45f)
                .background(if (checked) active else MaterialTheme.colorScheme.outline, CircleShape)) {
                Box(Modifier.offset { IntOffset(offset.roundToPx(), 3.dp.roundToPx()) }.size(26.dp).background(thumb, CircleShape))
            }
        } else Switch(checked = checked, enabled = enabled, onCheckedChange = null)
    }
    if (LocalUiStyle.current == UiStyle.MIUIX) HorizontalDivider(Modifier.padding(start = 8.dp), thickness = 0.5.dp)
}

@Composable
fun CgMetricTile(
    label: String,
    value: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    highlightError: Boolean = false,
    compact: Boolean = false,
) {
    val shape = RoundedCornerShape(14.dp)
    Surface(
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = modifier
            .clip(shape)
            .pressScale()
            .clickable(role = Role.Button, onClick = onClick),
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = value,
                style = (if (compact) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleLarge)
                    .merge(TabularTextStyle),
                fontWeight = FontWeight.Bold,
                color = if (highlightError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
