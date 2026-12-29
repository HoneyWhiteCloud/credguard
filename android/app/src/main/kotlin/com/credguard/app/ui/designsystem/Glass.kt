package com.credguard.app.ui.designsystem

import android.graphics.RenderEffect as NativeEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Article
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.*
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.*
import androidx.compose.ui.platform.*
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import com.credguard.app.R
import com.credguard.app.data.MainTab
import com.credguard.app.ui.components.pressScale
import kotlinx.coroutines.launch

private val LocalSource = staticCompositionLocalOf<GraphicsLayer?> { null }
private val LocalSourceOrigin = staticCompositionLocalOf<State<Offset>?> { null }
val LocalPageInsets = compositionLocalOf { PaddingValues(0.dp) }
private val LocalScrolled = compositionLocalOf { false }

@Composable
fun topBarTitleStyle() = if (LocalUiStyle.current == UiStyle.MIUIX && !LocalScrolled.current)
    MaterialTheme.typography.headlineLarge else MaterialTheme.typography.titleLarge

@RequiresApi(33)
private class GlassLens {
    private val shader = RuntimeShader("""
        uniform shader image;
        uniform float2 extent;
        uniform float displacement;
        half4 main(float2 p) {
            float2 h = extent * 0.5;
            float2 q = p - h;
            float r = min(h.x, h.y);
            float2 d = q - clamp(q, -h + r, h - r);
            float dist = length(d);
            float edge = smoothstep(0.45, 1.0, dist / r);
            float2 uv = p - d / max(dist, 1.0) * displacement * edge;
            half4 c = image.eval(clamp(uv, float2(0.0), extent));
            half luma = dot(c.rgb, half3(0.2126, 0.7152, 0.0722));
            return half4(clamp(mix(half3(luma), c.rgb, 1.10), 0.0, c.a), c.a);
        }
    """.trimIndent())
    fun effect(size: IntSize, radius: Float, blur: NativeEffect): NativeEffect {
        shader.setFloatUniform("extent", size.width.toFloat(), size.height.toFloat())
        shader.setFloatUniform("displacement", radius * 2.25f)
        return NativeEffect.createChainEffect(NativeEffect.createRuntimeShaderEffect(shader, "image"), blur)
    }
}

@Composable
private fun Modifier.backplate(source: GraphicsLayer): Modifier {
    val offset = remember { mutableStateOf(Offset.Zero) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    val radius = with(LocalDensity.current) { 7.dp.toPx() }
    val origin = LocalSourceOrigin.current
    val blur = remember(radius) {
        runCatching { NativeEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP) }.getOrNull()
    }
    // One shader per panel. Dock animations change its size, but never its source.
    val lens = remember {
        if (Build.VERSION.SDK_INT >= 33) runCatching { GlassLens() }.getOrNull() else null
    }
    val effect = remember(size, radius, blur, lens) {
        if (size.width < 1 || size.height < 1 || blur == null) null else {
            val native = if (Build.VERSION.SDK_INT >= 33 && lens != null) {
                runCatching { lens.effect(size, radius, blur) }.getOrDefault(blur)
            } else blur
            native.asComposeRenderEffect()
        }
    }
    return this.onGloballyPositioned {
        offset.value = it.positionInRoot()
        size = it.size
    }
        .graphicsLayer { renderEffect = effect; clip = true }
        .drawBehind {
            if (effect == null) return@drawBehind
            val p = offset.value - (origin?.value ?: Offset.Zero)
            translate(-p.x, -p.y) { drawLayer(source) }
        }
}

@Composable
fun OverlayPanel(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(24.dp),
    tint: Color = MaterialTheme.colorScheme.surfaceContainer,
    content: @Composable () -> Unit,
) {
    val source = LocalSource.current
    val glass = LocalUiStyle.current == UiStyle.MORPHE_GLASS
    val traits = LocalThemeTraits.current
    val plate = if (glass && traits.blurEnabled && source != null) Modifier.backplate(source) else Modifier
    val rim = if (glass && traits.outlines) Modifier.border(1.dp, rimBrush(), shape) else Modifier
    val shade = if (glass) Modifier.dropShadow(
        shape, androidx.compose.ui.graphics.shadow.Shadow(radius = 10.dp, spread = (-2).dp, color = Color.Black.copy(alpha = 0.12f)),
    ) else Modifier
    Box(modifier.then(shade).clip(shape).then(rim)) {
        // Only the empty plate references the source. Children paint sharply, outside the effect.
        Box(Modifier.matchParentSize().then(plate))
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(
            listOf(tint.copy(alpha = if (glass) 0.80f else 1f), tint.copy(alpha = if (glass) 0.91f else 1f)),
        )))
        content()
    }
}

internal fun rimBrush() = Brush.linearGradient(listOf(Color.White.copy(alpha = 0.54f),
    Color.White.copy(alpha = 0.08f), Color.White.copy(alpha = 0.28f)))

