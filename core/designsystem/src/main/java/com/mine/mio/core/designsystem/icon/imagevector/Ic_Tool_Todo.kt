package com.mine.mio.core.designsystem.icon.imagevector

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import com.mine.mio.core.designsystem.theme.Dimens

// 工具·待办清单（勾选 + 条目线，24×24 线性风格）
internal val Ic_Tool_Todo: ImageVector by lazy {
    ImageVector.Builder(
        name = "Ic_Tool_Todo",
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
            // 勾 1 + 横线 1
            moveTo(4f, 7.5f)
            lineTo(5.8f, 9.3f)
            lineTo(9f, 5.8f)
            moveTo(11.5f, 7.5f)
            horizontalLineTo(20f)
            // 勾 2 + 横线 2
            moveTo(4f, 13.5f)
            lineTo(5.8f, 15.3f)
            lineTo(9f, 11.8f)
            moveTo(11.5f, 13.5f)
            horizontalLineTo(20f)
            // 底部条目
            moveTo(4.5f, 19f)
            horizontalLineTo(7.5f)
            moveTo(11.5f, 19f)
            horizontalLineTo(17f)
        }
    }.build()
}
