package com.mine.mio.core.designsystem.component

import android.os.Build
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.LayerBackdrop
import com.kyant.backdrop.backdrops.rememberCanvasBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.colorControls
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.highlight.HighlightStyle
import com.kyant.backdrop.shadow.InnerShadow
import com.kyant.backdrop.shadow.Shadow
import com.mine.mio.core.designsystem.theme.LocalDarkMode
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine

private val PressExpandDelta = 12.dp

// Default blur radius tuned for live-content glass nav bar sampling
private val DefaultGlassBlur = 8.dp
private val DefaultRefractionHeight = 20.dp
private val DefaultRefractionAmount = 24.dp
private val NavBarShadowRadius = 14.dp
private val NavBarShadowOffsetY = 3.dp
private val LensRefractionHeight = 10.dp
private val LensRefractionAmount = 14.dp
private val LensInnerShadowRadius = 8.dp
private const val LightGlassTintAlpha = 0.64f
private const val DarkGlassTintAlpha = 0.52f
// API < 31 无硬件 RenderEffect 模糊，抬高雾面遮罩不透明度防止清晰底层文字穿透重影
private const val FallbackLightGlassTintAlpha = 0.92f
private const val FallbackDarkGlassTintAlpha = 0.88f
private const val LightGlassBrightnessBoost = 0.02f
private const val DarkGlassBrightnessBoost = 0.03f
private const val LightRestLensAlpha = 0.56f
private const val DarkRestLensAlpha = 0.12f
private const val ActiveLensTintAlpha = 0.08f
// API < 33 无 RuntimeShader 折射透镜，按住/拖动期保留胶囊底色避免指示器视觉消失
private const val FallbackPressedLensRetention = 0.85f
private const val FallbackActiveLensTintAlpha = 0.14f
private const val LightHighlightAlpha = 0.70f
private const val DarkHighlightAlpha = 0.24f
private const val LightBarShadowAlpha = 0.05f
private const val DarkBarShadowAlpha = 0.18f
private const val LightLensShadowAlpha = 0.09f
private const val DarkLensShadowAlpha = 0.24f
private const val LightLensInnerShadowAlpha = 0.06f
private const val DarkLensInnerShadowAlpha = 0.16f
private const val LightGlowAmbientAlpha = 0.08f
private const val LightGlowSpotAlpha = 0.22f
private const val DarkGlowAmbientAlpha = 0.07f
private const val DarkGlowSpotAlpha = 0.20f
private const val GlowRadiusFactor = 1.45f

internal fun liquidGlassHighlightColor(isDark: Boolean): Color =
    Color.White.copy(alpha = if (isDark) DarkHighlightAlpha else LightHighlightAlpha)

internal fun liquidGlassTouchGlowColor(isDark: Boolean): Color = Color.White

internal fun glassNavTintAlpha(isDark: Boolean, supportsBlur: Boolean): Float = when {
    supportsBlur && isDark -> DarkGlassTintAlpha
    supportsBlur -> LightGlassTintAlpha
    isDark -> FallbackDarkGlassTintAlpha
    else -> FallbackLightGlassTintAlpha
}

internal fun glassLensSurfaceAlphas(pressProgress: Float, supportsLens: Boolean): Pair<Float, Float> {
    val p = pressProgress.coerceIn(0f, 1f)
    return if (supportsLens) {
        (1f - p) to p
    } else {
        lerp(1f, FallbackPressedLensRetention, p) to p
    }
}

/**
 * 悬浮导航栏玻璃采样源标准插槽：统一由设计系统根据当前表面引擎是否启用透光模糊创建 [LayerBackdrop]，
 * 业务页面（如 `HomeScreen`）只声明页面底色即可消费，无需查询具体材质基底属性。
 */
@Composable
fun rememberNavGlassBackdrop(
    pageBg: Color,
    enabled: Boolean = true,
): LayerBackdrop? {
    if (!enabled || !LocalSurfaceEngine.current.navUsesGlass) return null
    return rememberLayerBackdrop {
        drawRect(pageBg)
        drawContent()
    }
}

