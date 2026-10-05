package com.mine.minechat.core.designsystem.icon.imagevector

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import com.mine.minechat.core.designsystem.theme.Dimens

// 设置·主题（调色板 palette）：色板本体 + 四颗色点，填充风格（Material Symbols）
internal val Ic_Settings_Theme: ImageVector by lazy {
    ImageVector.Builder(
        name = "Ic_Settings_Theme",
        defaultWidth = Dimens.iconMedium,
        defaultHeight = Dimens.iconMedium,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(fill = SolidColor(Color.Black)) {
            // 调色板本体（含右上拇指凹口）
            moveTo(12f, 22f)
            quadToRelative(-2.05f, 0f, -3.875f, -0.7875f)
            reflectiveQuadToRelative(-3.1875f, -2.15f)
            quadTo(3.575f, 17.7f, 2.7875f, 15.875f)
            reflectiveQuadTo(2f, 12f)
            quadToRelative(0f, -2.075f, 0.8125f, -3.9f)
            reflectiveQuadToRelative(2.2f, -3.175f)
            quadTo(6.4f, 3.575f, 8.25f, 2.7875f)
            reflectiveQuadTo(12.2f, 2f)
            quadToRelative(2f, 0f, 3.775f, 0.6875f)
            reflectiveQuadToRelative(3.1125f, 1.9f)
            quadToRelative(1.3375f, 1.2125f, 2.125f, 2.875f)
            reflectiveQuadTo(22f, 11.05f)
            quadToRelative(0f, 2.875f, -1.75f, 4.4125f)
            reflectiveQuadTo(16f, 17f)
            horizontalLineToRelative(-1.85f)
            quadToRelative(-0.225f, 0f, -0.3125f, 0.125f)
            reflectiveQuadToRelative(-0.0875f, 0.275f)
            quadToRelative(0f, 0.3f, 0.375f, 0.8625f)
            reflectiveQuadToRelative(0.375f, 1.2875f)
            quadToRelative(0f, 1.25f, -0.6875f, 1.85f)
            reflectiveQuadTo(12f, 22f)
            close()
            moveToRelative(0f, -10f)
            close()
            // 色点①（左上）
            moveToRelative(-4.425f, 0.575f)
            quadToRelative(0.425f, -0.425f, 0.425f, -1.075f)
            reflectiveQuadToRelative(-0.425f, -1.075f)
            quadToRelative(-0.425f, -0.425f, -1.075f, -0.425f)
            reflectiveQuadToRelative(-1.075f, 0.425f)
            quadToRelative(-0.425f, 0.425f, -0.425f, 1.075f)
            reflectiveQuadToRelative(0.425f, 1.075f)
            quadToRelative(0.425f, 0.425f, 1.075f, 0.425f)
            reflectiveQuadToRelative(1.075f, -0.425f)
            close()
            // 色点②（左下）
            moveToRelative(3f, -4f)
            quadToRelative(0.425f, -0.425f, 0.425f, -1.075f)
            reflectiveQuadToRelative(-0.425f, -1.075f)
            quadToRelative(-0.425f, -0.425f, -1.075f, -0.425f)
            reflectiveQuadToRelative(-1.075f, 0.425f)
            quadToRelative(-0.425f, 0.425f, -0.425f, 1.075f)
            reflectiveQuadToRelative(0.425f, 1.075f)
            quadToRelative(0.425f, 0.425f, 1.075f, 0.425f)
            reflectiveQuadToRelative(1.075f, -0.425f)
            close()
            // 色点③（右上）
            moveToRelative(5f, 0f)
            quadToRelative(0.425f, -0.425f, 0.425f, -1.075f)
            reflectiveQuadToRelative(-0.425f, -1.075f)
            quadToRelative(-0.425f, -0.425f, -1.075f, -0.425f)
            reflectiveQuadToRelative(-1.075f, 0.425f)
            quadToRelative(-0.425f, 0.425f, -0.425f, 1.075f)
            reflectiveQuadToRelative(0.425f, 1.075f)
            quadToRelative(0.425f, 0.425f, 1.075f, 0.425f)
            reflectiveQuadToRelative(1.075f, -0.425f)
            close()
            // 色点④（右下）
            moveToRelative(3f, 4f)
            quadToRelative(0.425f, -0.425f, 0.425f, -1.075f)
            reflectiveQuadToRelative(-0.425f, -1.075f)
            quadToRelative(-0.425f, -0.425f, -1.075f, -0.425f)
            reflectiveQuadToRelative(-1.075f, 0.425f)
            quadToRelative(-0.425f, 0.425f, -0.425f, 1.075f)
            reflectiveQuadToRelative(0.425f, 1.075f)
            quadToRelative(0.425f, 0.425f, 1.075f, 0.425f)
            reflectiveQuadToRelative(1.075f, -0.425f)
            close()
            // 右上拇指凹口下缘
            moveTo(12f, 20f)
            quadToRelative(0.225f, 0f, 0.3625f, -0.125f)
            reflectiveQuadToRelative(0.1375f, -0.325f)
            quadToRelative(0f, -0.35f, -0.375f, -0.825f)
            reflectiveQuadToRelative(-0.375f, -1.425f)
            quadToRelative(0f, -1.05f, 0.725f, -1.675f)
            reflectiveQuadToRelative(1.775f, -0.625f)
            horizontalLineToRelative(1.75f)
            quadToRelative(1.65f, 0f, 2.825f, -0.9625f)
            reflectiveQuadTo(20f, 11.05f)
            quadToRelative(0f, -3.025f, -2.3125f, -5.0375f)
            reflectiveQuadTo(12.2f, 4f)
            quadToRelative(-3.4f, 0f, -5.8f, 2.325f)
            reflectiveQuadToRelative(-2.4f, 5.675f)
            quadToRelative(0f, 3.325f, 2.3375f, 5.6625f)
            reflectiveQuadTo(12f, 20f)
            close()
        }
    }.build()
}