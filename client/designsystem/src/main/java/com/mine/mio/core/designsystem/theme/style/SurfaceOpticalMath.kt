package com.mine.mio.core.designsystem.theme.style

import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.min

// 双新风格共用纯光学算子与超椭圆形状（与 Desktop `surfaceLighting.ts` 1:1 算法同构，零 Context 依赖）：
// - Monolith：由当前主题色板派生唯一哑光母板底色（浅 L∈[0.88,0.925] 禁纯白、深 L∈[0.155,0.22] 禁纯黑）、
//   同色相双影、135° 斜面微描边与 2dp 物理蚀刻双线；
// - LiquidGlass：无色光学水晶控制层 + 高对比内容阅读层（深色真 OLED #000000 画布）。

private val DownwardClampAnchor = Color(0xFF181A1F)
private val UpwardClampAnchor = Color(0xFFF2F4F7)
private val MonolithDarkTintAnchor = Color(0xFF181A20)
private val MonolithRimDarkAnchor = Color(0xFF14161C)
private val IosLightCanvasAnchor = Color(0xFFF2F2F7)
private val IosDarkSheetAnchor = Color(0xFF1C1C1E)
private val IosLightCodeBg = Color(0xFFF4F4F8)
private val IosDarkCodeBg = Color(0xFF121214)
private val IosDarkGlassBase = Color(0xFF26262A)
private val IosLightSeparator = Color(0x263C3C43)
private val IosDarkSeparator = Color(0x7A545458)

private const val LightLumaMin = 0.88f
private const val LightLumaMax = 0.925f
private const val DarkLumaMin = 0.155f
private const val DarkLumaMax = 0.22f
private const val SquircleReachFactor = 1.15f
private const val SquircleHandleFactor = 0.34f

@Immutable
data class MonolithColors(
    val base: Color,
    val baseLuma: Float,
    val lightShadow: Color,
    val darkShadow: Color,
    val rimLight: Color,
    val rimDark: Color,
    val etchDark: Color,
    val etchLight: Color,
)

@Immutable
data class LiquidGlassColors(
    val canvas: Color,
    val sheet: Color,
    val separator: Color,
    val codeBg: Color,
    val glassBg: Color,
    val glassBorder: Color,
    val rimTop: Color,
    val rimBottom: Color,
    val shadowIslandPrimary: Color,
    val shadowIslandSecondary: Color,
    val shadowCard: Color,
)

/** 感知亮度（0..1，与 Desktop `srgbPerceptualLuma` 严格同公式）。 */
fun perceptualLuma(color: Color): Float =
    0.2126f * color.red + 0.7152f * color.green + 0.0722f * color.blue

// 显式在 sRGB 空间线性混色（与 Desktop `mixRgb` 严格 1:1 对齐；规避 Compose `lerp(Color)` 走 Oklab 非线性插值导致明度钳位偏差）
private fun mixSrgb(a: Color, b: Color, ratio: Float): Color {
    val t = ratio.coerceIn(0f, 1f)
    return Color(
        red = (a.red + (b.red - a.red) * t).coerceIn(0f, 1f),
        green = (a.green + (b.green - a.green) * t).coerceIn(0f, 1f),
        blue = (a.blue + (b.blue - a.blue) * t).coerceIn(0f, 1f),
        alpha = (a.alpha + (b.alpha - a.alpha) * t).coerceIn(0f, 1f),
    )
}

private fun clampPerceptualLuma(color: Color, minLuma: Float, maxLuma: Float): Color {
    val cur = perceptualLuma(color)
    if (cur in minLuma..maxLuma) return color
    return if (cur > maxLuma) {
        val anchorLuma = perceptualLuma(DownwardClampAnchor)
        val t = ((cur - maxLuma) / (cur - anchorLuma).coerceAtLeast(0.001f)).coerceIn(0f, 1f)
        mixSrgb(color, DownwardClampAnchor, t)
    } else {
        val anchorLuma = perceptualLuma(UpwardClampAnchor)
        val t = ((minLuma - cur) / (anchorLuma - cur).coerceAtLeast(0.001f)).coerceIn(0f, 1f)
        mixSrgb(color, UpwardClampAnchor, t)
    }
}

