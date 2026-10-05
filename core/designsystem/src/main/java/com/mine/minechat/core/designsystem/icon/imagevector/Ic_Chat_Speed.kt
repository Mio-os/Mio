package com.mine.minechat.core.designsystem.icon.imagevector

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import com.mine.minechat.core.designsystem.theme.Dimens

// 聊天·生成速度（仪表盘/车速表），填充风格；Material Symbols「speed」按最大边 18 等比缩放（保留 5:4 比例）并 24 viewport 归中
internal val Ic_Chat_Speed: ImageVector by lazy {
    ImageVector.Builder(
        name = "Ic_Chat_Speed",
        defaultWidth = Dimens.iconMedium,
        defaultHeight = Dimens.iconMedium,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(fill = SolidColor(Color.Black)) {
            moveTo(12f, 15.679f)
            quadTo(12.855f, 15.668f, 13.26f, 15.06f)
            lineTo(18.3f, 7.5f)
            lineTo(10.74f, 12.54f)
            quadTo(10.133f, 12.945f, 10.099f, 13.777f)
            reflectiveQuadTo(10.605f, 15.15f)
            quadTo(11.145f, 15.69f, 12f, 15.679f)
            close()
            moveTo(12f, 4.8f)
            quadTo(13.328f, 4.8f, 14.554f, 5.171f)
            reflectiveQuadTo(16.86f, 6.285f)
            lineTo(15.15f, 7.365f)
            quadTo(14.408f, 6.983f, 13.609f, 6.791f)
            reflectiveQuadTo(12f, 6.6f)
            quadTo(9.008f, 6.6f, 6.904f, 8.704f)
            reflectiveQuadTo(4.8f, 13.8f)
            quadTo(4.8f, 14.745f, 5.059f, 15.668f)
            reflectiveQuadTo(5.79f, 17.4f)
            horizontalLineTo(18.21f)
            quadTo(18.728f, 16.545f, 18.964f, 15.622f)
            reflectiveQuadTo(19.2f, 13.71f)
            quadTo(19.2f, 12.9f, 19.009f, 12.135f)
            reflectiveQuadTo(18.435f, 10.65f)
            lineTo(19.515f, 8.94f)
            quadTo(20.19f, 9.998f, 20.584f, 11.19f)
            reflectiveQuadTo(21f, 13.665f)
            quadTo(21.023f, 14.947f, 20.708f, 16.117f)
            reflectiveQuadTo(19.785f, 18.345f)
            quadTo(19.538f, 18.75f, 19.11f, 18.975f)
            reflectiveQuadTo(18.21f, 19.2f)
            horizontalLineTo(5.79f)
            quadTo(5.317f, 19.2f, 4.89f, 18.975f)
            reflectiveQuadTo(4.215f, 18.345f)
            quadTo(3.63f, 17.332f, 3.315f, 16.196f)
            reflectiveQuadTo(3f, 13.8f)
            quadTo(3f, 11.933f, 3.709f, 10.301f)
            reflectiveQuadTo(5.644f, 7.444f)
            quadTo(6.87f, 6.217f, 8.512f, 5.509f)
            reflectiveQuadTo(12f, 4.8f)
            close()
        }
    }.build()
}
