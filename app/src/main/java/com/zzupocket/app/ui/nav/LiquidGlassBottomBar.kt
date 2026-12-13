package com.zzupocket.app.ui.nav

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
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
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/** 与 v5 预览一致：折射 12、内容放大 1.66、彩边 1.00。 */
private val GlassBarHeight = 72.dp
private val GlassBarPadding = 4.dp
private val GlassLensHeight = 64.dp
private const val REST_POP = 0.42f
private const val REFRACTION_DP = 12f
private const val MAGNIFICATION = 1.66f

private val MoveSpring = spring<Float>(dampingRatio = 0.48f, stiffness = 740f)
private val PopSpring = spring<Float>(dampingRatio = 0.42f, stiffness = 560f)

/**
 * 悬浮液态玻璃导航栏：玻璃底板、图标采样副本、可拖动透镜三层分离。
 *
 * 透镜静止时保留 42% 的冒出量；按住任意格后放大并跟随手指，松手吸附最近格。
 * 页面与图标副本分开录制，避免把导航栏自己录进去形成递归。
 */
@Composable
fun LiquidGlassBottomBar(
    backdrop: Backdrop,
    destinations: List<Destination>,
    currentRoute: String?,
    onSelect: (String) -> Unit,
    darkTheme: Boolean,
    transparent: Boolean,
    modifier: Modifier = Modifier,
) {
    if (destinations.isEmpty()) return
    val selectedIndex = destinations.indexOfFirst { it.route == currentRoute }.coerceAtLeast(0)
    val lensPosition = remember { Animatable(selectedIndex.toFloat()) }
    val pop = remember { Animatable(REST_POP) }
    var dragging by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val tabsBackdrop = rememberLayerBackdrop()
    val lensBackdrop = rememberCombinedBackdrop(backdrop, tabsBackdrop)

    LaunchedEffect(selectedIndex, destinations.size, dragging) {
        if (!dragging) {
            lensPosition.animateTo(selectedIndex.toFloat(), MoveSpring)
        }
    }

    val baseSurface = if (darkTheme) {
        val factor = if (transparent) 0.72f else 1f
        Brush.verticalGradient(
            listOf(
                Color(0xFF1E263A).copy(alpha = 0.42f * factor),
                Color(0xFF111827).copy(alpha = 0.52f * factor),
                Color(0xFF090D16).copy(alpha = 0.62f * factor),
            ),
        )
    } else {
        val factor = if (transparent) 0.72f else 1f
        Brush.verticalGradient(
            listOf(
                Color.White.copy(alpha = 0.56f * factor),
                Color(0xFFF2F5FA).copy(alpha = 0.48f * factor),
                Color.White.copy(alpha = 0.58f * factor),
            ),
        )
    }
    val normalIcon = if (darkTheme) Color(0xCC9AA6BC) else Color(0xB35B6472)
    val selectedIcon = if (darkTheme) Color.White else Color(0xFF202634)

    BoxWithConstraints(
        modifier = modifier
            .navigationBarsPadding()
            .padding(horizontal = 13.dp)
            .padding(bottom = 12.dp)
            .widthIn(max = 376.dp)
            .fillMaxWidth(),
        contentAlignment = Alignment.CenterStart,
    ) {
        val density = LocalDensity.current
        val paddingPx = with(density) { GlassBarPadding.toPx() }
        val tabWidthPx = (constraints.maxWidth.toFloat() - paddingPx * 2f) / destinations.size

        // ① 真实交互与玻璃底板。子项保留 selectable 语义，读屏仍能读出页面名称。
        Row(
            modifier = Modifier
                .drawBackdrop(
                    backdrop = backdrop,
                    shape = { androidx.compose.foundation.shape.RoundedCornerShape(36.dp) },
                    effects = {
                        vibrancy()
                        blur(6.dp.toPx())
                        lens(
                            refractionHeight = 11.dp.toPx(),
                            refractionAmount = REFRACTION_DP.dp.toPx(),
                            depthEffect = true,
                            chromaticAberration = true,
                        )
                    },
                    highlight = {
                        Highlight.Plain.copy(
                            width = 1.dp,
                            alpha = if (darkTheme) 0.52f else 0.68f,
                        )
                    },
                    shadow = {
                        Shadow(
                            radius = 20.dp,
                            offset = DpOffset(0.dp, 8.dp),
                            color = Color.Black.copy(alpha = if (darkTheme) 0.35f else 0.18f),
                        )
                    },
                    layerBlock = {
                        val press = ((pop.value - REST_POP) / (1f - REST_POP)).coerceIn(0f, 1f)
                        val scale = 1f + 8.dp.toPx() / size.width * press
                        scaleX = scale
                        scaleY = scale
                    },
                    onDrawSurface = {
                        drawRect(baseSurface)
                        drawRect(
                            Brush.verticalGradient(
                                listOf(
                                    Color.White.copy(alpha = if (darkTheme) 0.10f else 0.18f),
                                    Color.Transparent,
                                    Color.White.copy(alpha = if (darkTheme) 0.06f else 0.12f),
                                ),
                            ),
                        )
                    },
                )
                .pointerInput(destinations.size, tabWidthPx) {
                    if (tabWidthPx <= 0f) return@pointerInput
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val downPosition = ((down.position.x - paddingPx) / tabWidthPx - 0.5f)
                            .coerceIn(0f, destinations.lastIndex.toFloat())
                        var currentPosition = downPosition
                        var moved = false
                        dragging = true
                        scope.launch { lensPosition.snapTo(downPosition) }
                        scope.launch { pop.animateTo(1f, PopSpring) }
                        try {
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                if (abs(change.position.x - down.position.x) > viewConfiguration.touchSlop) {
                                    moved = true
                                }
                                if (moved) {
                                    val next = ((change.position.x - paddingPx) / tabWidthPx - 0.5f)
                                        .coerceIn(0f, destinations.lastIndex.toFloat())
                                    currentPosition = next
                                    scope.launch { lensPosition.snapTo(next) }
                                    change.consume()
                                }
                                if (!change.pressed) break
                            }
                        } finally {
                            val target = if (moved) {
                                currentPosition.roundToInt().coerceIn(0, destinations.lastIndex)
                            } else {
                                downPosition.roundToInt().coerceIn(0, destinations.lastIndex)
                            }
                            dragging = false
                            scope.launch { lensPosition.animateTo(target.toFloat(), MoveSpring) }
                            scope.launch { pop.animateTo(REST_POP, PopSpring) }
                            if (moved) onSelect(destinations[target].route)
                        }
                    }
                }
                .height(GlassBarHeight)
                .fillMaxWidth()
                .padding(GlassBarPadding),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            destinations.forEachIndexed { index, destination ->
                GlassTabIcon(
                    destination = destination,
                    selected = index == selectedIndex,
                    tint = if (index == selectedIndex) selectedIcon else normalIcon,
                    onClick = { onSelect(destination.route) },
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                )
            }
        }

        // ② 隐形图标副本：只给透镜采样，不参与点击和读屏。
        Row(
            modifier = Modifier
                .clearAndSetSemantics { }
                .alpha(0f)
                .layerBackdrop(tabsBackdrop)
                .height(GlassBarHeight)
                .fillMaxWidth()
                .padding(GlassBarPadding)
                .graphicsLayer(colorFilter = ColorFilter.tint(selectedIcon)),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            destinations.forEachIndexed { index, destination ->
                GlassTabIcon(
                    destination = destination,
                    selected = index == selectedIndex,
                    tint = if (index == selectedIndex) selectedIcon else normalIcon,
                    onClick = null,
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                )
            }
        }

        // ③ 浮动透镜：页面 + 图标副本共同采样，放大的是内容，不只是轮廓。
        Box(
            modifier = Modifier
                .padding(horizontal = GlassBarPadding)
                .graphicsLayer {
                    translationX = lensPosition.value * tabWidthPx
                }
                .drawBackdrop(
                    backdrop = lensBackdrop,
                    shape = { androidx.compose.foundation.shape.RoundedCornerShape(32.dp) },
                    effects = {
                        val p = pop.value.coerceIn(0f, 1.2f)
                        lens(
                            refractionHeight = 11.dp.toPx() * (0.85f + 0.35f * p),
                            refractionAmount = REFRACTION_DP.dp.toPx() * (0.35f + 0.65f * p),
                            depthEffect = true,
                            chromaticAberration = true, // 库中色散系数固定为 1.00
                        )
                    },
                    highlight = {
                        val press = ((pop.value - REST_POP) / (1f - REST_POP)).coerceIn(0f, 1f)
                        Highlight.Plain.copy(width = 1.dp, alpha = 0.48f + 0.52f * press)
                    },
                    shadow = {
                        val press = ((pop.value - REST_POP) / (1f - REST_POP)).coerceIn(0f, 1f)
                        Shadow(radius = 16.dp, alpha = 0.42f + 0.58f * press)
                    },
                    innerShadow = {
                        val press = ((pop.value - REST_POP) / (1f - REST_POP)).coerceIn(0f, 1f)
                        InnerShadow(radius = 8.dp, alpha = 0.24f + 0.76f * press)
                    },
                    layerBlock = {
                        val p = pop.value.coerceIn(0f, 1.2f)
                        scaleX = 1f + 0.06f * p
                        scaleY = 1f + 0.15f * p
                        translationY = -6.dp.toPx() * p
                    },
                    onDrawBackdrop = { drawOriginal ->
                        val p = pop.value.coerceIn(0f, 1f)
                        val magnification = 1f + (MAGNIFICATION - 1f) * p
                        withTransform({
                            scale(magnification, magnification, pivot = center)
                        }) {
                            drawOriginal()
                        }
                    },
                    onDrawSurface = {
                        drawRect(
                            if (darkTheme) Color(0xFF101626).copy(alpha = 0.16f)
                            else Color.White.copy(alpha = 0.16f),
                        )
                    },
                )
                .height(GlassLensHeight)
                .fillMaxWidth(1f / destinations.size),
        )
    }
}

@Composable
private fun GlassTabIcon(
    destination: Destination,
    selected: Boolean,
    tint: Color,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val interactionModifier = if (onClick == null) {
        modifier.clearAndSetSemantics { }
    } else {
        modifier.selectable(
            selected = selected,
            interactionSource = interactionSource,
            indication = null,
            role = Role.Tab,
            onClick = onClick,
        )
    }
    Column(
        modifier = interactionModifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            imageVector = destination.outlinedIcon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(if (selected) 24.dp else 22.dp),
        )
        Spacer(Modifier.height(1.dp))
        Text(
            text = destination.label,
            color = tint,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            softWrap = false,
        )
    }
}
