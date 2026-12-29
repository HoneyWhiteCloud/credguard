package com.credguard.app.ui.designsystem

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
fun PredictivePane(enabled: Boolean, onBack: () -> Unit, content: @Composable () -> Unit) {
    val progress = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    var direction by remember { mutableFloatStateOf(1f) }
    PredictiveBackHandler(enabled) { events ->
        try {
            events.collect { event ->
                direction = if (event.swipeEdge == 0) 1f else -1f
                progress.snapTo(event.progress)
            }
            onBack()
        } catch (_: CancellationException) {
            scope.launch { progress.animateTo(0f) }
        }
    }
    Box(Modifier.fillMaxSize().graphicsLayer {
        val f = progress.value
        translationX = direction * size.width * 0.32f * f
        scaleX = 1f - 0.09f * f
        scaleY = scaleX
        shape = RoundedCornerShape((28f * f).dp)
        clip = f > 0f
    }) { content() }
}
