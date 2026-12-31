package com.mine.mio.core.designsystem.theme.style.packs.m3e.icon

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

private val M3eIconSize = 24.dp
private const val M3eViewportSize = 24f

/**
 * 构建 24dp Material Symbols Rounded 单色矢量图标（无外部图标库依赖、零默认包回落）。
 */
internal fun m3eSymbolVector(
    name: String,
    pathData: String,
    fillType: PathFillType = PathFillType.NonZero,
): ImageVector = ImageVector.Builder(
    name = "M3e.$name",
    defaultWidth = M3eIconSize,
    defaultHeight = M3eIconSize,
    viewportWidth = M3eViewportSize,
    viewportHeight = M3eViewportSize,
).apply {
    addPath(
        pathData = addPathNodes(pathData),
        pathFillType = fillType,
        fill = SolidColor(Color.Black),
    )
}.build()
