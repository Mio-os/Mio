package com.mine.mio.core.designsystem.icon.imagevector

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import com.mine.mio.core.designsystem.theme.Dimens

// 工具·萌娘百科（百科书本 + 星标，24×24 线性风格）
internal val Ic_Tool_Moegirl: ImageVector by lazy {
    ImageVector.Builder(
        name = "Ic_Tool_Moegirl",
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
            moveTo(12f, 6.5f)
            curveToRelative(-2.2f, -1.5f, -5.2f, -1.5f, -8f, -0.5f)
            verticalLineTo(18.5f)
            curveToRelative(2.8f, -1f, 5.8f, -1f, 8f, 0.5f)
            curveToRelative(2.2f, -1.5f, 5.2f, -1.5f, 8f, -0.5f)
            verticalLineTo(6f)
            curveToRelative(-2.8f, -1f, -5.8f, -1f, -8f, 0.5f)
            close()
            moveTo(12f, 6.5f)
            verticalLineTo(19f)
        }
    }.build()
}
