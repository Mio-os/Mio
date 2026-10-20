package com.mine.minechat.core.designsystem.icon.imagevector

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import com.mine.minechat.core.designsystem.theme.Dimens

// 数据管理·导入（箭头进入托盘；源 design/SVG/daoru.svg，Material Symbols 960 画布，
// 坐标 ÷40、y+960 后 ÷40 换算为 24×24 画布）
internal val Ic_Datamanage_Import: ImageVector by lazy {
    ImageVector.Builder(
        name = "Ic_Datamanage_Import",
        defaultWidth = Dimens.iconMedium,
        defaultHeight = Dimens.iconMedium,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(fill = SolidColor(Color.Black)) {
            // 托盘外框（左侧留箭头入口）
            moveTo(4f, 20f)
            quadTo(3.175f, 20f, 2.5875f, 19.4125f)
            quadTo(2f, 18.825f, 2f, 18f)
            lineTo(2f, 15f)
            lineTo(4f, 15f)
            lineTo(4f, 18f)
            lineTo(20f, 18f)
            lineTo(20f, 6f)
            lineTo(4f, 6f)
            lineTo(4f, 9f)
            lineTo(2f, 9f)
            lineTo(2f, 6f)
            quadTo(2f, 5.175f, 2.5875f, 4.5875f)
            quadTo(3.175f, 4f, 4f, 4f)
            lineTo(20f, 4f)
            quadTo(20.825f, 4f, 21.4125f, 4.5875f)
            quadTo(22f, 5.175f, 22f, 6f)
            lineTo(22f, 18f)
            quadTo(22f, 18.825f, 21.4125f, 19.4125f)
            quadTo(20.825f, 20f, 20f, 20f)
            lineTo(4f, 20f)
            close()
            // 向右进入托盘的长箭头
            moveTo(11.5f, 16.5f)
            lineTo(10.1f, 15.05f)
            lineTo(12.175f, 13f)
            lineTo(2f, 13f)
            lineTo(2f, 11f)
            lineTo(12.175f, 11f)
            lineTo(10.1f, 8.95f)
            lineTo(11.5f, 7.5f)
            lineTo(16f, 12f)
            lineTo(11.5f, 16.5f)
            close()
        }
    }.build()
}