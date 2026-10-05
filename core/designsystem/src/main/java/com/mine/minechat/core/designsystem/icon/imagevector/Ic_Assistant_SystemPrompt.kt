package com.mine.minechat.core.designsystem.icon.imagevector

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import com.mine.minechat.core.designsystem.theme.Dimens

// 助手详情·系统提示（圆角卡片内双圆点 + 双文本行，fill 风格；源 Material Symbols 960 空间 SVG，坐标 ÷40、y+24 换算为 24×24 画布）
internal val Ic_Assistant_SystemPrompt: ImageVector by lazy {
    ImageVector.Builder(
        name = "Ic_Assistant_SystemPrompt",
        defaultWidth = Dimens.iconMedium,
        defaultHeight = Dimens.iconMedium,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(fill = SolidColor(Color.Black)) {
            moveTo(7.7125f, 13.7125f)
            quadTo(8f, 13.425f, 8f, 13f)
            reflectiveQuadToRelative(-0.2875f, -0.7125f)
            quadTo(7.425f, 12f, 7f, 12f)
            reflectiveQuadToRelative(-0.7125f, 0.2875f)
            quadTo(6f, 12.575f, 6f, 13f)
            reflectiveQuadToRelative(0.2875f, 0.7125f)
            quadTo(6.575f, 14f, 7f, 14f)
            reflectiveQuadToRelative(0.7125f, -0.2875f)
            close()
            moveToRelative(0f, -4f)
            quadTo(8f, 9.425f, 8f, 9f)
            reflectiveQuadToRelative(-0.2875f, -0.7125f)
            quadTo(7.425f, 8f, 7f, 8f)
            reflectiveQuadToRelative(-0.7125f, 0.2875f)
            quadTo(6f, 8.575f, 6f, 9f)
            reflectiveQuadToRelative(0.2875f, 0.7125f)
            quadTo(6.575f, 10f, 7f, 10f)
            reflectiveQuadToRelative(0.7125f, -0.2875f)
            close()
            moveTo(9f, 14f)
            horizontalLineToRelative(9f)
            verticalLineToRelative(-2f)
            horizontalLineTo(9f)
            verticalLineToRelative(2f)
            close()
            moveToRelative(0f, -4f)
            horizontalLineToRelative(9f)
            verticalLineToRelative(-2f)
            horizontalLineTo(9f)
            verticalLineToRelative(2f)
            close()
            moveToRelative(-1f, 11f)
            verticalLineToRelative(-2f)
            horizontalLineTo(4f)
            quadToRelative(-0.825f, 0f, -1.4125f, -0.5875f)
            reflectiveQuadTo(2f, 17f)
            verticalLineToRelative(-12f)
            quadToRelative(0f, -0.825f, 0.5875f, -1.4125f)
            reflectiveQuadTo(4f, 3f)
            horizontalLineToRelative(16f)
            quadToRelative(0.825f, 0f, 1.4125f, 0.5875f)
            reflectiveQuadTo(22f, 5f)
            verticalLineToRelative(12f)
            quadToRelative(0f, 0.825f, -0.5875f, 1.4125f)
            reflectiveQuadTo(20f, 19f)
            horizontalLineTo(16f)
            verticalLineToRelative(2f)
            horizontalLineTo(8f)
            close()
            moveTo(4f, 17f)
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
