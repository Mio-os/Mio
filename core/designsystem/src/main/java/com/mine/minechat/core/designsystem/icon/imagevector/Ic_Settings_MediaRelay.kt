package com.mine.minechat.core.designsystem.icon.imagevector

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import com.mine.minechat.core.designsystem.theme.Dimens

internal val Ic_Settings_MediaRelay: ImageVector by lazy {
    ImageVector.Builder(
        name = "Ic_Settings_MediaRelay",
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
            moveTo(16f, 5f)
            horizontalLineTo(5f)
            quadTo(3f, 5f, 3f, 7f)
            verticalLineTo(17f)
            quadTo(3f, 19f, 5f, 19f)
            horizontalLineTo(15f)
            quadTo(17f, 19f, 17f, 17f)
            verticalLineTo(15f)

            moveTo(3f, 16f)
            lineTo(7.5f, 11.5f)
            lineTo(11f, 15f)

            moveTo(12f, 10f)
            horizontalLineTo(21f)
            moveTo(18f, 7f)
            lineTo(21f, 10f)
            lineTo(18f, 13f)
        }
    }.build()
}
