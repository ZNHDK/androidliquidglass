package com.example.app.ui.dock // <-- Replace with target package

/*
 * Drop-in Android Liquid Glass Bottom Dock based on Kyant0/AndroidLiquidGlass (Apache-2.0)
 * (io.github.kyant0:backdrop:2.0.2 + io.github.kyant0:shapes:1.2.1).
 *
 * Supports two host modes:
 *   - Mode A (Pure Compose):   LiquidBottomDockScaffold(...) — direct layerBackdrop(backdrop)
 *   - Mode B (WebView / View): LiquidBottomDockOverlay(...)  — samples PixelCopy DockBackdropFrame
 *
 * Three-layer optical architecture:
 *   1. Container glass row   — drawBackdrop(backdrop, Capsule, vibrancy + blur(8.dp) + lens(24.dp))
 *   2. Offscreen accent row  — alpha(0f) + layerBackdrop(tabsBackdrop) + ColorFilter.tint(accentColor)
 *   3. Selection thumb       — drawBackdrop(rememberCombinedBackdrop(backdrop, tabsBackdrop),
 *                              lens(10.dp * p, 14.dp * p, chromaticAberration = true), velocity squash)
 */

import android.graphics.RenderEffect as AndroidRenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import android.view.HapticFeedbackConstants
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.EaseOut
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.fastCoerceIn
import androidx.compose.ui.util.fastRoundToInt
import androidx.compose.ui.util.lerp
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberCombinedBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.shadow.InnerShadow
import com.kyant.backdrop.shadow.Shadow
import com.kyant.shapes.Capsule
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign

// ---------------------------------------------------------------------------
// Public configuration models & Coolapk-calibrated light theme tokens
// ---------------------------------------------------------------------------

data class DockTabSpec(
    val label: String,
    val fillPath: String,
    val fillAlpha: Float = 0.16f,
    val strokePath: String,
    val detailPath: String? = null,
    val accentFillPath: String? = null,
)

data class DockBackdropFrame(
    val image: ImageBitmap,
)

data class DockState(
    val tab: Int = 0,
    val visible: Boolean = true,
    val glass: Boolean = true,
    val motion: Boolean = true,
    val bottomInset: Int = 0,
)

val DefaultDockAccentColor = Color(0xFFFF2D55)
val DefaultDockContentColor = Color(0xFF4A4E5E)
val DefaultDockGlassContainerColor = Color(0xFFFAFAFA).copy(alpha = 0.4f)
val DefaultDockSolidContainerColor = Color(0xFFF6F7FB).copy(alpha = 0.95f)
val DefaultDockStaticPillColor = Color.Black.copy(alpha = 0.08f)