/**
 * 纯新拟态母板色学派生器：任意主题/动态取色均钳位至安全浮雕明度区间，零纯白/纯黑失真。
 */
fun deriveMonolithColors(
    surfaceHigh: Color,
    surfaceContainer: Color,
    isDark: Boolean,
): MonolithColors {
    val rawBase = if (isDark) surfaceHigh else mixSrgb(surfaceHigh, surfaceContainer, 0.35f)
    val base = if (isDark) {
        clampPerceptualLuma(rawBase, DarkLumaMin, DarkLumaMax)
    } else {
        clampPerceptualLuma(rawBase, LightLumaMin, LightLumaMax)
    }
    val luma = perceptualLuma(base)
    if (isDark) {
        val lightTint = mixSrgb(base, Color.White, 0.24f)
        val darkTint = mixSrgb(base, Color.Black, 0.78f)
        return MonolithColors(
            base = base,
            baseLuma = luma,
            lightShadow = lightTint.copy(alpha = 0.30f),
            darkShadow = darkTint.copy(alpha = 0.78f),
            rimLight = Color.White.copy(alpha = 0.085f),
            rimDark = Color.Black.copy(alpha = 0.38f),
            etchDark = Color.Black.copy(alpha = 0.48f),
            etchLight = Color.White.copy(alpha = 0.065f),
        )
    }
    val darkShadowBase = mixSrgb(base, MonolithDarkTintAnchor, 0.32f)
    val rimDarkBase = mixSrgb(base, MonolithRimDarkAnchor, 0.34f)
    val etchDarkBase = mixSrgb(base, MonolithRimDarkAnchor, 0.36f)
    return MonolithColors(
        base = base,
        baseLuma = luma,
        lightShadow = Color.White.copy(alpha = 0.84f),
        darkShadow = darkShadowBase.copy(alpha = 0.54f),
        rimLight = Color.White.copy(alpha = 0.64f),
        rimDark = rimDarkBase.copy(alpha = 0.22f),
        etchDark = etchDarkBase.copy(alpha = 0.38f),
        etchLight = Color.White.copy(alpha = 0.78f),
    )
}

/**
 * 液态玻璃色学派生器：无色清透光学水晶控制层 + 高对比内容卡（暗色 OLED #000000 画布）。
 */
fun deriveLiquidGlassColors(
    surfaceContainer: Color,
    isDark: Boolean,
): LiquidGlassColors {
    if (isDark) {
        return LiquidGlassColors(
            canvas = Color.Black,
            sheet = mixSrgb(IosDarkSheetAnchor, surfaceContainer, 0.16f),
            separator = IosDarkSeparator,
            codeBg = IosDarkCodeBg,
            glassBg = IosDarkGlassBase.copy(alpha = 0.68f),
            glassBorder = Color.White.copy(alpha = 0.11f),
            rimTop = Color.White.copy(alpha = 0.18f),
            rimBottom = Color.White.copy(alpha = 0.06f),
            shadowIslandPrimary = Color(0x85000000L),
            shadowIslandSecondary = Color(0x57000000L),
            shadowCard = Color(0x47000000L),
        )
    }
    return LiquidGlassColors(
        canvas = mixSrgb(IosLightCanvasAnchor, surfaceContainer, 0.22f),
        sheet = Color.White,
        separator = IosLightSeparator,
        codeBg = IosLightCodeBg,
        glassBg = Color.White.copy(alpha = 0.68f),
        glassBorder = Color.Black.copy(alpha = 0.065f),
        rimTop = Color.White.copy(alpha = 0.92f),
        rimBottom = Color.White.copy(alpha = 0.44f),
        shadowIslandPrimary = Color(0x14000000L),
        shadowIslandSecondary = Color(0x0D000000L),
        shadowCard = Color(0x0A000000L),
    )
}

/**
 * 轻量级 G2 连续曲率超椭圆圆角（Apple Squircle 近似，继承 [CornerBasedShape] 以原生直通 Material3 `Shapes` 与四角几何断言）。
 * 全部半径严格钳位在 `min(w, h) / 2` 内，绝不产生自交路径。
 */
