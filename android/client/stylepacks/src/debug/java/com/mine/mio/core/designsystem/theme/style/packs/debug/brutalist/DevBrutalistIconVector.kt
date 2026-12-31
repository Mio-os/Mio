package com.mine.mio.core.designsystem.theme.style.packs.debug.brutalist

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

private val DevBrutalistIconSize = 24.dp
private const val DevBrutalistViewportSize = 24f
private const val DevBrutalistStrokeWidth = 2.4f
private const val DevBrutalistStrokeMiter = 4f

/**
 * 构建 24dp 新粗野主义工业硬角粗描边矢量图标（2.4dp Square Cap / Miter Join，零默认回落）。
 */
internal fun devBrutalistStrokeVector(
    name: String,
    strokePath: String,
    fillPath: String? = null,
): ImageVector = ImageVector.Builder(
    name = "DevBrutalist.$name",
    defaultWidth = DevBrutalistIconSize,
    defaultHeight = DevBrutalistIconSize,
    viewportWidth = DevBrutalistViewportSize,
    viewportHeight = DevBrutalistViewportSize,
).apply {
    addPath(
        pathData = addPathNodes(strokePath),
        pathFillType = PathFillType.NonZero,
        fill = null,
        stroke = SolidColor(Color.Black),
        strokeLineWidth = DevBrutalistStrokeWidth,
        strokeLineCap = StrokeCap.Square,
        strokeLineJoin = StrokeJoin.Miter,
        strokeLineMiter = DevBrutalistStrokeMiter,
    )
    if (fillPath != null) {
        addPath(
            pathData = addPathNodes(fillPath),
            pathFillType = PathFillType.NonZero,
            fill = SolidColor(Color.Black),
        )
    }
}.build()
