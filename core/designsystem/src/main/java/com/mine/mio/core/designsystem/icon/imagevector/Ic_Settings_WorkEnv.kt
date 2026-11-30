package com.mine.mio.core.designsystem.icon.imagevector

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import com.mine.mio.core.designsystem.theme.Dimens

// 设置·工作环境（容器立方体，24×24 线性风格，替代原椭圆点阵图标）
internal val Ic_Settings_WorkEnv: ImageVector by lazy {
    ImageVector.Builder(
        name = "Ic_Settings_WorkEnv",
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
            // 六边形外轮廓
            moveTo(12f, 3f)
            lineTo(20f, 7.5f)
            verticalLineTo(16.5f)
            lineTo(12f, 21f)
            lineTo(4f, 16.5f)
            verticalLineTo(7.5f)
            close()
            // 内部三棱线
            moveTo(4f, 7.5f)
            lineTo(12f, 12f)
            lineTo(20f, 7.5f)
            moveTo(12f, 12f)
            verticalLineTo(21f)
        }
    }.build()
}
