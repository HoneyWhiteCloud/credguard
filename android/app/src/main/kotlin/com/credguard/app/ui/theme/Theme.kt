package com.credguard.app.ui.theme

import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import com.credguard.app.ui.designsystem.*
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle

private val DarkColorScheme = darkColorScheme(
    primary = primaryDark,
    onPrimary = onPrimaryDark,
    primaryContainer = primaryContainerDark,
    onPrimaryContainer = onPrimaryContainerDark,
    secondary = secondaryDark,
    onSecondary = onSecondaryDark,
    secondaryContainer = secondaryContainerDark,
    onSecondaryContainer = onSecondaryContainerDark,
    tertiary = tertiaryDark,
    error = errorDark,
    onError = onErrorDark,
    errorContainer = errorContainerDark,
    onErrorContainer = onErrorContainerDark,
    background = backgroundDark,
    surface = surfaceDark,
    surfaceContainerLowest = surfaceContainerLowestDark,
    surfaceContainerLow = surfaceContainerLowDark,
    surfaceContainer = surfaceContainerDark,
    surfaceContainerHigh = surfaceContainerHighDark,
    surfaceContainerHighest = surfaceContainerHighestDark,
)

private val LightColorScheme = lightColorScheme(
    primary = primaryLight,
    onPrimary = onPrimaryLight,
    primaryContainer = primaryContainerLight,
    onPrimaryContainer = onPrimaryContainerLight,
    secondary = secondaryLight,
    onSecondary = onSecondaryLight,
    secondaryContainer = secondaryContainerLight,
    onSecondaryContainer = onSecondaryContainerLight,
    tertiary = tertiaryLight,
    onTertiary = onTertiaryLight,
    error = errorLight,
    onError = onErrorLight,
    errorContainer = errorContainerLight,
    onErrorContainer = onErrorContainerLight,
    background = backgroundLight,
    surface = surfaceLight,
    surfaceContainerLowest = surfaceContainerLowestLight,
    surfaceContainerLow = surfaceContainerLowLight,
    surfaceContainer = surfaceContainerLight,
    surfaceContainerHigh = surfaceContainerHighLight,
    surfaceContainerHighest = surfaceContainerHighestLight,
)

val TabularTextStyle = TextStyle(fontFeatureSettings = "tnum")

@Composable
fun CredGuardTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = true,
    traits: ThemeTraits = ThemeTraits(),
    content: @Composable () -> Unit,
) {
    val dark = when (traits.tone) {
        Tone.SYSTEM -> darkTheme
        Tone.LIGHT -> false
        else -> true
    }
    val context = LocalContext.current
    val scheme = remember(context, dark, traits, dynamicColor) {
        val base = when {
            dynamicColor && traits.colorAccents == Accent.MONET ->
                if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            dark -> DarkColorScheme
            else -> LightColorScheme
        }
        val miui = traits.style == UiStyle.MIUIX
        val canvas = when {
            traits.pureBlack -> Color.Black
            miui -> if (dark) Color(0xff101114) else Color(0xfff1f3f7)
            else -> base.surface
        }
        val card = when {
            traits.pureBlack -> Color(0xff101114)
            miui -> if (dark) Color(0xff1c1d21) else Color.White
            else -> base.surfaceContainerLow
        }
        val accent = when (traits.colorAccents) {
            Accent.MONET -> base.primary
            Accent.BLUE -> if (dark) Color(0xffa4c9ff) else Color(0xff145bc2)
            Accent.JADE -> if (dark) Color(0xff63dfbe) else Color(0xff006650)
            Accent.PLUM -> if (dark) Color(0xffd4baff) else Color(0xff674098)
            Accent.MONO -> if (dark) Color(0xffeeeeee) else Color(0xff242424)
        }
        val ink = if (dark) Color(0xfff6f7fa) else Color(0xff121419)
        val secondary = lerp(card, accent, if (dark) 0.24f else 0.15f)
        val onAccent = if (accent.luminance() > 0.179f) Color.Black else Color.White
        base.copy(
            background = canvas, surface = canvas, surfaceContainerLow = card,
            primary = accent, onPrimary = onAccent,
            onSurface = ink, onBackground = ink,
            onSurfaceVariant = lerp(ink, card, 0.22f),
            primaryContainer = secondary, onPrimaryContainer = ink,
            secondary = accent, onSecondary = onAccent, secondaryContainer = secondary, onSecondaryContainer = ink,
            tertiary = if (traits.monochrome) ink else base.tertiary,
        )
    }
    val view = LocalView.current
    val window = LocalActivity.current?.window
    if (!view.isInEditMode) SideEffect {
        window?.let {
            WindowCompat.getInsetsController(it, view).apply {
                isAppearanceLightStatusBars = !dark
                isAppearanceLightNavigationBars = !dark
            }
        }
    }
    val motion = rememberMotionAllowed(traits.motion)
    CompositionLocalProvider(
        LocalUiStyle provides traits.style, LocalThemeTraits provides traits, LocalMotion provides motion,
    ) {
        MaterialTheme(colorScheme = scheme, typography = Typography, content = content)
    }
}