@Immutable
class ContinuousRoundedCornerShape(
    topStart: CornerSize,
    topEnd: CornerSize,
    bottomEnd: CornerSize,
    bottomStart: CornerSize,
) : CornerBasedShape(
    topStart = topStart,
    topEnd = topEnd,
    bottomEnd = bottomEnd,
    bottomStart = bottomStart,
) {
    constructor(
        topStart: Dp,
        topEnd: Dp,
        bottomEnd: Dp,
        bottomStart: Dp,
    ) : this(
        topStart = CornerSize(topStart),
        topEnd = CornerSize(topEnd),
        bottomEnd = CornerSize(bottomEnd),
        bottomStart = CornerSize(bottomStart),
    )

    constructor(all: Dp) : this(
        topStart = CornerSize(all),
        topEnd = CornerSize(all),
        bottomEnd = CornerSize(all),
        bottomStart = CornerSize(all),
    )

    override fun createOutline(
        size: Size,
        topStart: Float,
        topEnd: Float,
        bottomEnd: Float,
        bottomStart: Float,
        layoutDirection: LayoutDirection,
    ): Outline {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return Outline.Rectangle(Rect.Zero)
        val isRtl = layoutDirection == LayoutDirection.Rtl
        val maxR = min(w, h) / 2f
        val tl = (if (isRtl) topEnd else topStart).coerceIn(0f, maxR)
        val tr = (if (isRtl) topStart else topEnd).coerceIn(0f, maxR)
        val br = (if (isRtl) bottomStart else bottomEnd).coerceIn(0f, maxR)
        val bl = (if (isRtl) bottomEnd else bottomStart).coerceIn(0f, maxR)
        if (tl + tr + br + bl <= 0f) {
            return Outline.Rectangle(Rect(0f, 0f, w, h))
        }
        val tlReach = min(tl * SquircleReachFactor, maxR)
        val trReach = min(tr * SquircleReachFactor, maxR)
        val brReach = min(br * SquircleReachFactor, maxR)
        val blReach = min(bl * SquircleReachFactor, maxR)

        val path = Path().apply {
            moveTo(tlReach, 0f)
            lineTo(w - trReach, 0f)
            if (tr > 0f) {
                val c = tr * SquircleHandleFactor
                cubicTo(w - c, 0f, w, c, w, trReach)
            }
            lineTo(w, h - brReach)
            if (br > 0f) {
                val c = br * SquircleHandleFactor
                cubicTo(w, h - c, w - c, h, w - brReach, h)
            }
            lineTo(blReach, h)
            if (bl > 0f) {
                val c = bl * SquircleHandleFactor
                cubicTo(c, h, 0f, h - c, 0f, h - blReach)
            }
            lineTo(0f, tlReach)
            if (tl > 0f) {
                val c = tl * SquircleHandleFactor
                cubicTo(0f, c, c, 0f, tlReach, 0f)
            }
            close()
        }
        return Outline.Generic(path)
    }

    override fun copy(
        topStart: CornerSize,
        topEnd: CornerSize,
        bottomEnd: CornerSize,
        bottomStart: CornerSize,
    ): ContinuousRoundedCornerShape = ContinuousRoundedCornerShape(
        topStart = topStart,
        topEnd = topEnd,
        bottomEnd = bottomEnd,
        bottomStart = bottomStart,
    )

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ContinuousRoundedCornerShape) return false
        return topStart == other.topStart &&
            topEnd == other.topEnd &&
            bottomEnd == other.bottomEnd &&
            bottomStart == other.bottomStart
    }

    override fun hashCode(): Int {
        var result = topStart.hashCode()
        result = 31 * result + topEnd.hashCode()
        result = 31 * result + bottomEnd.hashCode()
        result = 31 * result + bottomStart.hashCode()
        return result
    }

    override fun toString(): String =
        "ContinuousRoundedCornerShape(topStart=$topStart, topEnd=$topEnd, bottomEnd=$bottomEnd, bottomStart=$bottomStart)"
}
