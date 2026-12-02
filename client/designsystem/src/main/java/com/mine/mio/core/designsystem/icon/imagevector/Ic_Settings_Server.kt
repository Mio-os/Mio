package com.mine.mio.core.designsystem.icon.imagevector

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import com.mine.mio.core.designsystem.theme.Dimens

// 设置·服务器节点图标：双层服务器机架（24×24 栅格，bbox 3..21 × 4..20，描边 2f，与 Settings 系列等重）
internal val Ic_Settings_Server: ImageVector by lazy {
    ImageVector.Builder(
        name = "Ic_Settings_Server",
        defaultWidth = Dimens.iconMedium,
        defaultHeight = Dimens.iconMedium,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 2f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            // 上层机箱 (3, 4) .. (21, 10.5)
            moveTo(5f, 4f)
            horizontalLineTo(19f)
            quadTo(21f, 4f, 21f, 6f)
            verticalLineTo(8.5f)
            quadTo(21f, 10.5f, 19f, 10.5f)
            horizontalLineTo(5f)
            quadTo(3f, 10.5f, 3f, 8.5f)
            verticalLineTo(6f)
            quadTo(3f, 4f, 5f, 4f)
            close()

            // 下层机箱 (3, 13.5) .. (21, 20)
            moveTo(5f, 13.5f)
            horizontalLineTo(19f)
            quadTo(21f, 13.5f, 21f, 15.5f)
            verticalLineTo(18f)
            quadTo(21f, 20f, 19f, 20f)
            horizontalLineTo(5f)
            quadTo(3f, 20f, 3f, 18f)
            verticalLineTo(15.5f)
            quadTo(3f, 13.5f, 5f, 13.5f)
            close()

            // 左侧状态灯点与右侧条纹
            moveTo(7f, 7.25f)
            horizontalLineTo(7.01f)
            moveTo(13.5f, 7.25f)
            horizontalLineTo(17f)

            moveTo(7f, 16.75f)
            horizontalLineTo(7.01f)
            moveTo(13.5f, 16.75f)
            horizontalLineTo(17f)
        }
    }.build()
}
