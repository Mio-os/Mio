package com.mine.minechat.core.designsystem.icon.imagevector

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import com.mine.minechat.core.designsystem.theme.Dimens

// 聊天·编辑消息（圆角方框 + 斜置铅笔）：对齐 design/SVG/消息编辑按钮.svg，24 栅格实心填充
internal val Ic_Chat_Edit: ImageVector by lazy {
    ImageVector.Builder(
        name = "Ic_Chat_Edit",
        defaultWidth = Dimens.iconMedium,
        defaultHeight = Dimens.iconMedium,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(fill = SolidColor(Color.Black)) {
            // 圆角方框外轮廓（右上开口让铅笔穿过）
            moveTo(5f, 21f)
            quadTo(4.175f, 21f, 3.5875f, 20.4125f)
            reflectiveQuadTo(3f, 19f)
            verticalLineTo(5f)
            quadTo(3f, 4.175f, 3.5875f, 3.5875f)
            reflectiveQuadTo(5f, 3f)
            horizontalLineTo(13.925f)
            lineTo(11.925f, 5f)
            horizontalLineTo(5f)
            verticalLineTo(19f)
            horizontalLineTo(19f)
            verticalLineTo(12.05f)
            lineTo(21f, 10.05f)
            verticalLineTo(19f)
            quadTo(21f, 19.825f, 20.4125f, 20.4125f)
            reflectiveQuadTo(19f, 21f)
            horizontalLineTo(5f)
            close()
            // 铅笔主体（斜置长条，笔尖落在方框左下内部）
            moveTo(9f, 15f)
            verticalLineTo(10.75f)
            lineTo(18.175f, 1.575f)
            quadTo(18.475f, 1.275f, 18.85f, 1.125f)
            reflectiveQuadTo(19.6f, 0.975f)
            quadTo(20f, 0.975f, 20.3625f, 1.125f)
            reflectiveQuadTo(21.025f, 1.575f)
            lineTo(22.425f, 3f)
            quadTo(22.7f, 3.3f, 22.85f, 3.6625f)
            reflectiveQuadTo(23f, 4.4f)
            quadTo(23f, 4.775f, 22.8625f, 5.1375f)
            reflectiveQuadTo(22.425f, 5.8f)
            lineTo(13.25f, 15f)
            horizontalLineTo(9f)
            close()
            // 笔尖斜切面（视觉上笔杆伸进方框的笔头）
            moveTo(11f, 13f)
            horizontalLineTo(12.4f)
            lineTo(18.2f, 7.2f)
            lineTo(17.5f, 6.5f)
            lineTo(16.775f, 5.8f)
            lineTo(11f, 11.575f)
            verticalLineTo(13f)
            close()
        }
    }.build()
}
