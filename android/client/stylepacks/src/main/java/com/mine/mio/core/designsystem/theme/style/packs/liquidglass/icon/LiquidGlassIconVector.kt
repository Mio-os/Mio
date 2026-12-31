package com.mine.mio.core.designsystem.theme.style.packs.liquidglass.icon

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

private val LiquidGlassIconSize = 24.dp
private const val LiquidGlassViewportSize = 24f
private const val LiquidGlassStrokeWidth = 1.6f

internal data class LiquidGlassGlyph(
    val strokePath: String,
    val fillPath: String? = null,
)

/**
 * 构建 24dp 液态玻璃精密光学细线矢量图标（1.6dp SF 风格圆润端点描边 + 可选光学圆点，零默认包回落）。
 */
internal fun liquidGlassOpticalVector(
    name: String,
    glyph: LiquidGlassGlyph,
): ImageVector = ImageVector.Builder(
    name = "LiquidGlass.$name",
    defaultWidth = LiquidGlassIconSize,
    defaultHeight = LiquidGlassIconSize,
    viewportWidth = LiquidGlassViewportSize,
    viewportHeight = LiquidGlassViewportSize,
).apply {
    addPath(
        pathData = addPathNodes(glyph.strokePath),
        pathFillType = PathFillType.NonZero,
        fill = null,
        stroke = SolidColor(Color.Black),
        strokeLineWidth = LiquidGlassStrokeWidth,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round,
    )
    if (glyph.fillPath != null) {
        addPath(
            pathData = addPathNodes(glyph.fillPath),
            pathFillType = PathFillType.NonZero,
            fill = SolidColor(Color.Black),
        )
    }
}.build()
