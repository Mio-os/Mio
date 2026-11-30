package com.mine.mio.core.designsystem.icon.imagevector

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import com.mine.mio.core.designsystem.theme.Dimens

// 工具·浏览器（地球经纬线，24×24 线性风格）
internal val Ic_Tool_Browser: ImageVector by lazy {
    ImageVector.Builder(
        name = "Ic_Tool_Browser",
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
            // 外圆
            moveTo(12f, 3f)
            arcToRelative(9f, 9f, 0f, true, true, 0f, 18f)
            arcToRelative(9f, 9f, 0f, true, true, 0f, -18f)
            // 赤道横线
            moveTo(3.5f, 12f)
            horizontalLineTo(20.5f)
            // 经线椭圆（左右两条弧）
            moveTo(12f, 3f)
            curveToRelative(2.8f, 2.5f, 4f, 5.5f, 4f, 9f)
            reflectiveCurveToRelative(-1.2f, 6.5f, -4f, 9f)
            moveTo(12f, 3f)
            curveToRelative(-2.8f, 2.5f, -4f, 5.5f, -4f, 9f)
            reflectiveCurveToRelative(1.2f, 6.5f, 4f, 9f)
        }
    }.build()
}