// 悬浮导航栏 / 分段轨道液态玻璃底座：
// 玻璃本体色调取自 scheme.surfaceBright（保留深浅主题底色），镜面高光与激活透镜光泽走 liquidGlassHighlightColor(isDark) 纯白高光，
// 避免深色 OLED 主题（surfaceBright = #1C1C1E）导致高光发暗发灰；API < 31 自动退化为高可读雾面遮罩；
// samplingLayer = true 用于隐藏的 Layer 2 门板采样层（去外阴影，静止期无多余描边，按住时同步淡入折射与高光）
@Composable
fun Modifier.liquidGlassNavBar(
    backdrop: Backdrop? = null,
    blurRadius: Dp = DefaultGlassBlur,
    refractionHeight: Dp = DefaultRefractionHeight,
    refractionAmount: Dp = DefaultRefractionAmount,
    pressProgress: () -> Float = { 0f },
    samplingLayer: Boolean = false,
): Modifier {
    val engine = LocalSurfaceEngine.current
    val isDark = LocalDarkMode.current
    val supportsBlur = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val chromaticLens = engine.navUsesChromaticLens
    val supportsLens = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && chromaticLens
    val scheme = MaterialTheme.colorScheme
    val fallbackBg = engine.pageCanvasColor(scheme.surfaceContainerLow)
    val resolvedBackdrop = backdrop ?: rememberCanvasBackdrop { drawRect(fallbackBg) }
    val surfaceTint = scheme.surfaceBright.copy(alpha = glassNavTintAlpha(isDark, supportsBlur))
    val brightnessBoost = if (isDark) DarkGlassBrightnessBoost else LightGlassBrightnessBoost
    val highlightStyle = HighlightStyle.Default(
        color = liquidGlassHighlightColor(isDark),
    )
    val pillShape = LocalMioStyleKit.current.tokens.shapes.pill
    val barShadow = Shadow(
        radius = NavBarShadowRadius,
        offset = DpOffset(0.dp, NavBarShadowOffsetY),
        color = scheme.scrim.copy(alpha = if (isDark) DarkBarShadowAlpha else LightBarShadowAlpha),
    )
    return drawBackdrop(
        backdrop = resolvedBackdrop,
        shape = { pillShape },
        effects = {
            if (supportsBlur) {
                vibrancy()
                colorControls(brightness = brightnessBoost)
                blur(blurRadius.toPx())
            }
            if (supportsLens) {
                val factor = if (samplingLayer) pressProgress() else 1f
                val minDim = size.minDimension
                if (minDim > 1f && factor > 0.001f) {
                    val maxH = minDim * 0.45f
                    lens(
                        refractionHeight = (refractionHeight.toPx() * factor).coerceAtMost(maxH),
                        refractionAmount = refractionAmount.toPx() * factor,
                    )
                }
            }
        },
        highlight = {
            Highlight(alpha = if (samplingLayer) pressProgress() else 1f, style = highlightStyle)
        },
        shadow = if (samplingLayer) null else ({ barShadow }),
        layerBlock = if (samplingLayer || !chromaticLens) null else {
            {
                val p = pressProgress()
                if (p > 0f) {
                    val scale = lerp(1f, 1f + PressExpandDelta.toPx() / size.width.coerceAtLeast(1f), p)
                    scaleX = scale
                    scaleY = scale
                }
            }
        },
        onDrawSurface = { drawRect(surfaceTint) },
    )
}