/** Example 24x24 duotone tab specs — replace with your app's own tabs. */
val SampleDockTabs = listOf(
    DockTabSpec(
        label = "首页",
        fillPath = "M4 7.5A2.5 2.5 0 0 1 6.5 5h11A2.5 2.5 0 0 1 20 7.5v10a2.5 2.5 0 0 1-2.5 2.5h-11A2.5 2.5 0 0 1 4 17.5Z",
        fillAlpha = 0.16f,
        strokePath = "M4 7.5A2.5 2.5 0 0 1 6.5 5h11A2.5 2.5 0 0 1 20 7.5v10a2.5 2.5 0 0 1-2.5 2.5h-11A2.5 2.5 0 0 1 4 17.5ZM7.5 2.5h9",
        accentFillPath = "M10.4 9.7c0-.6.65-.95 1.15-.65l4.4 2.75c.48.3.48 1 0 1.3l-4.4 2.75c-.5.3-1.15-.05-1.15-.65Z",
    ),
    DockTabSpec(
        label = "云盘",
        fillPath = "M6.8 18.5H17.2C19.6 18.5 21.3 16.6 21.3 14.3C21.3 12.2 19.7 10.5 17.7 10.2C17.1 7.1 14.3 4.8 11.1 4.8C7.6 4.8 4.8 7.5 4.6 11C3.2 11.6 2.3 13 2.3 14.7C2.3 16.8 4.3 18.5 6.8 18.5Z",
        fillAlpha = 0.16f,
        strokePath = "M6.8 18.5H17.2C19.6 18.5 21.3 16.6 21.3 14.3C21.3 12.2 19.7 10.5 17.7 10.2C17.1 7.1 14.3 4.8 11.1 4.8C7.6 4.8 4.8 7.5 4.6 11C3.2 11.6 2.3 13 2.3 14.7C2.3 16.8 4.3 18.5 6.8 18.5Z",
        detailPath = "M12 16V10.5M9.5 13L12 10.5L14.5 13",
    ),
    DockTabSpec(
        label = "收藏",
        fillPath = "M12 20.3C10.5 19.3 3.5 14.4 3.5 9.1C3.5 6.1 5.7 3.9 8.5 3.9C10.2 3.9 11.4 4.8 12 6.1C12.6 4.8 13.8 3.9 15.5 3.9C18.3 3.9 20.5 6.1 20.5 9.1C20.5 14.4 13.5 19.3 12 20.3Z",
        fillAlpha = 0.18f,
        strokePath = "M12 20.3C10.5 19.3 3.5 14.4 3.5 9.1C3.5 6.1 5.7 3.9 8.5 3.9C10.2 3.9 11.4 4.8 12 6.1C12.6 4.8 13.8 3.9 15.5 3.9C18.3 3.9 20.5 6.1 20.5 9.1C20.5 14.4 13.5 19.3 12 20.3Z",
    ),
    DockTabSpec(
        label = "设置",
        fillPath = "M10.22 5.02 L10.81 2.88 Q12 2.35 13.19 2.88 L13.78 5.02 Q15.45 6.02 17.15 6.97 L19.3 6.41 Q20.36 7.18 20.5 8.47 L18.93 10.05 Q18.9 12 18.93 13.95 L20.5 15.53 Q20.36 16.82 19.3 17.59 L17.15 17.03 Q15.45 17.98 13.78 18.98 L13.19 21.12 Q12 21.65 10.81 21.12 L10.22 18.98 Q8.55 17.98 6.85 17.03 L4.7 17.59 Q3.64 16.82 3.5 15.53 L5.07 13.95 Q5.1 12 5.07 10.05 L3.5 8.47 Q3.64 7.17 4.7 6.41 L6.85 6.97 Q8.55 6.02 10.22 5.02 Z",
        fillAlpha = 0.16f,
        strokePath = "M10.22 5.02 L10.81 2.88 Q12 2.35 13.19 2.88 L13.78 5.02 Q15.45 6.02 17.15 6.97 L19.3 6.41 Q20.36 7.18 20.5 8.47 L18.93 10.05 Q18.9 12 18.93 13.95 L20.5 15.53 Q20.36 16.82 19.3 17.59 L17.15 17.03 Q15.45 17.98 13.78 18.98 L13.19 21.12 Q12 21.65 10.81 21.12 L10.22 18.98 Q8.55 17.98 6.85 17.03 L4.7 17.59 Q3.64 16.82 3.5 15.53 L5.07 13.95 Q5.1 12 5.07 10.05 L3.5 8.47 Q3.64 7.17 4.7 6.41 L6.85 6.97 Q8.55 6.02 10.22 5.02 Z",
        detailPath = "M12 8.9A3.1 3.1 0 1 0 12 15.1A3.1 3.1 0 1 0 12 8.9Z",
    ),
)

// Single-pass AGSL progressive blur + bottom mist dissolve (chained onto GPU BlurEffect on API 33+)
private const val PROGRESSIVE_BOTTOM_BLUR_AGSL = """
    uniform shader content;
    uniform float height;
    uniform half3 bgColor;
    half4 main(float2 coord) {
        float t = clamp(coord.y / max(height, 1.0), 0.0, 1.0);
        float blurA = t * t;
        float mistA = smoothstep(0.18, 1.0, t) * 0.72;
        half4 c = content.eval(coord);
        half4 src = half4(bgColor * half(mistA), half(mistA));
        half4 dst = half4(c.rgb * half(blurA), half(blurA));
        return src + dst * half(1.0 - mistA);
    }
"""

