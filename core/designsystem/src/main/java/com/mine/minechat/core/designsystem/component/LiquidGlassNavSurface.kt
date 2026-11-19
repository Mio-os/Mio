package com.mine.minechat.core.designsystem.component

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.rememberCanvasBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.shadow.InnerShadow
import com.kyant.backdrop.shadow.Shadow
import com.mine.minechat.core.model.NavBarMode

// 全局导航栏模式下发（MainActivity 根层提供，默认 Normal 不开启液态玻璃）
val LocalNavBarMode = compositionLocalOf { NavBarMode.Normal }

private val DefaultGlassBlur = 8.dp
private val DefaultRefractionHeight = 20.dp
private val DefaultRefractionAmount = 24.dp
private val LensRefractionHeight = 10.dp
private val LensRefractionAmount = 14.dp
private val LensInnerShadowRadius = 8.dp
private val LightGlassTint = Color(0xFFFFFFFF).copy(alpha = 0.56f)
private val DarkGlassTint = Color(0xFF282B34).copy(alpha = 0.52f)
private val LightLensTint = Color(0xFFFFFFFF).copy(alpha = 0.42f)
private val DarkLensTint = Color(0xFFFFFFFF).copy(alpha = 0.20f)
private val LightRestLensFill = Color.Black.copy(alpha = 0.08f)
private val DarkRestLensFill = Color.White.copy(alpha = 0.12f)
private val ActiveLensShade = Color.Black.copy(alpha = 0.03f)
private const val GlowAmbientAlpha = 0.08f
private const val GlowSpotAlpha = 0.22f
private const val GlowRadiusFactor = 1.45f

// 悬浮导航栏 / 分段轨道液态玻璃底座（实时折射背后内容 + 高光描边 + 可选按住微膨）
@Composable
fun Modifier.liquidGlassNavBar(
    backdrop: Backdrop? = null,
    blurRadius: Dp = DefaultGlassBlur,
    refractionHeight: Dp = DefaultRefractionHeight,
    refractionAmount: Dp = DefaultRefractionAmount,
    pressProgress: () -> Float = { 0f },
): Modifier {
    val isDark = MaterialTheme.colorScheme.background.luminance() <= 0.5f
    val fallbackBg = MaterialTheme.colorScheme.surfaceContainerLow
    val resolvedBackdrop = backdrop ?: rememberCanvasBackdrop { drawRect(fallbackBg) }
    val surfaceTint = if (isDark) DarkGlassTint else LightGlassTint
    return drawBackdrop(
        backdrop = resolvedBackdrop,
        shape = { CircleShape },
        effects = {
            vibrancy()
            blur(blurRadius.toPx())
            lens(refractionHeight.toPx(), refractionAmount.toPx())
        },
        highlight = { Highlight.Default },
        layerBlock = {
            val p = pressProgress()
            if (p > 0f) {
                val scale = lerp(1f, 1f + 12.dp.toPx() / size.width.coerceAtLeast(1f), p)
                scaleX = scale
                scaleY = scale
            }
        },
        onDrawSurface = { drawRect(surfaceTint) },
    )
}

// 交互式液态水滴透镜（对齐 LiquidBottomTabs 三层范式）：
// 静止期克制柔和选中底；按住/长按/拖动期（pressProgress → 1）爆发色散折射 + 边缘高光 + 浮起阴影 + 内阴影 + 弹性放大
@Composable
fun Modifier.liquidGlassInteractiveLens(
    backdrop: Backdrop,
    pressProgress: () -> Float,
    scaleXProvider: () -> Float,
    scaleYProvider: () -> Float,
): Modifier {
    val isDark = MaterialTheme.colorScheme.background.luminance() <= 0.5f
    val restFill = if (isDark) DarkRestLensFill else LightRestLensFill
    return drawBackdrop(
        backdrop = backdrop,
        shape = { CircleShape },
        effects = {
            val p = pressProgress()
            lens(
                refractionHeight = LensRefractionHeight.toPx() * p,
                refractionAmount = LensRefractionAmount.toPx() * p,
                chromaticAberration = true,
            )
        },
        highlight = { Highlight.Default.copy(alpha = pressProgress()) },
        shadow = { Shadow(alpha = pressProgress()) },
        innerShadow = {
            val p = pressProgress()
            InnerShadow(radius = LensInnerShadowRadius * p, alpha = p)
        },
        layerBlock = {
            scaleX = scaleXProvider()
            scaleY = scaleYProvider()
        },
        onDrawSurface = {
            val p = pressProgress()
            drawRect(restFill, alpha = (1f - p).coerceIn(0f, 1f))
            drawRect(ActiveLensShade, alpha = p.coerceIn(0f, 1f))
        },
    )
}

// 手指落点径向亮斑（InteractiveHighlight 同款视觉，纯 Compose 硬件加速全版本可用）
fun Modifier.liquidGlassTouchGlow(
    pressProgress: () -> Float,
    touchPosition: () -> Offset,
): Modifier = drawWithContent {
    val p = pressProgress()
    if (p > 0.005f) {
        drawRect(Color.White.copy(alpha = GlowAmbientAlpha * p), blendMode = BlendMode.Plus)
        val pos = touchPosition()
        val center = Offset(pos.x.coerceIn(0f, size.width), pos.y.coerceIn(0f, size.height))
        val radius = (size.minDimension * GlowRadiusFactor).coerceAtLeast(1f)
        drawRect(
            brush = Brush.radialGradient(
                colors = listOf(Color.White.copy(alpha = GlowSpotAlpha * p), Color.Transparent),
                center = center,
                radius = radius,
            ),
            blendMode = BlendMode.Plus,
        )
    }
    drawContent()
}

// 分段滑块内的静态/滑动液态玻璃透镜胶囊（供 SegmentTabRow 与创作库滑块用）
@Composable
fun Modifier.liquidGlassLensPill(
    backdrop: Backdrop? = null,
): Modifier {
    val isDark = MaterialTheme.colorScheme.background.luminance() <= 0.5f
    val fallbackBg = MaterialTheme.colorScheme.surfaceContainerHigh
    val resolvedBackdrop = backdrop ?: rememberCanvasBackdrop { drawRect(fallbackBg) }
    val lensTint = if (isDark) DarkLensTint else LightLensTint
    return drawBackdrop(
        backdrop = resolvedBackdrop,
        shape = { CircleShape },
        effects = {
            lens(
                refractionHeight = LensRefractionHeight.toPx(),
                refractionAmount = LensRefractionAmount.toPx(),
                chromaticAberration = true,
            )
        },
        highlight = { Highlight.Default },
        innerShadow = { InnerShadow(radius = LensInnerShadowRadius, alpha = 0.35f) },
        onDrawSurface = { drawRect(lensTint) },
    )
}