// 交互式液态水滴透镜（静止底色与阴影走主题槽位，高光与按压光学亮斑走纯白光学高光）：
// 静止期浅色走 secondaryContainer 柔和同色系胶囊（不叠黑发灰）、深色走 onSurface 低透柔光；
// 镜面高光与激活态亮斑显式走 liquidGlassHighlightColor(isDark)（纯白 alpha），避免深色 OLED 发灰；
// API 33+ 按住/拖动期爆发色散折射；API < 33 保持胶囊可见 + 高光微亮，避免滑动指示器消失
@Composable
fun Modifier.liquidGlassInteractiveLens(
    backdrop: Backdrop,
    pressProgress: () -> Float,
    scaleXProvider: () -> Float,
    scaleYProvider: () -> Float,
): Modifier {
    val engine = LocalSurfaceEngine.current
    val isDark = LocalDarkMode.current
    val supportsLens = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && engine.usesChromaticNavLens
    val scheme = MaterialTheme.colorScheme
    val restFill = if (isDark) {
        scheme.onSurface.copy(alpha = DarkRestLensAlpha)
    } else {
        scheme.secondaryContainer.copy(alpha = LightRestLensAlpha)
    }
    val activeTint = liquidGlassHighlightColor(isDark).copy(
        alpha = if (supportsLens) ActiveLensTintAlpha else FallbackActiveLensTintAlpha,
    )
    val highlightStyle = HighlightStyle.Default(
        color = liquidGlassHighlightColor(isDark),
    )
    val pillShape = LocalMioStyleKit.current.tokens.shapes.pill
    val lensShadowColor = scheme.scrim.copy(alpha = if (isDark) DarkLensShadowAlpha else LightLensShadowAlpha)
    val innerShadowColor = scheme.scrim.copy(alpha = if (isDark) DarkLensInnerShadowAlpha else LightLensInnerShadowAlpha)
    return drawBackdrop(
        backdrop = backdrop,
        shape = { pillShape },
        effects = {
            if (supportsLens) {
                val p = pressProgress()
                val minDim = size.minDimension
                if (minDim > 1f && p > 0.001f) {
                    val maxH = minDim * 0.45f
                    lens(
                        refractionHeight = (LensRefractionHeight.toPx() * p).coerceAtMost(maxH),
                        refractionAmount = LensRefractionAmount.toPx() * p,
                        chromaticAberration = true,
                    )
                }
            }
        },
        highlight = { Highlight(alpha = pressProgress(), style = highlightStyle) },
        shadow = { Shadow(color = lensShadowColor, alpha = pressProgress()) },
        innerShadow = {
            val p = pressProgress()
            InnerShadow(radius = LensInnerShadowRadius * p, color = innerShadowColor, alpha = p)
        },
        layerBlock = {
            scaleX = scaleXProvider()
            scaleY = scaleYProvider()
        },
        onDrawSurface = {
            val (restAlpha, activeAlpha) = glassLensSurfaceAlphas(pressProgress(), supportsLens)
            drawRect(restFill, alpha = restAlpha)
            drawRect(activeTint, alpha = activeAlpha)
        },
    )
}

// 手指落点径向亮斑（使用 liquidGlassTouchGlowColor 纯白光学高光，纯 Compose 硬件加速全版本可用）
@Composable
fun Modifier.liquidGlassTouchGlow(
    pressProgress: () -> Float,
    touchPosition: () -> Offset,
): Modifier {
    val isDark = LocalDarkMode.current
    val glowColor = liquidGlassTouchGlowColor(isDark)
    val ambientAlpha = if (isDark) DarkGlowAmbientAlpha else LightGlowAmbientAlpha
    val spotAlpha = if (isDark) DarkGlowSpotAlpha else LightGlowSpotAlpha
    return drawWithContent {
        val p = pressProgress()
        if (p > 0.005f) {
            drawRect(glowColor.copy(alpha = ambientAlpha * p), blendMode = BlendMode.Plus)
            val pos = touchPosition()
            val center = Offset(pos.x.coerceIn(0f, size.width), pos.y.coerceIn(0f, size.height))
            val radius = (size.minDimension * GlowRadiusFactor).coerceAtLeast(1f)
            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(glowColor.copy(alpha = spotAlpha * p), Color.Transparent),
                    center = center,
                    radius = radius,
                ),
                blendMode = BlendMode.Plus,
            )
        }
        drawContent()
    }
}
