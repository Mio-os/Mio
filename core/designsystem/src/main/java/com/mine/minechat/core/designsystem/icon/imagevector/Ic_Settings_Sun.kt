package com.mine.minechat.core.designsystem.icon.imagevector

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import com.mine.minechat.core.designsystem.theme.Dimens

// 颜色模式·太阳（浅色模式显示）：内圆 + 八道光芒点，描边风格（HugeIcons Sun01）
internal val Ic_Settings_Sun: ImageVector by lazy {
    ImageVector.Builder(
        name = "Ic_Settings_Sun",
        defaultWidth = Dimens.iconMedium,
        defaultHeight = Dimens.iconMedium,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        // 内圆
        path(
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 2f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(17f, 12f)
            curveTo(17f, 14.7614f, 14.7614f, 17f, 12f, 17f)
            curveTo(9.23858f, 17f, 7f, 14.7614f, 7f, 12f)
            curveTo(7f, 9.23858f, 9.23858f, 7f, 12f, 7f)
            curveTo(14.7614f, 7f, 17f, 9.23858f, 17f, 12f)
        }
        // 八道光芒点（12/3/6/9 点 + 四个对角）
        path(
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 2f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(11.9955f, 3f)
            horizontalLineTo(12.0045f)
            moveTo(11.9961f, 21f)
            horizontalLineTo(12.0051f)
            moveTo(18.3588f, 5.63599f)
            horizontalLineTo(18.3678f)
            moveTo(5.63409f, 18.364f)
            horizontalLineTo(5.64307f)
            moveTo(5.63409f, 5.63647f)
            horizontalLineTo(5.64307f)
            moveTo(18.3582f, 18.3645f)
            horizontalLineTo(18.3672f)
            moveTo(20.991f, 12.0006f)
            horizontalLineTo(21f)
            moveTo(3f, 12.0006f)
            horizontalLineTo(3.00898f)
        }
    }.build()
}