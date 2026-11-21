package com.mine.minechat.core.designsystem.icon.imagevector

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import com.mine.minechat.core.designsystem.theme.Dimens

// 设置·预设（方框 + 斜置铅笔 edit_square，fill 风格；源 Material Symbols 960 空间 SVG（design/SVG/预设.svg），坐标 ÷40、y+24 换算为 24×24 画布；服务配置入口；助手详情 Tavern 绑定已改用 Ic_Assistant_TavernBinding）
internal val Ic_Settings_Preset: ImageVector by lazy {
    ImageVector.Builder(
        name = "Ic_Settings_Preset",
        defaultWidth = Dimens.iconMedium,
        defaultHeight = Dimens.iconMedium,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(fill = SolidColor(Color.Black)) {
            // 方框外框（右上角开口让位铅笔）
            moveTo(5f, 21f)
            quadToRelative(-0.825f, 0f, -1.4125f, -0.5875f)
            reflectiveQuadTo(3f, 19f)
            verticalLineToRelative(-14f)
            quadToRelative(0f, -0.825f, 0.5875f, -1.4125f)
            reflectiveQuadTo(5f, 3f)
            horizontalLineToRelative(8.925f)
            lineToRelative(-2f, 2f)
            horizontalLineTo(5f)
            verticalLineToRelative(14f)
            horizontalLineToRelative(14f)
            verticalLineToRelative(-6.95f)
            lineToRelative(2f, -2f)
            verticalLineToRelative(8.95f)
            quadToRelative(0f, 0.825f, -0.5875f, 1.4125f)
            reflectiveQuadTo(19f, 21f)
            horizontalLineTo(5f)
            close()
            moveToRelative(7f, -9f)
            close()
            // 铅笔（笔杆斜穿方框右上角 + 笔尖）
            moveTo(9f, 15f)
            verticalLineToRelative(-4.25f)
            lineToRelative(9.175f, -9.175f)
            quadToRelative(0.3f, -0.3f, 0.675f, -0.45f)
            reflectiveQuadToRelative(0.75f, -0.15f)
            quadToRelative(0.4f, 0f, 0.7625f, 0.15f)
            reflectiveQuadToRelative(0.6625f, 0.45f)
            lineToRelative(1.4f, 1.425f)
            quadToRelative(0.275f, 0.3f, 0.425f, 0.6625f)
            reflectiveQuadToRelative(0.15f, 0.7375f)
            quadToRelative(0f, 0.375f, -0.1375f, 0.7375f)
            reflectiveQuadTo(22.425f, 5.8f)
            lineTo(13.25f, 15f)
            horizontalLineTo(9f)
            close()
            moveToRelative(12.025f, -10.6f)
            lineToRelative(-1.4f, -1.4f)
            lineToRelative(1.4f, 1.4f)
            close()
            // 笔杆内缘（削出的笔身窄面）
            moveTo(11f, 13f)
            horizontalLineToRelative(1.4f)
            lineToRelative(5.8f, -5.8f)
            lineToRelative(-0.7f, -0.7f)
            lineToRelative(-0.725f, -0.7f)
            lineToRelative(-5.775f, 5.775f)
            verticalLineToRelative(1.425f)
            close()
            moveToRelative(6.5f, -6.5f)
            lineToRelative(-0.725f, -0.7f)
            lineToRelative(0.725f, 0.7f)
            lineToRelative(0.7f, 0.7f)
            lineToRelative(-0.7f, -0.7f)
            close()
        }
    }.build()
}
