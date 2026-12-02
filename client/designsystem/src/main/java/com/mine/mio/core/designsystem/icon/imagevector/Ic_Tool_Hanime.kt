package com.mine.mio.core.designsystem.icon.imagevector

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import com.mine.mio.core.designsystem.theme.Dimens

// 工具·Hanime1（胶片双格 + 播放三角，24×24 线性风格）
internal val Ic_Tool_Hanime: ImageVector by lazy {
    ImageVector.Builder(
        name = "Ic_Tool_Hanime",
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
            // 胶片框
            moveTo(4f, 5.5f)
            horizontalLineTo(20f)
            curveToRelative(0.8f, 0f, 1.5f, 0.7f, 1.5f, 1.5f)
            verticalLineTo(17f)
            curveToRelative(0f, 0.8f, -0.7f, 1.5f, -1.5f, 1.5f)
            horizontalLineTo(4f)
            curveToRelative(-0.8f, 0f, -1.5f, -0.7f, -1.5f, -1.5f)
            verticalLineTo(7f)
            curveToRelative(0f, -0.8f, 0.7f, -1.5f, 1.5f, -1.5f)
            close()
            // 两侧胶片孔线
            moveTo(6.5f, 5.5f)
            verticalLineTo(18.5f)
            moveTo(17.5f, 5.5f)
            verticalLineTo(18.5f)
            // 中心播放
            moveTo(10.5f, 9.5f)
            lineTo(14.5f, 12f)
            lineTo(10.5f, 14.5f)
            close()
        }
    }.build()
}
