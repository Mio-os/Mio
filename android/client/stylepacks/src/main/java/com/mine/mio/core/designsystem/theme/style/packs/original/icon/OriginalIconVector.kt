package com.mine.mio.core.designsystem.theme.style.packs.original.icon

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

private val OriginalIconSize = 24.dp
private const val OriginalViewportSize = 24f
private const val OriginalStrokeWidth = 1.8f

/**
 * 构建 24dp Mio 原风人文圆端柔线矢量图标（1.8dp 圆角帽/圆润转角描边，可选辅助实心点，零默认包回落）。
 */
internal fun originalStrokeVector(
    name: String,
    strokePath: String,
    fillPath: String? = null,
): ImageVector = ImageVector.Builder(
    name = "Original.$name",
    defaultWidth = OriginalIconSize,
    defaultHeight = OriginalIconSize,
    viewportWidth = OriginalViewportSize,
    viewportHeight = OriginalViewportSize,
).apply {
    addPath(
        pathData = addPathNodes(strokePath),
        pathFillType = PathFillType.NonZero,
        fill = null,
        stroke = SolidColor(Color.Black),
        strokeLineWidth = OriginalStrokeWidth,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round,
    )
    if (fillPath != null) {
        addPath(
            pathData = addPathNodes(fillPath),
            pathFillType = PathFillType.NonZero,
            fill = SolidColor(Color.Black),
        )
    }
}.build()