// ---------------------------------------------------------------------------
// Mode A — Pure Jetpack Compose host (direct in-tree layerBackdrop)
// ---------------------------------------------------------------------------

@Composable
fun LiquidBottomDockScaffold(
    tabs: List<DockTabSpec>,
    selectedTab: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    visible: Boolean = true,
    glass: Boolean = true,
    motion: Boolean = true,
    accentColor: Color = DefaultDockAccentColor,
    contentColor: Color = DefaultDockContentColor,
    containerColor: Color = DefaultDockGlassContainerColor,
    backgroundColor: Color = Color(0xFFF7F7FA),
    content: @Composable BoxScope.() -> Unit,
) {
    val density = LocalDensity.current
    val navBarBottomPx = WindowInsets.navigationBars.getBottom(density)
    val backdrop = rememberLayerBackdrop {
        drawRect(backgroundColor)
        drawContent()
    }

    Box(modifier.fillMaxSize().background(backgroundColor)) {
        // Wrap scrollable page content in layerBackdrop so the floating dock refracts it live.
        Box(Modifier.fillMaxSize().layerBackdrop(backdrop), content = content)

        if (visible) {
            // Soft bottom mist veil so content dissolves smoothly behind the floating capsule.
            val bottom = with(density) { navBarBottomPx.toDp() }
            val bottomPad = maxOf(bottom + 1.dp, 20.dp)
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(bottomPad + 80.dp)
                    .background(
                        Brush.verticalGradient(
                            0.0f to backgroundColor.copy(alpha = 0.0f),
                            0.28f to backgroundColor.copy(alpha = 0.14f),
                            0.68f to backgroundColor.copy(alpha = 0.48f),
                            1.0f to backgroundColor.copy(alpha = 0.82f),
                        ),
                    ),
            )
            DockBarHost(
                tabs = tabs,
                state = DockState(
                    tab = selectedTab,
                    visible = true,
                    glass = glass && Build.VERSION.SDK_INT >= 33,
                    motion = motion,
                    bottomInset = navBarBottomPx,
                ),
                backdrop = backdrop,
                accentColor = accentColor,
                contentColor = contentColor,
                containerColor = containerColor,
                onSelect = onSelect,
            )
        }
    }
}

// ---------------------------------------------------------------------------
// Mode B — Hybrid WebView / View overlay panel (PixelCopy strip + AGSL blur)
// ---------------------------------------------------------------------------

@Composable
fun LiquidBottomDockOverlay(
    tabs: List<DockTabSpec>,
    state: DockState,
    frame: State<DockBackdropFrame?>,
    backgroundColor: Int,
    onSelect: (Int) -> Unit,
    accentColor: Color = DefaultDockAccentColor,
    contentColor: Color = DefaultDockContentColor,
    containerColor: Color = DefaultDockGlassContainerColor,
) {
    val backdrop = rememberLayerBackdrop {
        drawRect(Color(backgroundColor))
        frame.value?.let { captured ->
            drawImage(
                captured.image,
                dstOffset = IntOffset.Zero,
                dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()),
            )
        }
    }

    Box(Modifier.fillMaxSize()) {
        if (state.visible && state.glass) {
            Box(Modifier.fillMaxSize().layerBackdrop(backdrop))
            if (Build.VERSION.SDK_INT >= 33) {
                val fadeShader = remember { RuntimeShader(PROGRESSIVE_BOTTOM_BLUR_AGSL) }
                val bgR = ((backgroundColor shr 16) and 0xFF) / 255f
                val bgG = ((backgroundColor shr 8) and 0xFF) / 255f
                val bgB = (backgroundColor and 0xFF) / 255f
                Canvas(
                    Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            val h = size.height.coerceAtLeast(1f)
                            val r = 10.dp.toPx()
                            fadeShader.setFloatUniform("height", h)
                            fadeShader.setFloatUniform("bgColor", bgR, bgG, bgB)
                            val blur = AndroidRenderEffect.createBlurEffect(r, r, Shader.TileMode.CLAMP)
                            val fade = AndroidRenderEffect.createRuntimeShaderEffect(fadeShader, "content")
                            renderEffect = AndroidRenderEffect.createChainEffect(fade, blur).asComposeRenderEffect()
                        },
                ) {
                    frame.value?.let { captured ->
                        drawImage(
                            captured.image,
                            dstOffset = IntOffset.Zero,
                            dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()),
                        )
                    }
                }
            }
        }
        if (state.visible) {
            if (!state.glass || Build.VERSION.SDK_INT < 33) {
                val bg = Color(backgroundColor)
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                0.0f to bg.copy(alpha = 0.0f),
                                0.28f to bg.copy(alpha = 0.14f),
                                0.68f to bg.copy(alpha = 0.48f),
                                1.0f to bg.copy(alpha = 0.82f),
                            ),
                        ),
                )
            }
            DockBarHost(
                tabs = tabs,
                state = state,
                backdrop = backdrop,
                accentColor = accentColor,
                contentColor = contentColor,
                containerColor = containerColor,
                onSelect = onSelect,
            )
        }
    }
}

