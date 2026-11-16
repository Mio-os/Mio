package com.mine.minechat.core.designsystem.icon.imagevector

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import com.mine.minechat.core.designsystem.theme.Dimens

internal val Ic_Browser_Restore: ImageVector by lazy {
    ImageVector.Builder(
        name = "Ic_Browser_Restore", defaultWidth = Dimens.iconMedium, defaultHeight = Dimens.iconMedium,
        viewportWidth = 24f, viewportHeight = 24f,
    ).apply {
        path(fill = null, stroke = SolidColor(Color.Black), strokeLineWidth = 2f,
            strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
            moveTo(8f, 3f)
            lineTo(21f, 3f)
            lineTo(21f, 16f)
            moveTo(3f, 8f)
            lineTo(16f, 8f)
            lineTo(16f, 21f)
            lineTo(3f, 21f)
            close()
        }
    }.build()
}
