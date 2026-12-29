@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
package com.credguard.app.ui.designsystem

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import com.credguard.app.ui.components.pressScale

// Stable presentation API for screens. Library-specific defaults live at this boundary.
typealias CgSnackbarState = SnackbarHostState

object CgTheme {
    val colorScheme @Composable get() = MaterialTheme.colorScheme
    val typography @Composable get() = MaterialTheme.typography
}

@Composable
fun CgText(
    text: String, modifier: Modifier = Modifier, color: Color = Color.Unspecified,
    style: TextStyle = LocalTextStyle.current, fontWeight: FontWeight? = null, fontFamily: FontFamily? = null,
    maxLines: Int = Int.MAX_VALUE, overflow: TextOverflow = TextOverflow.Clip,
) = Text(text, modifier, color = color, style = style, fontWeight = fontWeight,
    fontFamily = fontFamily, maxLines = maxLines, overflow = overflow)

@Composable
fun CgIcon(imageVector: ImageVector, contentDescription: String?, modifier: Modifier = Modifier,
    tint: Color = LocalContentColor.current) = Icon(imageVector, contentDescription, modifier, tint)

@Composable
fun CgIconButton(onClick: () -> Unit, content: @Composable () -> Unit) =
    IconButton(onClick, Modifier.pressScale(), content = content)

@Composable
fun CgSurface(modifier: Modifier = Modifier, shape: Shape = RectangleShape,
    color: Color = MaterialTheme.colorScheme.surface, shadowElevation: Dp = 0.dp,
    content: @Composable () -> Unit) {
    val glass = LocalUiStyle.current == UiStyle.MORPHE_GLASS
    Surface(modifier = modifier, shape = shape, color = if (glass) color.copy(alpha = color.alpha * 0.91f) else color,
        contentColor = contentColorFor(color), shadowElevation = shadowElevation, content = content)
}

@Composable
fun CgTonalButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit) =
    FilledTonalButton(onClick, modifier, enabled, shape = controlShape(), content = content)

@Composable
fun CgOutlinedButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
    destructive: Boolean = false, content: @Composable RowScope.() -> Unit) {
    val ink = if (destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    OutlinedButton(onClick, modifier, enabled, shape = controlShape(),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = ink), content = content)
}

@Composable
private fun controlShape() = if (LocalUiStyle.current == UiStyle.MIUIX) RoundedCornerShape(18.dp) else CircleShape

@Composable
fun CgTextButton(onClick: () -> Unit, modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) =
    TextButton(onClick, modifier.pressScale(), content = content)

@Composable
fun CgTextField(value: String, onValueChange: (String) -> Unit, modifier: Modifier = Modifier,
    singleLine: Boolean = false, label: @Composable (() -> Unit)? = null,
    placeholder: @Composable (() -> Unit)? = null, leadingIcon: @Composable (() -> Unit)? = null,
    trailingIcon: @Composable (() -> Unit)? = null, supportingText: @Composable (() -> Unit)? = null,
    isError: Boolean = false, keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default) {
    OutlinedTextField(value, onValueChange, modifier, singleLine = singleLine, label = label,
        placeholder = placeholder, leadingIcon = leadingIcon, trailingIcon = trailingIcon,
        supportingText = supportingText, isError = isError, keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions, shape = if (LocalUiStyle.current == UiStyle.MIUIX)
            RoundedCornerShape(18.dp) else RoundedCornerShape(12.dp))
}

@Composable
fun CgCheckbox(checked: Boolean, onCheckedChange: (Boolean) -> Unit) = Checkbox(checked, onCheckedChange)

@Composable
fun CgDivider(modifier: Modifier = Modifier) = HorizontalDivider(
    if (LocalUiStyle.current == UiStyle.MIUIX) modifier.padding(horizontal = 10.dp) else modifier,
)

@Composable
fun CgSpinner() = CircularProgressIndicator()

@Composable
fun CgProgress(modifier: Modifier = Modifier) = LinearProgressIndicator(modifier)

@Composable
fun CgRefreshBox(isRefreshing: Boolean, onRefresh: () -> Unit, modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit) = PullToRefreshBox(isRefreshing, onRefresh, modifier, content = content)

@Composable
fun SingleChoiceSegmentedButtonRowScope.CgSegment(
    selected: Boolean, onClick: () -> Unit, index: Int, count: Int, content: @Composable () -> Unit,
) {
    SegmentedButton(selected, onClick, SegmentedButtonDefaults.itemShape(index, count),
        icon = {}, label = content)
}
