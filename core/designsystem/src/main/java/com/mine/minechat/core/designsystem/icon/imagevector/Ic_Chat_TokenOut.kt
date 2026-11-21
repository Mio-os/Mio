package com.mine.minechat.core.designsystem.icon.imagevector

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import com.mine.minechat.core.designsystem.theme.Dimens

// 聊天·输出 token（圆环 + 向下箭头，fill 风格；源 Material Symbols 960 空间 SVG，坐标 ÷40、y+24 换算为 24×24 画布）
internal val Ic_Chat_TokenOut: ImageVector by lazy {
    ImageVector.Builder(
        name = "Ic_Chat_TokenOut",
        defaultWidth = Dimens.iconMedium,
        defaultHeight = Dimens.iconMedium,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(fill = SolidColor(Color.Black)) {
            moveTo(12f, 16f)
            lineToRelative(4f, -4f)
            lineToRelative(-1.4f, -1.4f)
            lineToRelative(-1.6f, 1.6f)
            verticalLineToRelative(-4.2f)
            horizontalLineToRelative(-2f)
            verticalLineToRelative(4.2f)
            lineToRelative(-1.6f, -1.6f)
            lineToRelative(-1.4f, 1.4f)
            lineToRelative(4f, 4f)
            close()
            moveToRelative(0f, 6f)
            quadToRelative(-2.075f, 0f, -3.9f, -0.7875f)
            reflectiveQuadTo(4.925f, 19.075f)
            quadToRelative(-1.35f, -1.35f, -2.1375f, -3.175f)
            reflectiveQuadTo(2f, 12f)
            quadToRelative(0f, -2.075f, 0.7875f, -3.9f)
            reflectiveQuadTo(4.925f, 4.925f)
            quadToRelative(1.35f, -1.35f, 3.175f, -2.1375f)
            reflectiveQuadTo(12f, 2f)
            quadToRelative(2.075f, 0f, 3.9f, 0.7875f)
            reflectiveQuadTo(19.075f, 4.925f)
            quadToRelative(1.35f, 1.35f, 2.1375f, 3.175f)
            reflectiveQuadTo(22f, 12f)
            quadToRelative(0f, 2.075f, -0.7875f, 3.9f)
            reflectiveQuadTo(19.075f, 19.075f)
            quadToRelative(-1.35f, 1.35f, -3.175f, 2.1375f)
            reflectiveQuadTo(12f, 22f)
            close()
            moveToRelative(0f, -2f)
            quadToRelative(3.35f, 0f, 5.675f, -2.325f)
            reflectiveQuadToRelative(2.325f, -5.675f)
            quadToRelative(0f, -3.35f, -2.325f, -5.675f)
            reflectiveQuadToRelative(-5.675f, -2.325f)
            quadToRelative(-3.35f, 0f, -5.675f, 2.325f)
            reflectiveQuadToRelative(-2.325f, 5.675f)
            quadToRelative(0f, 3.35f, 2.325f, 5.675f)
            reflectiveQuadToRelative(5.675f, 2.325f)
            close()
            moveToRelative(0f, -8f)
            close()
        }
    }.build()
}