@Composable
fun CgScaffold(
    modifier: Modifier = Modifier,
    activeList: LazyListState? = null,
    critical: Boolean = false,
    active: Boolean = true,
    topBar: @Composable () -> Unit,
    bottomBar: @Composable () -> Unit = {},
    snackbarHost: @Composable () -> Unit = {},
    content: @Composable (PaddingValues) -> Unit,
) {
    val glass = LocalUiStyle.current == UiStyle.MORPHE_GLASS
    val source = if (glass && active && LocalThemeTraits.current.blurEnabled && LocalView.current.isHardwareAccelerated) {
        rememberGraphicsLayer()
    } else null
    val origin = remember { mutableStateOf(Offset.Zero) }
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    var top by remember { mutableIntStateOf(0) }
    var bottom by remember { mutableIntStateOf(0) }
    val threshold = with(density) { 48.dp.roundToPx() }
    val scrolled by remember(activeList, threshold) {
        derivedStateOf {
            activeList != null && (
                activeList.firstVisibleItemIndex > 0 || activeList.firstVisibleItemScrollOffset > threshold
            )
        }
    }
    val insets = with(density) { PaddingValues(top = top.toDp(), bottom = bottom.toDp()) }
    val capture = if (source != null) {
        Modifier.onGloballyPositioned { origin.value = it.positionInRoot() }.drawWithContent {
            source.record { this@drawWithContent.drawContent() }
            drawLayer(source)
        }
    } else Modifier
    Box(modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))) {
        // All paths from the captured layer terminate here. No overlay is a descendant.
        Box(Modifier.fillMaxSize().then(capture).background(MaterialTheme.colorScheme.surface)) {
            CompositionLocalProvider(
                LocalSource provides null,
                LocalPageInsets provides insets,
                LocalMotion provides (active && LocalMotion.current),
            ) {
                AnimatedBackground(critical, Modifier.matchParentSize())
                content(insets)
            }
        }
        CompositionLocalProvider(
            LocalSource provides source,
            LocalSourceOrigin provides origin,
            LocalScrolled provides scrolled,
        ) {
            Box(Modifier.fillMaxSize()) {
                Box(Modifier.align(Alignment.TopCenter).onSizeChanged { top = it.height }) { topBar() }
                Column(Modifier.align(Alignment.BottomCenter).onSizeChanged { bottom = it.height }
                    .navigationBarsPadding()) { bottomBar() }
                Box(Modifier.align(Alignment.BottomCenter).padding(bottom = insets.calculateBottomPadding())) {
                    snackbarHost()
                }
                if (active && scrolled && activeList != null && WindowInsets.ime.getBottom(density) == 0) {
                    OverlayPanel(Modifier.align(Alignment.BottomEnd)
                        .padding(end = 16.dp, bottom = insets.calculateBottomPadding() + 12.dp), CircleShape) {
                        IconButton(onClick = { scope.launch { activeList.animateScrollToItem(0) } }) {
                            Icon(Icons.Rounded.KeyboardArrowUp, stringResource(R.string.cg_to_top))
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CgTopBar(
    title: @Composable () -> Unit,
    navigationIcon: @Composable () -> Unit = {},
    actions: @Composable RowScope.() -> Unit = {},
) {
    val large = LocalUiStyle.current == UiStyle.MIUIX && !LocalScrolled.current
    val height by animateDpAsState(if (large) 92.dp else 64.dp, label = "titleHeight")
    OverlayPanel(Modifier.fillMaxWidth(), RectangleShape, MaterialTheme.colorScheme.surface) {
        TopAppBar(title = title, navigationIcon = navigationIcon, actions = actions,
            expandedHeight = height, colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent))
    }
}

@Composable
fun CgFloatingNavBar(tabs: List<MainTab>, selected: MainTab, select: (MainTab) -> Unit) {
    if (tabs.isEmpty()) return
    val style = LocalUiStyle.current
    val feedback = LocalHapticFeedback.current
    val floating = style != UiStyle.MD3_EXPRESSIVE
    val inset by animateDpAsState(if (!floating) 0.dp else if (LocalScrolled.current) 24.dp else 12.dp, label = "dock")
    OverlayPanel(Modifier.fillMaxWidth().padding(horizontal = inset, vertical = if (floating) 8.dp else 0.dp),
        if (floating) CircleShape else RectangleShape) {
        BoxWithConstraints(Modifier.fillMaxWidth().padding(6.dp)) {
            val width = maxWidth / tabs.size
            val x by animateDpAsState(width * tabs.indexOf(selected).coerceAtLeast(0),
                spring(0.78f, 450f), label = "selection")
            Box(Modifier.offset { IntOffset(x.roundToPx(), 0) }.width(width).height(60.dp)
                .background(MaterialTheme.colorScheme.primaryContainer, CircleShape))
            Row(Modifier.selectableGroup()) {
                for (tab in tabs) {
                    val active = tab == selected
                    val label = if (tab == MainTab.SCOPE && tabs.size == 3) R.string.cg_protection else tab.labelRes
                    Column(Modifier.width(width).heightIn(min = 60.dp).clip(CircleShape).pressScale(targetScale = 1.03f)
                        .selectable(active, role = Role.Tab) {
                            if (!active) feedback.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            select(tab)
                        }, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                        Icon(when (tab) {
                            MainTab.OVERVIEW -> Icons.Rounded.Shield
                            MainTab.SCOPE -> Icons.Rounded.Tune
                            MainTab.POLICY -> Icons.Rounded.Security
                            MainTab.LOGS -> Icons.AutoMirrored.Rounded.Article
                        }, null, tint = if (active) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(stringResource(label), style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}
