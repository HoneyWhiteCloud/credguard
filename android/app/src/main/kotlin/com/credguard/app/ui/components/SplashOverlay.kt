package com.credguard.app.ui.components

import androidx.compose.ui.tooling.preview.Preview
import com.credguard.app.ui.theme.CredGuardTheme
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.graphics.luminance
import com.credguard.app.ui.designsystem.LocalThemeTraits
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.credguard.app.ui.theme.splashBgDark
import com.credguard.app.ui.theme.splashBgLight
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Clean MD2-inspired icon-centric launch transition:
 * elevated Material shield surface settles via FastOutSlowIn while the inner checkmark
 * draws itself along its vector path via PathMeasure (~380ms total, tap-to-skip).
 */
@Composable
fun SplashOverlay(onFinished: () -> Unit) {
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val bgColor = when {
        LocalThemeTraits.current.pureBlack -> Color.Black
        isDark -> splashBgDark
        else -> splashBgLight
    }
    val iconSurfaceColor = if (isDark) Color(0xFF003B52) else Color(0xFF00506E)

    val iconScale = remember { Animatable(0.90f) }
    val iconAlpha = remember { Animatable(0f) }
    val elevationProgress = remember { Animatable(0f) }
    val checkTrim = remember { Animatable(0f) }
    val titleAlpha = remember { Animatable(0f) }

    LaunchedEffect(Unit) {
        launch {
            iconAlpha.animateTo(1f, tween(durationMillis = 150, easing = FastOutSlowInEasing))
        }
        launch {
            iconScale.animateTo(1f, tween(durationMillis = 200, easing = FastOutSlowInEasing))
        }
        launch {
            elevationProgress.animateTo(1f, tween(durationMillis = 220, easing = FastOutSlowInEasing))
        }
        launch {
            delay(80)
            checkTrim.animateTo(1f, tween(durationMillis = 220, easing = FastOutSlowInEasing))
        }
        launch {
            delay(110)
            titleAlpha.animateTo(1f, tween(durationMillis = 160, easing = FastOutSlowInEasing))
        }
        delay(380)
        onFinished()
    }

    val shadowDp = (2f + 4f * elevationProgress.value).dp

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(bgColor)
            .clickable(
                indication = null,
                interactionSource = remember { MutableInteractionSource() },
            ) { onFinished() },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = iconSurfaceColor,
                shadowElevation = shadowDp,
                modifier = Modifier
                    .size(76.dp)
                    .graphicsLayer {
                        scaleX = iconScale.value
                        scaleY = iconScale.value
                        alpha = iconAlpha.value
                    },
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Canvas(modifier = Modifier.size(54.dp)) {
                        // Coordinate transform matching ic_launcher_foreground.xml (viewport 30..78 -> 48x48 box)
                        val scale = size.minDimension / 56f
                        val ox = (size.width - 56f * scale) / 2f
                        val oy = (size.height - 56f * scale) / 2f
                        fun sx(x: Float) = ox + (x - 26f) * scale
                        fun sy(y: Float) = oy + (y - 26f) * scale

                        // Shield silhouette (classic MD2 geometric shield)
                        val shieldPath = Path().apply {
                            moveTo(sx(54f), sy(30.5f))
                            lineTo(sx(36f), sy(38.4f))
                            lineTo(sx(36f), sy(52.1f))
                            cubicTo(
                                sx(36f), sy(64.2f),
                                sx(43.7f), sy(74.8f),
                                sx(54f), sy(77.9f),
                            )
                            cubicTo(
                                sx(64.3f), sy(74.8f),
                                sx(72f), sy(64.2f),
                                sx(72f), sy(52.1f),
                            )
                            lineTo(sx(72f), sy(38.4f))
                            close()
                        }
                        drawPath(
                            path = shieldPath,
                            color = Color.White,
                        )

                        // Animated inner checkmark path drawn with MD2 trim-path stroke
                        val progress = checkTrim.value
                        if (progress > 0f) {
                            val fullCheck = Path().apply {
                                moveTo(sx(45.5f), sy(53.8f))
                                lineTo(sx(50.8f), sy(59.1f))
                                lineTo(sx(62.8f), sy(46.8f))
                            }
                            val partial = Path()
                            val measure = PathMeasure()
                            measure.setPath(fullCheck, forceClosed = false)
                            measure.getSegment(0f, measure.length * progress, partial, startWithMoveTo = true)
                            drawPath(
                                path = partial,
                                color = iconSurfaceColor,
                                style = Stroke(
                                    width = 4.2f * scale,
                                    cap = StrokeCap.Round,
                                    join = StrokeJoin.Round,
                                ),
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            Text(
                text = "CredGuard",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.graphicsLayer { alpha = titleAlpha.value },
            )
        }
    }
}

@Preview(showBackground = true, name = "Splash Overlay")
@Composable
fun SplashOverlayPreview() {
    CredGuardTheme(dynamicColor = false) {
        SplashOverlay(onFinished = {})
    }
}