// ---------------------------------------------------------------------------
// Shared Dock Bar Host & Three-Layer LiquidBottomTabs
// ---------------------------------------------------------------------------

internal val LocalLiquidBottomTabScale = staticCompositionLocalOf { { 1f } }

@Composable
internal fun RowScope.LiquidBottomTab(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val scale = LocalLiquidBottomTabScale.current
    Column(
        modifier
            .clip(Capsule())
            .clickable(
                interactionSource = null,
                indication = null,
                role = Role.Tab,
                onClick = onClick,
            )
            .fillMaxHeight()
            .weight(1f)
            .graphicsLayer {
                val s = scale()
                scaleX = s
                scaleY = s
            },
        verticalArrangement = Arrangement.spacedBy(1.5f.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
        content = content,
    )
}

@Composable
private fun BoxScope.DockBarHost(
    tabs: List<DockTabSpec>,
    state: DockState,
    backdrop: Backdrop,
    accentColor: Color,
    contentColor: Color,
    containerColor: Color,
    onSelect: (Int) -> Unit,
) {
    var selectedTab by remember { mutableIntStateOf(state.tab) }
    LaunchedEffect(state.tab) {
        selectedTab = state.tab
    }
    val view = LocalView.current
    val bottom = with(LocalDensity.current) { state.bottomInset.toDp() }
    val bottomPad = maxOf(bottom + 1.dp, 20.dp)
    val dockModifier = Modifier
        .align(Alignment.BottomCenter)
        .padding(start = 20.dp, end = 20.dp, bottom = bottomPad)
        .widthIn(max = 420.dp)
        .height(56.dp)

    val dispatchSelect: (Int) -> Unit = { index ->
        selectedTab = index
        if (index != state.tab) {
            view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            onSelect(index)
        }
    }

    when {
        state.glass && state.motion && Build.VERSION.SDK_INT >= 33 -> {
            LiquidBottomTabs(
                selectedTabIndex = { selectedTab },
                onTabSelected = dispatchSelect,
                backdrop = backdrop,
                tabsCount = tabs.size,
                accentColor = accentColor,
                containerColor = containerColor,
                modifier = dockModifier,
            ) {
                tabs.forEachIndexed { index, spec ->
                    LiquidBottomTab(
                        onClick = { selectedTab = index },
                        modifier = Modifier.semantics {
                            contentDescription = spec.label
                            selected = selectedTab == index
                        },
                    ) {
                        DockTabContent(spec = spec, tint = contentColor)
                    }
                }
            }
        }
        state.glass && Build.VERSION.SDK_INT >= 33 -> {
            StaticGlassDock(
                tabs = tabs,
                backdrop = backdrop,
                selectedTab = selectedTab,
                accentColor = accentColor,
                contentColor = contentColor,
                containerColor = containerColor,
                onSelect = dispatchSelect,
                modifier = dockModifier,
            )
        }
        else -> {
            StaticDock(
                tabs = tabs,
                selectedTab = selectedTab,
                accentColor = accentColor,
                contentColor = contentColor,
                onSelect = dispatchSelect,
                modifier = dockModifier,
            )
        }
    }
}

@Composable
private fun LiquidBottomTabs(
    selectedTabIndex: () -> Int,
    onTabSelected: (index: Int) -> Unit,
    backdrop: Backdrop,
    tabsCount: Int,
    accentColor: Color,
    containerColor: Color,
    modifier: Modifier = Modifier,
    content: @Composable RowScope.() -> Unit,
) {
    val tabsBackdrop = rememberLayerBackdrop()

    BoxWithConstraints(
        modifier,
        contentAlignment = Alignment.CenterStart,
    ) {
        val density = LocalDensity.current
        val tabWidth = with(density) {
            (constraints.maxWidth.toFloat() - 8f.dp.toPx()) / tabsCount
        }
        val tabWidthState by rememberUpdatedState(tabWidth)
        val selectedTabIndexState by rememberUpdatedState(selectedTabIndex)
        val onTabSelectedState by rememberUpdatedState(onTabSelected)

        val offsetAnimation = remember { Animatable(0f) }
        val panelOffset by remember(density, constraints.maxWidth) {
            derivedStateOf {
                val fraction = (offsetAnimation.value / constraints.maxWidth.coerceAtLeast(1)).fastCoerceIn(-1f, 1f)
                with(density) {
                    4f.dp.toPx() * fraction.sign * EaseOut.transform(abs(fraction))
                }
            }
        }

        val isLtr = LocalLayoutDirection.current == LayoutDirection.Ltr
        val view = LocalView.current
        val animationScope = rememberCoroutineScope()
        var currentIndex by remember { mutableIntStateOf(selectedTabIndex()) }
        var isDragging by remember { mutableStateOf(false) }

        val dampedDragAnimation = remember(animationScope) {
            DampedDragAnimation(
                animationScope = animationScope,
                initialValue = selectedTabIndex().toFloat(),
                valueRange = 0f..(tabsCount - 1).toFloat(),
                visibilityThreshold = 0.001f,
                initialScale = 1f,
                pressedScale = 68f / 48f,
                onDragStarted = {
                    isDragging = true
                    view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                },
                onDragStopped = {
                    isDragging = false
                    val targetIndex = targetValue.fastRoundToInt().fastCoerceIn(0, tabsCount - 1)
                    currentIndex = targetIndex
                    animateToValue(targetIndex.toFloat())
                    animationScope.launch {
                        offsetAnimation.animateTo(0f, spring(1f, 300f, 0.5f))
                    }
                },
                onDrag = { _, dragAmount ->
                    updateValue(
                        (targetValue + dragAmount.x / tabWidthState * if (isLtr) 1f else -1f)
                            .fastCoerceIn(0f, (tabsCount - 1).toFloat()),
                    )
                    animationScope.launch {
                        offsetAnimation.snapTo(offsetAnimation.value + dragAmount.x)
                    }
                },
            )
        }
        val draggedIndex by remember {
            derivedStateOf {
                dampedDragAnimation.targetValue.fastRoundToInt().fastCoerceIn(0, tabsCount - 1)
            }
        }
        LaunchedEffect(draggedIndex) {
            if (isDragging) {
                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            }
        }

        LaunchedEffect(Unit) {
            snapshotFlow { selectedTabIndexState() }
                .collectLatest { index -> currentIndex = index }
        }
        LaunchedEffect(dampedDragAnimation) {
            snapshotFlow { currentIndex }
                .drop(1)
                .collectLatest { index ->
                    dampedDragAnimation.animateToValue(index.toFloat())
                    onTabSelectedState(index)
                }
        }

        val interactiveHighlight = remember(animationScope) {
            InteractiveHighlight(
                animationScope = animationScope,
                position = { size, _ ->
                    Offset(
                        if (isLtr) (dampedDragAnimation.value + 0.5f) * tabWidthState + panelOffset
                        else size.width - (dampedDragAnimation.value + 0.5f) * tabWidthState + panelOffset,
                        size.height / 2f,
                    )
                },
            )
        }

        // 1. Container glass row — neutral icons/labels over live refracted glass.
        Row(
            Modifier
                .graphicsLayer { translationX = panelOffset }
                .drawBackdrop(
                    backdrop = backdrop,
                    shape = { Capsule() },
                    effects = {
                        vibrancy()
                        blur(8f.dp.toPx())
                        lens(24f.dp.toPx(), 24f.dp.toPx())
                    },
                    layerBlock = {
                        val progress = dampedDragAnimation.pressProgress
                        val scale = lerp(1f, 1f + 16f.dp.toPx() / size.width, progress)
                        scaleX = scale
                        scaleY = scale
                    },
                    onDrawSurface = { drawRect(containerColor) },
                )
                .then(interactiveHighlight.modifier)
                .height(56f.dp)
                .fillMaxWidth()
                .padding(4f.dp),
            verticalAlignment = Alignment.CenterVertically,
            content = content,
        )

        // 2. Invisible accent-tinted layer sampled by the selection thumb.
        CompositionLocalProvider(
            LocalLiquidBottomTabScale provides {
                lerp(1f, 1.2f, dampedDragAnimation.pressProgress)
            },
        ) {
            Row(
                Modifier
                    .clearAndSetSemantics {}
                    .alpha(0f)
                    .layerBackdrop(tabsBackdrop)
                    .graphicsLayer { translationX = panelOffset }
                    .drawBackdrop(
                        backdrop = backdrop,
                        shape = { Capsule() },
                        effects = {
                            val progress = dampedDragAnimation.pressProgress
                            vibrancy()
                            blur(8f.dp.toPx())
                            lens(24f.dp.toPx() * progress, 24f.dp.toPx() * progress)
                        },
                        highlight = {
                            val progress = dampedDragAnimation.pressProgress
                            Highlight.Default.copy(alpha = progress)
                        },
                        onDrawSurface = { drawRect(containerColor) },
                    )
                    .then(interactiveHighlight.modifier)
                    .height(48f.dp)
                    .fillMaxWidth()
                    .padding(horizontal = 4f.dp)
                    .graphicsLayer(colorFilter = ColorFilter.tint(accentColor)),
                verticalAlignment = Alignment.CenterVertically,
                content = content,
            )
        }

        // 3. Selection thumb — samples combined backdrop + accent-tinted tab layer.
        Box(
            Modifier
                .padding(horizontal = 4f.dp)
                .graphicsLayer {
                    translationX =
                        if (isLtr) dampedDragAnimation.value * tabWidth + panelOffset
                        else size.width - (dampedDragAnimation.value + 1f) * tabWidth + panelOffset
                }
                .then(interactiveHighlight.gestureModifier)
                .then(dampedDragAnimation.modifier)
                .drawBackdrop(
                    backdrop = rememberCombinedBackdrop(backdrop, tabsBackdrop),
                    shape = { Capsule() },
                    effects = {
                        val progress = dampedDragAnimation.pressProgress
                        lens(
                            10f.dp.toPx() * progress,
                            14f.dp.toPx() * progress,
                            chromaticAberration = true,
                        )
                    },
                    highlight = {
                        val progress = dampedDragAnimation.pressProgress
                        Highlight.Default.copy(alpha = progress)
                    },
                    shadow = {
                        val progress = dampedDragAnimation.pressProgress
                        Shadow(alpha = progress)
                    },
                    innerShadow = {
                        val progress = dampedDragAnimation.pressProgress
                        InnerShadow(radius = 8f.dp * progress, alpha = progress)
                    },
                    layerBlock = {
                        scaleX = dampedDragAnimation.scaleX
                        scaleY = dampedDragAnimation.scaleY
                        val velocity = dampedDragAnimation.velocity / 10f
                        scaleX /= 1f - (velocity * 0.75f).fastCoerceIn(-0.2f, 0.2f)
                        scaleY *= 1f - (velocity * 0.25f).fastCoerceIn(-0.2f, 0.2f)
                    },
                    onDrawSurface = {
                        val progress = dampedDragAnimation.pressProgress
                        drawRect(Color.Black.copy(alpha = 0.1f), alpha = 1f - progress)
                        drawRect(Color.Black.copy(alpha = 0.03f * progress))
                    },
                )
                .height(48f.dp)
                .fillMaxWidth(1f / tabsCount),
        )
    }
}

// ---------------------------------------------------------------------------
// Duotone Icon + Label Content & Fallbacks
// ---------------------------------------------------------------------------

@Composable
private fun ColumnScope.DockTabContent(
    spec: DockTabSpec,
    tint: Color,
) {
    val parsedPaths = remember(spec) {
        Triple(
            PathParser().parsePathString(spec.fillPath).toPath(),
            PathParser().parsePathString(spec.strokePath).toPath(),
            spec.detailPath?.let { PathParser().parsePathString(it).toPath() },
        )
    }
    val accentFill = remember(spec) {
        spec.accentFillPath?.let { PathParser().parsePathString(it).toPath() }
    }

    Canvas(Modifier.size(22.dp)) {
        val stroke = Stroke(1.85f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        scale(size.width / 24f, size.height / 24f, pivot = Offset.Zero) {
            drawPath(parsedPaths.first, tint.copy(alpha = tint.alpha * spec.fillAlpha), style = Fill)
            accentFill?.let { drawPath(it, tint.copy(alpha = tint.alpha * 0.88f), style = Fill) }
            drawPath(parsedPaths.second, tint, style = stroke)
            parsedPaths.third?.let { drawPath(it, tint, style = stroke) }
        }
    }
    BasicText(
        spec.label,
        style = TextStyle(
            color = tint,
            fontSize = 10.sp,
            fontWeight = FontWeight.Medium,
        ),
    )
}

@Composable
private fun StaticGlassDock(
    tabs: List<DockTabSpec>,
    backdrop: Backdrop,
    selectedTab: Int,
    accentColor: Color,
    contentColor: Color,
    containerColor: Color,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier
            .drawBackdrop(
                backdrop = backdrop,
                shape = { Capsule() },
                effects = {
                    vibrancy()
                    blur(8f.dp.toPx())
                    lens(24f.dp.toPx(), 24f.dp.toPx())
                },
                onDrawSurface = { drawRect(containerColor) },
            )
            .padding(4.dp),
    ) {
        StaticDockRow(tabs, selectedTab, accentColor, contentColor, onSelect)
    }
}

@Composable
private fun StaticDock(
    tabs: List<DockTabSpec>,
    selectedTab: Int,
    accentColor: Color,
    contentColor: Color,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier
            .background(DefaultDockSolidContainerColor, Capsule())
            .padding(4.dp),
    ) {
        StaticDockRow(tabs, selectedTab, accentColor, contentColor, onSelect)
    }
}

@Composable
private fun StaticDockRow(
    tabs: List<DockTabSpec>,
    selectedTab: Int,
    accentColor: Color,
    contentColor: Color,
    onSelect: (Int) -> Unit,
) {
    Row(
        Modifier.fillMaxSize(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        tabs.forEachIndexed { index, spec ->
            val active = selectedTab == index
            Column(
                Modifier
                    .clip(Capsule())
                    .then(
                        if (active) Modifier.background(DefaultDockStaticPillColor, Capsule())
                        else Modifier
                    )
                    .clickable(
                        interactionSource = null,
                        indication = null,
                        role = Role.Tab,
                    ) { onSelect(index) }
                    .semantics {
                        contentDescription = spec.label
                        selected = active
                    }
                    .fillMaxHeight()
                    .weight(1f),
                verticalArrangement = Arrangement.spacedBy(1.5.dp, Alignment.CenterVertically),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                DockTabContent(
                    spec = spec,
                    tint = if (active) accentColor else contentColor,
                )
            }
        }
    }
}
