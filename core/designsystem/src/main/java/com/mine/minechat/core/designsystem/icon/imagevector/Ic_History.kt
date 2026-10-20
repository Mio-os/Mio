package com.mine.minechat.core.designsystem.icon.imagevector

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import com.mine.minechat.core.designsystem.theme.Dimens

// 历史记录（表盘 + 逆时针箭头）：描边风格，Material Symbols history
internal val Ic_History: ImageVector by lazy {
    ImageVector.Builder(
        name = "Ic_History",
        defaultWidth = Dimens.iconMedium,
        defaultHeight = Dimens.iconMedium,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 2f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(3.05f, 11f)
            reflectiveCurveTo(4.75f, 4.2f, 12f, 4.2f)
            curveTo(16.72f, 4.2f, 20.55f, 8.03f, 20.55f, 12.75f)
            reflectiveCurveTo(16.72f, 21.3f, 12f, 21.3f)
            curveTo(9.5f, 21.3f, 7.26f, 20.15f, 5.78f, 18.33f)
            moveTo(3.05f, 11f)
            lineTo(3.05f, 6.6f)
            moveTo(3.05f, 11f)
            lineTo(7.45f, 11f)
            moveTo(12f, 8.1f)
            verticalLineTo(12.75f)
            lineTo(15.3f, 14.63f)
        }
    }.build()
}
