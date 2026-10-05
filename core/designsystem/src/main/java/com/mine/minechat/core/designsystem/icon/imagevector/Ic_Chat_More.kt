package com.mine.minechat.core.designsystem.icon.imagevector

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import com.mine.minechat.core.designsystem.theme.Dimens

// 聊天·更多（横排三点）：对齐 design/SVG/更多.svg（Material Symbols more_horiz，
// 三个实心圆点，圆心 y=12，半径 2，横向等距 6/12/18）。
// 由 viewBox「0 -960 960 960」按 cx=sx/40、cy=(sy+960)/40 转换到 24×24（圆的四段二次贝塞尔描圆）。
internal val Ic_Chat_More: ImageVector by lazy {
    ImageVector.Builder(
        name = "Ic_Chat_More",
        defaultWidth = Dimens.iconMedium,
        defaultHeight = Dimens.iconMedium,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(fill = SolidColor(Color.Black)) {
            // 第一个点（圆心 x=6）
            moveTo(6f, 14f)
            quadTo(5.175f, 14f, 4.5875f, 13.4125f)
            reflectiveQuadTo(4f, 12f)
            quadTo(4f, 11.175f, 4.5875f, 10.5875f)
            reflectiveQuadTo(6f, 10f)
            quadTo(6.825f, 10f, 7.4125f, 10.5875f)
            reflectiveQuadTo(8f, 12f)
            quadTo(8f, 12.825f, 7.4125f, 13.4125f)
            reflectiveQuadTo(6f, 14f)
            close()
            // 第二个点（圆心 x=12）
            moveTo(12f, 14f)
            quadTo(11.175f, 14f, 10.5875f, 13.4125f)
            reflectiveQuadTo(10f, 12f)
            quadTo(10f, 11.175f, 10.5875f, 10.5875f)
            reflectiveQuadTo(12f, 10f)
            quadTo(12.825f, 10f, 13.4125f, 10.5875f)
            reflectiveQuadTo(14f, 12f)
            quadTo(14f, 12.825f, 13.4125f, 13.4125f)
            reflectiveQuadTo(12f, 14f)
            close()
            // 第三个点（圆心 x=18）
            moveTo(18f, 14f)
            quadTo(17.175f, 14f, 16.5875f, 13.4125f)
            reflectiveQuadTo(16f, 12f)
            quadTo(16f, 11.175f, 16.5875f, 10.5875f)
            reflectiveQuadTo(18f, 10f)
            quadTo(18.825f, 10f, 19.4125f, 10.5875f)
            reflectiveQuadTo(20f, 12f)
            quadTo(20f, 12.825f, 19.4125f, 13.4125f)
            reflectiveQuadTo(18f, 14f)
            close()
        }
    }.build()
}
