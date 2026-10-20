package com.mine.minechat.core.designsystem.icon.imagevector

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import com.mine.minechat.core.designsystem.theme.Dimens

// 数据管理·导出（箭头离开托盘；源 design/SVG/daochu.svg，Material Symbols 960 画布，
// 坐标 ÷40、y+960 后 ÷40 换算为 24×24 画布）
internal val Ic_Datamanage_Export: ImageVector by lazy {
    ImageVector.Builder(
        name = "Ic_Datamanage_Export",
        defaultWidth = Dimens.iconMedium,
        defaultHeight = Dimens.iconMedium,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(fill = SolidColor(Color.Black)) {
            // 托盘外框（右侧留箭头出口）
            moveTo(5f, 21f)
            quadTo(4.175f, 21f, 3.5875f, 20.4125f)
            quadTo(3f, 19.825f, 3f, 19f)
            lineTo(3f, 5f)
            quadTo(3f, 4.175f, 3.5875f, 3.5875f)
            quadTo(4.175f, 3f, 5f, 3f)
            lineTo(19f, 3f)
            quadTo(19.825f, 3f, 20.4125f, 3.5875f)
            quadTo(21f, 4.175f, 21f, 5f)
            lineTo(21f, 7f)
            lineTo(19f, 7f)
            lineTo(19f, 5f)
            lineTo(5f, 5f)
            lineTo(5f, 19f)
            lineTo(19f, 19f)
            lineTo(19f, 17f)
            lineTo(21f, 17f)
            lineTo(21f, 19f)
            quadTo(21f, 19.825f, 20.4125f, 20.4125f)
            quadTo(19.825f, 21f, 19f, 21f)
            lineTo(5f, 21f)
            close()
            // 向右离开托盘的长箭头
            moveTo(17f, 17f)
            lineTo(15.6f, 15.6f)
            lineTo(18.175f, 13f)
            lineTo(9f, 13f)
            lineTo(9f, 11f)
            lineTo(18.175f, 11f)
            lineTo(15.6f, 8.4f)
            lineTo(17f, 7f)
            lineTo(22f, 12f)
            lineTo(17f, 17f)
            close()
        }
    }.build()
}