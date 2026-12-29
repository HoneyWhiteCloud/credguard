package com.credguard.app.ui.designsystem

import android.animation.ValueAnimator
import android.content.*
import android.os.PowerManager
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.*
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.delay
import kotlin.math.*

@Composable
fun rememberMotionAllowed(enabled: Boolean): Boolean {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val power = remember(context) { context.getSystemService(PowerManager::class.java) }
    var allowed by remember { mutableStateOf(false) }
    DisposableEffect(context, lifecycle, power) {
        fun update() {
            allowed = lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) &&
                power?.isPowerSaveMode != true && ValueAnimator.areAnimatorsEnabled()
        }
        val observer = LifecycleEventObserver { _, _ -> update() }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = update()
        }
        ContextCompat.registerReceiver(context, receiver, IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED)
        lifecycle.addObserver(observer)
        update()
        onDispose {
            lifecycle.removeObserver(observer)
            context.unregisterReceiver(receiver)
        }
    }
    return allowed && enabled
}

@Composable
fun AnimatedBackground(critical: Boolean, modifier: Modifier) {
    val traits = LocalThemeTraits.current
    val scene = traits.animatedBackground
    if (traits.style != UiStyle.MORPHE_GLASS || scene == Scene.NONE) return
    val motion = LocalMotion.current
    val time = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(motion) {
        if (motion) {
            val elapsed = time.floatValue
            val start = withFrameNanos { it }
            while (true) {
                delay(40)
                withFrameNanos { time.floatValue = elapsed + (it - start) / 1e9f }
            }
        }
    }
    val a = if (critical) Color(0xffff8035) else Color(0xff009ae6)
    val b = if (critical) Color(0xffe7395d) else Color(0xff00c995)
    Canvas(modifier) {
        val t = time.floatValue
        val side = size.minDimension
        if (side <= 0f) return@Canvas
        if (traits.pureBlack && scene == Scene.MESH) {
            repeat(42) {
                val phase = it * 2.399f
                drawCircle(a.copy(alpha = 0.19f + 0.12f * sin(t + phase)), 1.2f,
                    Offset(size.width * abs(sin(phase)), size.height * abs(cos(phase)) + sin(t + it) * 6))
            }
        } else when (scene) {
            Scene.NONE -> Unit
            Scene.LAVA, Scene.MESH -> repeat(if (scene == Scene.MESH) 3 else 5) { i ->
                val u = t * (0.18f + i * 0.03f) + i * 2.2f
                val c = Offset(size.width * (0.5f + 0.47f * sin(u)), size.height * (0.45f + 0.36f * cos(u)))
                val r = side * if (scene == Scene.MESH) 0.93f else 0.48f + 0.09f * sin(u)
                val tint = if (i % 2 == 0) a else b
                drawCircle(Brush.radialGradient(listOf(tint.copy(alpha = if (traits.pureBlack) 0.10f else 0.25f), tint.copy(alpha = 0f)), c, r), r, c)
            }
            Scene.RINGS -> repeat(8) {
                val f = (it + t * 0.48f) % 8 / 8f
                drawCircle(a.copy(alpha = (1 - f) * 0.24f), side * f,
                    style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2f))
            }
            Scene.GRID -> {
                val step = 28 * density
                val tint = b.copy(alpha = 0.13f)
                for (i in 0..ceil(size.width / step).toInt())
                    drawLine(tint, Offset(i * step, 0f), Offset(i * step, size.height))
                for (i in 0..ceil(size.height / step).toInt()) {
                    val y = i * step + (t * 8) % step
                    drawLine(tint, Offset(0f, y), Offset(size.width, y))
                }
            }
        }
    }
}
