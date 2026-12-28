package com.mine.mio.core.designsystem.icon.imagevector

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import com.mine.mio.core.designsystem.theme.Dimens

// 工具·网页抓取（网页框 + 向下提取箭头，24×24 线性风格）
internal val Ic_Tool_WebGrab: ImageVector by lazy {
    ImageVector.Builder(
        name = "Ic_Tool_WebGrab",
        defaultWidth = Dimens.iconMedium,
        defaultHeight = Dimens.iconMedium,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.8f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            // 网页顶栏与外框
            moveTo(5f, 4f)
            horizontalLineTo(19f)
            curveToRelative(1.1f, 0f, 2f, 0.9f, 2f, 2f)
            verticalLineTo(18f)
            curveToRelative(0f, 1.1f, -0.9f, 2f, -2f, 2f)
            horizontalLineTo(5f)
            curveToRelative(-1.1f, 0f, -2f, -0.9f, -2f, -2f)
            verticalLineTo(6f)
            curveToRelative(0f, -1.1f, 0.9f, -2f, 2f, -2f)
            close()
            moveTo(3f, 8.5f)
            horizontalLineTo(21f)
            // 提取箭头
            moveTo(12f, 11.5f)
            verticalLineTo(16.5f)
            moveTo(9.5f, 14f)
            lineTo(12f, 16.5f)
            lineTo(14.5f, 14f)
        }
    }.build()
}
