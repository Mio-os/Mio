package com.mine.mio.core.designsystem.theme.style.packs.debug.eink

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

private val DevEinkIconSize = 24.dp
private const val DevEinkViewportSize = 24f
private const val DevEinkStrokeWidth = 1.35f
private const val DevEinkStrokeMiter = 4f

/**
 * 构建 24dp 电子墨水锐利钢笔细线矢量图标（1.35dp Butt Cap / Miter Join，低墨量高清晰电子纸几何，零默认回落）。
 */
internal fun devEinkStrokeVector(
    name: String,
    strokePath: String,
    fillPath: String? = null,
): ImageVector = ImageVector.Builder(
    name = "DevEink.$name",
    defaultWidth = DevEinkIconSize,
    defaultHeight = DevEinkIconSize,
    viewportWidth = DevEinkViewportSize,
    viewportHeight = DevEinkViewportSize,
).apply {
    addPath(
        pathData = addPathNodes(strokePath),
        pathFillType = PathFillType.NonZero,
        fill = null,
        stroke = SolidColor(Color.Black),
        strokeLineWidth = DevEinkStrokeWidth,
        strokeLineCap = StrokeCap.Butt,
        strokeLineJoin = StrokeJoin.Miter,
        strokeLineMiter = DevEinkStrokeMiter,
    )
    if (fillPath != null) {
        addPath(
            pathData = addPathNodes(fillPath),
            pathFillType = PathFillType.NonZero,
            fill = SolidColor(Color.Black),
        )
    }
}.build()
