package com.mine.minechat.core.designsystem.icon.imagevector

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import com.mine.minechat.core.designsystem.theme.Dimens

// 设置·正则（eco 叶子 + 叶脉，fill 风格；源 Material Symbols 960 空间 SVG（design/SVG/正则.svg），坐标 ÷40、y+24 换算为 24×24 画布；服务配置入口 + 助手详情复用）
internal val Ic_Settings_Regex: ImageVector by lazy {
    ImageVector.Builder(
        name = "Ic_Settings_Regex",
        defaultWidth = Dimens.iconMedium,
        defaultHeight = Dimens.iconMedium,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(fill = SolidColor(Color.Black)) {
            // 叶片外轮廓（左下叶基 → 左缘 → 右上叶尖 → 右缘收回）
            moveTo(5.4f, 19.6f)
            quadToRelative(-1.125f, -1.125f, -1.7625f, -2.6f)
            reflectiveQuadTo(3f, 13.95f)
            quadToRelative(0f, -1.575f, 0.6f, -3.1125f)
            reflectiveQuadTo(5.55f, 7.95f)
            quadToRelative(0.875f, -0.875f, 2.1625f, -1.5f)
            reflectiveQuadToRelative(3.05f, -0.9875f)
            quadTo(12.525f, 5.1f, 14.7875f, 5.025f)
            reflectiveQuadToRelative(5.0625f, 0.175f)
            quadToRelative(0.2f, 2.65f, 0.125f, 4.875f)
            reflectiveQuadToRelative(-0.4125f, 4.0125f)
            quadToRelative(-0.3375f, 1.7875f, -0.95f, 3.125f)
            reflectiveQuadTo(17.1f, 19.45f)
            quadToRelative(-1.325f, 1.325f, -2.8125f, 1.9375f)
            reflectiveQuadTo(11.25f, 22f)
            quadToRelative(-1.625f, 0f, -3.175f, -0.6375f)
            reflectiveQuadTo(5.4f, 19.6f)
            close()
            // 叶脉（内缘镂空：沿叶柄向叶尖勾出主脉曲线）
            moveToRelative(2.8f, -0.4f)
            quadToRelative(0.725f, 0.425f, 1.4875f, 0.6125f)
            reflectiveQuadTo(11.25f, 20f)
            quadToRelative(1.15f, 0f, 2.275f, -0.4625f)
            reflectiveQuadToRelative(2.15f, -1.4875f)
            quadToRelative(0.45f, -0.45f, 0.9125f, -1.2625f)
            reflectiveQuadToRelative(0.8f, -2.125f)
            quadTo(17.725f, 13.35f, 17.9f, 11.4875f)
            reflectiveQuadToRelative(0.05f, -4.4375f)
            quadToRelative(-1.225f, -0.05f, -2.7625f, -0.0375f)
            reflectiveQuadTo(12.125f, 7.25f)
            quadToRelative(-1.525f, 0.225f, -2.9f, 0.725f)
            reflectiveQuadToRelative(-2.25f, 1.375f)
            quadToRelative(-1.125f, 1.125f, -1.55f, 2.225f)
            reflectiveQuadToRelative(-0.425f, 2.125f)
            quadToRelative(0f, 1.475f, 0.5625f, 2.5875f)
            reflectiveQuadTo(6.55f, 17.85f)
            quadToRelative(1.05f, -2f, 2.775f, -3.8375f)
            reflectiveQuadTo(13.35f, 11f)
            quadToRelative(-1.8f, 1.575f, -3.1375f, 3.5625f)
            reflectiveQuadTo(8.2f, 19.2f)
            close()
            moveToRelative(0f, 0f)
            close()
            moveToRelative(0f, 0f)
            close()
        }
    }.build()
}
