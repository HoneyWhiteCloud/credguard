package com.credguard.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.BasicAlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.credguard.app.R
import com.credguard.app.ui.ConfirmRequest
import com.credguard.app.ui.designsystem.CgBottomSheet
import com.credguard.app.ui.designsystem.LocalUiStyle
import com.credguard.app.ui.designsystem.UiStyle
import com.credguard.app.ui.theme.TabularTextStyle
import java.text.NumberFormat

internal data class DialogAction(
    val label: String,
    val onClick: () -> Unit,
    val destructive: Boolean = false,
    val icon: ImageVector? = null,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ActionDialog(
    title: String,
    message: String,
    onDismiss: () -> Unit,
    alternate: DialogAction,
    confirm: DialogAction?,
    cancelLabel: String = stringResource(R.string.action_cancel),
    icon: ImageVector? = null,
    details: @Composable () -> Unit = {},
) {
    val colors = MaterialTheme.colorScheme
    val panel: @Composable () -> Unit = {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 20.dp, top = 22.dp, bottom = 14.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (icon != null) {
                    Icon(icon, contentDescription = null, tint = colors.error, modifier = Modifier.size(24.dp))
                    Spacer(Modifier.width(10.dp))
                }
                Text(
                    title,
                    modifier = Modifier.semantics { heading() },
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Spacer(Modifier.height(12.dp))
            Text(message, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
            details()
            Spacer(Modifier.height(16.dp))
            DialogActions {
                TextButton(
                    onClick = alternate.onClick,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                    colors = ButtonDefaults.textButtonColors(
                        contentColor = if (alternate.destructive) colors.error else colors.primary,
                    ),
                ) {
                    alternate.icon?.let {
                        Icon(it, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                    }
                    Text(alternate.label, textAlign = TextAlign.Center)
                }
                TextButton(
                    onClick = onDismiss,
                    colors = ButtonDefaults.textButtonColors(contentColor = colors.onSurface),
                ) {
                    Text(cancelLabel, textAlign = TextAlign.Center)
                }
                if (confirm != null) {
                    Button(
                        onClick = confirm.onClick,
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                        colors = if (confirm.destructive) ButtonDefaults.buttonColors(
                            containerColor = colors.errorContainer,
                            contentColor = colors.onErrorContainer,
                        ) else ButtonDefaults.buttonColors(),
                    ) {
                        Text(confirm.label, textAlign = TextAlign.Center)
                    }
                }
            }
        }
    }
    if (LocalUiStyle.current == UiStyle.MIUIX) {
        CgBottomSheet(onDismissRequest = onDismiss) { panel() }
    } else {
        BasicAlertDialog(onDismissRequest = onDismiss) {
            Surface(
                shape = AlertDialogDefaults.shape,
                color = AlertDialogDefaults.containerColor,
                tonalElevation = AlertDialogDefaults.TonalElevation,
                content = panel,
            )
        }
    }
}

/** Keep the alternative at the start and the cancel/confirm pair at the end.
 * If any label would wrap, give every action its own full-width row instead. */
@Composable
private fun DialogActions(content: @Composable () -> Unit) {
    Layout(content = content, modifier = Modifier.fillMaxWidth()) { actions, constraints ->
        val gap = 8.dp.roundToPx()
        val width = constraints.maxWidth
        val needed = actions.sumOf { it.maxIntrinsicWidth(Constraints.Infinity) } + gap * (actions.size - 1)
        val stack = needed > width
        val buttons = actions.map {
            it.measure(Constraints(minWidth = if (stack) width else 0, maxWidth = width, minHeight = 48.dp.roundToPx()))
        }
        if (stack) {
            layout(width, buttons.sumOf { it.height } + gap * (buttons.size - 1)) {
                var y = 0
                // Main action first, related action next, dismissal last.
                for (index in if (buttons.size == 3) listOf(2, 0, 1) else listOf(0, 1)) {
                    val button = buttons[index]
                    button.placeRelative(0, y)
                    y += button.height + gap
                }
            }
        } else {
            val height = buttons.maxOf { it.height }
            layout(width, height) {
                var x = width
                for (index in buttons.indices.reversed()) {
                    val button = buttons[index]
                    x -= button.width
                    button.placeRelative(if (index == 0) 0 else x, (height - button.height) / 2)
                    x -= gap
                }
            }
        }
    }
}

@Composable
internal fun EventLogCounts(clear: ConfirmRequest.ClearEvents) {
    val locale = LocalLocale.current.platformLocale
    val formatter = remember(locale) { NumberFormat.getIntegerInstance(locale) }
    val colors = MaterialTheme.colorScheme
    Spacer(Modifier.height(16.dp))
    Surface(shape = RoundedCornerShape(12.dp), color = colors.surfaceContainerLow) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            @Composable
            fun CountRow(label: String, count: Int, critical: Boolean = false) {
                Row(
                    modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                    Text(
                        formatter.format(count),
                        style = MaterialTheme.typography.titleSmall.merge(TabularTextStyle),
                        color = if (critical && count > 0) colors.error else colors.onSurface,
                    )
                }
            }
            CountRow(stringResource(R.string.log_count_current), clear.currentLog)
            CountRow(stringResource(R.string.log_count_loaded), clear.loaded)
            CountRow(stringResource(R.string.log_count_loaded_critical), clear.loadedCritical, critical = true)
        }
    }
}
