package com.mine.minechat.core.designsystem.icon.imagevector

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import com.mine.minechat.core.designsystem.theme.Dimens

// 助手详情·角色卡（圆角卡片内人像 + 双文本行，fill 风格；源 Material Symbols 960 空间 SVG，坐标 ÷40、y+24 换算为 24×24 画布）
internal val Ic_Assistant_CharacterCard: ImageVector by lazy {
    ImageVector.Builder(
        name = "Ic_Assistant_CharacterCard",
        defaultWidth = Dimens.iconMedium,
        defaultHeight = Dimens.iconMedium,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(fill = SolidColor(Color.Black)) {
            moveTo(14f, 13f)
            horizontalLineToRelative(5f)
            verticalLineToRelative(-2f)
            horizontalLineTo(14f)
            verticalLineToRelative(2f)
            close()
            moveToRelative(0f, -3f)
            horizontalLineToRelative(5f)
            verticalLineToRelative(-2f)
            horizontalLineTo(14f)
            verticalLineToRelative(2f)
            close()
            moveTo(5f, 16f)
            horizontalLineToRelative(8f)
            verticalLineToRelative(-0.55f)
            quadToRelative(0f, -1.125f, -1.1f, -1.7875f)
            reflectiveQuadTo(9f, 13f)
            quadToRelative(-1.8f, 0f, -2.9f, 0.6625f)
            reflectiveQuadTo(5f, 15.45f)
            verticalLineToRelative(0.55f)
            close()
            moveToRelative(5.4125f, -4.5875f)
            quadTo(11f, 10.825f, 11f, 10f)
            reflectiveQuadToRelative(-0.5875f, -1.4125f)
            quadTo(9.825f, 8f, 9f, 8f)
            reflectiveQuadToRelative(-1.4125f, 0.5875f)
            quadTo(7f, 9.175f, 7f, 10f)
            reflectiveQuadToRelative(0.5875f, 1.4125f)
            quadTo(8.175f, 12f, 9f, 12f)
            reflectiveQuadToRelative(1.4125f, -0.5875f)
            close()
            moveTo(4f, 20f)
            quadToRelative(-0.825f, 0f, -1.4125f, -0.5875f)
            reflectiveQuadTo(2f, 18f)
            verticalLineToRelative(-12f)
            quadToRelative(0f, -0.825f, 0.5875f, -1.4125f)
            reflectiveQuadTo(4f, 4f)
            horizontalLineToRelative(16f)
            quadToRelative(0.825f, 0f, 1.4125f, 0.5875f)
            reflectiveQuadTo(22f, 6f)
            verticalLineToRelative(12f)
            quadToRelative(0f, 0.825f, -0.5875f, 1.4125f)
            reflectiveQuadTo(20f, 20f)
            horizontalLineTo(4f)
            close()
            moveToRelative(0f, -2f)
            horizontalLineToRelative(16f)
            verticalLineToRelative(-12f)
            horizontalLineTo(4f)
            verticalLineToRelative(12f)
            close()
            moveToRelative(0f, 0f)
            verticalLineToRelative(-12f)
            verticalLineToRelative(12f)
            close()
        }
    }.build()
}
