package com.mine.minechat.core.designsystem.icon.imagevector

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import com.mine.minechat.core.designsystem.theme.Dimens

// 聊天·输入 token·命中缓存（上箭头 + 左实右断圆环，fill 风格；源 Material Symbols 960 空间 SVG，坐标 ÷40、y+24 换算为 24×24 画布）
internal val Ic_Chat_TokenInCache: ImageVector by lazy {
    ImageVector.Builder(
        name = "Ic_Chat_TokenInCache",
        defaultWidth = Dimens.iconMedium,
        defaultHeight = Dimens.iconMedium,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(fill = SolidColor(Color.Black)) {
            moveTo(11.025f, 21.95f)
            quadToRelative(-1.9f, -0.2f, -3.5375f, -1.0375f)
            reflectiveQuadToRelative(-2.8625f, -2.175f)
            quadTo(3.4f, 17.4f, 2.7f, 15.675f)
            reflectiveQuadTo(2f, 12f)
            quadToRelative(0f, -3.925f, 2.6125f, -6.75f)
            reflectiveQuadTo(11.025f, 2.05f)
            verticalLineToRelative(2.025f)
            quadToRelative(-2.975f, 0.375f, -5f, 2.6125f)
            reflectiveQuadTo(4f, 12f)
            quadToRelative(0f, 3.075f, 2.025f, 5.3125f)
            reflectiveQuadTo(11.025f, 19.925f)
            verticalLineToRelative(2.025f)
            close()
            moveToRelative(0f, -4.95f)
            verticalLineToRelative(-6.175f)
            lineTo(8.425f, 13.425f)
            lineToRelative(-1.4f, -1.425f)
            lineToRelative(5f, -5f)
            lineToRelative(5f, 5f)
            lineToRelative(-1.425f, 1.4f)
            lineToRelative(-2.575f, -2.575f)
            verticalLineToRelative(6.175f)
            horizontalLineToRelative(-2f)
            close()
            moveToRelative(2f, 4.95f)
            verticalLineToRelative(-2.025f)
            quadToRelative(1.1f, -0.125f, 2.0875f, -0.55f)
            reflectiveQuadToRelative(1.8125f, -1.075f)
            lineToRelative(1.425f, 1.45f)
            quadToRelative(-1.125f, 0.9f, -2.475f, 1.475f)
            reflectiveQuadTo(13.025f, 21.95f)
            close()
            moveToRelative(3.875f, -16.25f)
            quadToRelative(-0.825f, -0.65f, -1.8f, -1.075f)
            reflectiveQuadToRelative(-2.075f, -0.55f)
            verticalLineToRelative(-2.025f)
            quadToRelative(1.5f, 0.15f, 2.85f, 0.725f)
            reflectiveQuadToRelative(2.475f, 1.475f)
            lineToRelative(-1.45f, 1.45f)
            close()
            moveToRelative(2.85f, 12.625f)
            lineToRelative(-1.425f, -1.425f)
            quadToRelative(0.65f, -0.825f, 1.075f, -1.8125f)
            reflectiveQuadToRelative(0.55f, -2.0875f)
            horizontalLineToRelative(2.025f)
            quadToRelative(-0.15f, 1.5f, -0.7375f, 2.85f)
            reflectiveQuadTo(19.75f, 18.325f)
            close()
            moveToRelative(0.2f, -7.325f)
            quadToRelative(-0.125f, -1.1f, -0.55f, -2.0875f)
            reflectiveQuadTo(18.325f, 7.1f)
            lineToRelative(1.425f, -1.425f)
            quadToRelative(0.9f, 1.125f, 1.4875f, 2.475f)
            reflectiveQuadTo(21.975f, 11f)
            horizontalLineToRelative(-2.025f)
            close()
        }
    }.build()
}
