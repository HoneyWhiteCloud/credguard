package com.credguard.app.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.credguard.app.R
import com.credguard.app.ui.theme.splashBgDark
import com.credguard.app.ui.theme.splashBgLight
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun SplashOverlay(onFinished: () -> Unit) {
    val isDark = isSystemInDarkTheme()
    val bgColor = if (isDark) splashBgDark else splashBgLight
    val accent = MaterialTheme.colorScheme.primary

    val iconScale = remember { Animatable(0.72f) }
    val iconAlpha = remember { Animatable(0f) }
    val ring1Progress = remember { Animatable(0f) }
    val ring2Progress = remember { Animatable(0f) }
    val textAlpha = remember { Animatable(0f) }
    val textOffsetY = remember { Animatable(24f) }

    LaunchedEffect(Unit) {
        launch {
            iconScale.animateTo(
                targetValue = 1f,
                animationSpec = spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMediumLow),
            )
        }
        launch {
            iconAlpha.animateTo(1f, tween(220, easing = FastOutSlowInEasing))
        }
        launch {
            ring1Progress.animateTo(1f, tween(620, easing = FastOutSlowInEasing))
        }
        launch {
            delay(110)
            launch {
                ring2Progress.animateTo(1f, tween(560, easing = FastOutSlowInEasing))
            }
            launch {
                textAlpha.animateTo(1f, tween(240, easing = FastOutSlowInEasing))
            }
            launch {
                textOffsetY.animateTo(0f, tween(260, easing = FastOutSlowInEasing))
            }
        }
        delay(680)
        onFinished()
    }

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
        Canvas(modifier = Modifier.size(240.dp)) {
            val baseRadius = size.minDimension * 0.22f
            val r1 = ring1Progress.value
            if (r1 > 0f) {
                drawCircle(
                    color = accent.copy(alpha = (1f - r1) * 0.34f),
                    radius = baseRadius * (1f + r1 * 1.45f),
                    style = Stroke(width = 2.dp.toPx()),
                )
            }
            val r2 = ring2Progress.value
            if (r2 > 0f) {
                drawCircle(
                    color = accent.copy(alpha = (1f - r2) * 0.24f),
                    radius = baseRadius * (1f + r2 * 1.85f),
                    style = Stroke(width = 1.5.dp.toPx()),
                )
            }
        }

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Box(
                modifier = Modifier
                    .size(88.dp)
                    .graphicsLayer {
                        scaleX = iconScale.value
                        scaleY = iconScale.value
                        alpha = iconAlpha.value
                    }
                    .clip(RoundedCornerShape(24.dp))
                    .background(
                        Brush.linearGradient(
                            colors = listOf(Color(0xFF002B3D), Color(0xFF00668A)),
                        ),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_launcher_foreground),
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(84.dp),
                )
            }

            Spacer(modifier = Modifier.height(18.dp))

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.graphicsLayer {
                    alpha = textAlpha.value
                    translationY = textOffsetY.value
                },
            ) {
                Text(
                    text = "CredGuard",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "KERNEL PRIVILEGE SENTINEL",
                    style = MaterialTheme.typography.labelSmall,
                    letterSpacing = 2.2.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
