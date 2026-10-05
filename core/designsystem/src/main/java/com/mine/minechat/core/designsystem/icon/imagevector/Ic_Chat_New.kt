package com.mine.minechat.core.designsystem.icon.imagevector

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import com.mine.minechat.core.designsystem.theme.Dimens

// 新建会话（气泡 + 中心加号）：对齐 design/SVG/新建会话2.svg（Material Symbols 气泡带尾巴 + 中心加号的形态）。
// 由 viewBox「0 -960 960 960」按 cx=sx/40、cy=(sy+960)/40 转换到 24×24（变换行列式 >0，保面积方向）。
// 气泡壁 = 外轮廓（一条）与内轮廓（反向）用 NonZero 掏空；中心加号独立实心（臂长 8、粗细 2、居中 12）。
internal val Ic_Chat_New: ImageVector by lazy {
    ImageVector.Builder(
        name = "Ic_Chat_New",
        defaultWidth = Dimens.iconMedium,
        defaultHeight = Dimens.iconMedium,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(fill = SolidColor(Color.Black)) {
            // 气泡外轮廓 + 左下角尾巴
            moveTo(1f, 23f)
            lineTo(2.95f, 16.3f)
            quadTo(2.475f, 15.275f, 2.238f, 14.2f)
            quadTo(2f, 13.125f, 2f, 12f)
            quadTo(2f, 9.925f, 2.788f, 8.1f)
            quadTo(3.575f, 6.275f, 4.925f, 4.925f)
            quadTo(6.275f, 3.575f, 8.1f, 2.788f)
            quadTo(9.925f, 2f, 12f, 2f)
            quadTo(14.075f, 2f, 15.9f, 2.788f)
            quadTo(17.725f, 3.575f, 19.075f, 4.925f)
            quadTo(20.425f, 6.275f, 21.213f, 8.1f)
            quadTo(22f, 9.925f, 22f, 12f)
            quadTo(22f, 14.075f, 21.213f, 15.9f)
            quadTo(20.425f, 17.725f, 19.075f, 19.075f)
            quadTo(17.725f, 20.425f, 15.9f, 21.213f)
            quadTo(14.075f, 22f, 12f, 22f)
            quadTo(10.875f, 22f, 9.8f, 21.763f)
            quadTo(8.725f, 21.525f, 7.7f, 21.05f)
            lineTo(1f, 23f)
            close()
            // 气泡内轮廓（反向 → NonZero 掏空成气泡壁）
            moveTo(3.95f, 20.05f)
            lineTo(7.15f, 19.1f)
            quadTo(7.5f, 19f, 7.863f, 19.025f)
            quadTo(8.225f, 19.05f, 8.55f, 19.2f)
            quadTo(9.35f, 19.6f, 10.225f, 19.8f)
            quadTo(11.1f, 20f, 12f, 20f)
            quadTo(15.35f, 20f, 17.675f, 17.675f)
            quadTo(20f, 15.35f, 20f, 12f)
            quadTo(20f, 8.65f, 17.675f, 6.325f)
            quadTo(15.35f, 4f, 12f, 4f)
            quadTo(8.65f, 4f, 6.325f, 6.325f)
            quadTo(4f, 8.65f, 4f, 12f)
            quadTo(4f, 12.9f, 4.2f, 13.775f)
            quadTo(4.4f, 14.65f, 4.8f, 15.45f)
            quadTo(4.975f, 15.775f, 4.988f, 16.137f)
            quadTo(5f, 16.5f, 4.9f, 16.85f)
            lineTo(3.95f, 20.05f)
            close()
            // 中心加号
            moveTo(11f, 16f)
            horizontalLineTo(13f)
            verticalLineTo(13f)
            horizontalLineTo(16f)
            verticalLineTo(11f)
            horizontalLineTo(13f)
            verticalLineTo(8f)
            horizontalLineTo(11f)
            verticalLineTo(11f)
            horizontalLineTo(8f)
            verticalLineTo(13f)
            horizontalLineTo(11f)
            verticalLineTo(16f)
            close()
        }
    }.build()
}