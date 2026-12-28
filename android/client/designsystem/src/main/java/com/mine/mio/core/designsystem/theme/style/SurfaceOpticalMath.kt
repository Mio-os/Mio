package com.mine.mio.core.designsystem.theme.style

import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import kotlin.math.min

// 通用纯光学算子与超椭圆形状（零具体风格包色表，各风格专属派生色表保存在各自 packs/* 目录）：
// - perceptualLuma：sRGB 感知亮度（0..1，与 Desktop srgbPerceptualLuma 严格同公式）；
// - mixSrgb / clampPerceptualLuma：sRGB 空间线性混色与感知亮度钳位；
// - ContinuousRoundedCornerShape：G2 连续曲率超椭圆圆角（Squircle）。

private val DownwardClampAnchor = Color(0xFF181A1F)
private val UpwardClampAnchor = Color(0xFFF2F4F7)
private const val SquircleReachFactor = 1.15f
private const val SquircleHandleFactor = 0.34f

/** 感知亮度（0..1，与 Desktop `srgbPerceptualLuma` 严格同公式）。 */
fun perceptualLuma(color: Color): Float =
    0.2126f * color.red + 0.7152f * color.green + 0.0722f * color.blue

// 显式在 sRGB 空间线性混色（与 Desktop `mixRgb` 严格 1:1 对齐）
internal fun mixSrgb(a: Color, b: Color, ratio: Float): Color {
    val t = ratio.coerceIn(0f, 1f)
    return Color(
        red = (a.red + (b.red - a.red) * t).coerceIn(0f, 1f),
        green = (a.green + (b.green - a.green) * t).coerceIn(0f, 1f),
        blue = (a.blue + (b.blue - a.blue) * t).coerceIn(0f, 1f),
        alpha = (a.alpha + (b.alpha - a.alpha) * t).coerceIn(0f, 1f),
    )
}

internal fun clampPerceptualLuma(color: Color, minLuma: Float, maxLuma: Float): Color {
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
