package com.mine.minechat.core.designsystem.icon.imagevector

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import com.mine.minechat.core.designsystem.theme.Dimens

// 设置·交互（同步循环 + 指向斜箭头）：环形同步箭头 + 左上指向指针，填充风格（Material Symbols）
internal val Ic_Settings_Interaction: ImageVector by lazy {
    ImageVector.Builder(
        name = "Ic_Settings_Interaction",
        defaultWidth = Dimens.iconMedium,
        defaultHeight = Dimens.iconMedium,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(fill = SolidColor(Color.Black)) {
            // 环形同步箭头（外环 + 顶部缺口箭头）
            moveTo(11.7f, 18f)
            quadToRelative(-2.4f, -0.125f, -4.05f, -1.85f)
            reflectiveQuadToRelative(-1.65f, -4.15f)
            quadToRelative(0f, -2.5f, 1.75f, -4.25f)
            reflectiveQuadToRelative(4.25f, -1.75f)
            quadToRelative(2.425f, 0f, 4.15f, 1.65f)
            reflectiveQuadToRelative(1.85f, 4.05f)
            lineToRelative(-2.1f, -0.625f)
            quadToRelative(-0.325f, -1.35f, -1.4f, -2.2125f)
            reflectiveQuadTo(12f, 8f)
            quadToRelative(-1.65f, 0f, -2.825f, 1.175f)
            reflectiveQuadToRelative(-1.175f, 2.825f)
            quadToRelative(0f, 1.425f, 0.8625f, 2.5f)
            reflectiveQuadToRelative(2.2125f, 1.4f)
            lineToRelative(0.625f, 2.1f)
            close()
            // 圆环主体（闭合圆环）
            moveToRelative(1.2f, 3.95f)
            quadToRelative(-0.225f, 0.05f, -0.45f, 0.05f)
            horizontalLineToRelative(-0.45f)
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
            verticalLineToRelative(0.45f)
            quadToRelative(0f, 0.225f, -0.05f, 0.45f)
            lineToRelative(-1.95f, -0.6f)
            verticalLineToRelative(-0.3f)
            quadToRelative(0f, -3.35f, -2.325f, -5.675f)
            reflectiveQuadToRelative(-5.675f, -2.325f)
            quadToRelative(-3.35f, 0f, -5.675f, 2.325f)
            reflectiveQuadToRelative(-2.325f, 5.675f)
            quadToRelative(0f, 3.35f, 2.325f, 5.675f)
            reflectiveQuadToRelative(5.675f, 2.325f)
            horizontalLineToRelative(0.3f)
            lineToRelative(0.6f, 1.95f)
            close()
            // 左上指向斜箭头（互动指针）
            moveToRelative(7.625f, 0.55f)
            lineTo(16.25f, 18.225f)
            lineTo(15f, 22f)
            lineTo(12f, 12f)
            lineToRelative(10f, 3f)
            lineToRelative(-3.775f, 1.25f)
            lineToRelative(4.275f, 4.275f)
            lineToRelative(-1.975f, 1.975f)
            close()
        }
    }.build()
}