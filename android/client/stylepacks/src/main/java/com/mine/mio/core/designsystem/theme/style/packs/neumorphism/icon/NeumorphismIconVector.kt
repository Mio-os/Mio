package com.mine.mio.core.designsystem.theme.style.packs.neumorphism.icon

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

private val NeumorphismIconSize = 24.dp
private const val NeumorphismViewportSize = 24f
private const val NeumorphismStrokeWidth = 2.0f

/**
 * 构建 24dp 纯新拟态柔厚浮雕线条矢量图标（2.0dp 圆端描边、柔和圆角转折，零外部库与默认包回落）。
 */
internal fun neumorphismStrokeVector(
    name: String,
    pathData: String,
): ImageVector = ImageVector.Builder(
    name = "Neumorphism.$name",
    defaultWidth = NeumorphismIconSize,
    defaultHeight = NeumorphismIconSize,
    viewportWidth = NeumorphismViewportSize,
    viewportHeight = NeumorphismViewportSize,
).apply {
    addPath(
        pathData = addPathNodes(pathData),
        stroke = SolidColor(Color.Black),
        strokeLineWidth = NeumorphismStrokeWidth,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round,
    )
}.build()
