package com.mine.minechat.core.designsystem.icon.imagevector

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import com.mine.minechat.core.designsystem.theme.Dimens

// 设置·知识库（三层数据库圆柱 database，fill 风格；源 Material Symbols 960 空间 SVG（design/SVG/rag.svg），坐标 ÷40、y+24 换算为 24×24 画布；功能配置入口（MCP 下方）)
internal val Ic_Settings_Knowledge: ImageVector by lazy {
    ImageVector.Builder(
        name = "Ic_Settings_Knowledge",
        defaultWidth = Dimens.iconMedium,
        defaultHeight = Dimens.iconMedium,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(fill = SolidColor(Color.Black)) {
            // 圆柱外廓（顶盖 + 两侧竖壁 + 底弧）
            moveTo(12f, 21f)
            quadToRelative(-3.775f, 0f, -6.3875f, -1.1625f)
            reflectiveQuadTo(3f, 17f)
            verticalLineToRelative(-10f)
            quadToRelative(0f, -1.65f, 2.6375f, -2.825f)
            reflectiveQuadTo(12f, 3f)
            quadToRelative(3.725f, 0f, 6.3625f, 1.175f)
            reflectiveQuadTo(21f, 7f)
            verticalLineToRelative(10f)
            quadToRelative(0f, 1.675f, -2.6125f, 2.8375f)
            reflectiveQuadTo(12f, 21f)
            close()
            // 顶面椭圆（数据库顶盖内线）
            moveToRelative(0f, -11.975f)
            quadToRelative(2.225f, 0f, 4.475f, -0.6375f)
            reflectiveQuadTo(19f, 7.025f)
            quadToRelative(-0.275f, -0.725f, -2.5125f, -1.375f)
            reflectiveQuadTo(12f, 5f)
            quadToRelative(-2.275f, 0f, -4.4625f, 0.6375f)
            reflectiveQuadTo(5f, 7.025f)
            quadToRelative(0.35f, 0.75f, 2.5375f, 1.375f)
            reflectiveQuadTo(12f, 9.025f)
            close()
            // 中层隔板（第二层盘面上缘）
            moveToRelative(0f, 4.975f)
            quadToRelative(1.05f, 0f, 2.025f, -0.1f)
            reflectiveQuadToRelative(1.8625f, -0.2875f)
            quadToRelative(0.8875f, -0.1875f, 1.675f, -0.4625f)
            reflectiveQuadToRelative(1.4375f, -0.625f)
            verticalLineToRelative(-3f)
            quadToRelative(-0.65f, 0.35f, -1.4375f, 0.625f)
            reflectiveQuadToRelative(-1.675f, 0.4625f)
            quadTo(15f, 10.8f, 14.025f, 10.9f)
            reflectiveQuadToRelative(-2.025f, 0.1f)
            quadToRelative(-1.05f, 0f, -2.05f, -0.1f)
            reflectiveQuadToRelative(-1.8875f, -0.2875f)
            quadTo(7.175f, 10.425f, 6.4f, 10.15f)
            reflectiveQuadToRelative(-1.4f, -0.625f)
            verticalLineToRelative(3f)
            quadToRelative(0.625f, 0.35f, 1.4f, 0.625f)
            reflectiveQuadToRelative(1.6625f, 0.4625f)
            quadTo(8.95f, 13.8f, 9.95f, 13.9f)
            reflectiveQuadToRelative(2.05f, 0.1f)
            close()
            // 底层隔板（第三层盘面上缘）
            moveToRelative(0f, 5f)
            quadToRelative(1.15f, 0f, 2.3375f, -0.175f)
            reflectiveQuadToRelative(2.1875f, -0.4625f)
            quadToRelative(1f, -0.2875f, 1.675f, -0.65f)
            reflectiveQuadToRelative(0.8f, -0.7375f)
            verticalLineToRelative(-2.45f)
            quadToRelative(-0.65f, 0.35f, -1.4375f, 0.625f)
            reflectiveQuadToRelative(-1.675f, 0.4625f)
            quadTo(15f, 15.8f, 14.025f, 15.9f)
            reflectiveQuadToRelative(-2.025f, 0.1f)
            quadToRelative(-1.05f, 0f, -2.05f, -0.1f)
            reflectiveQuadToRelative(-1.8875f, -0.2875f)
            quadTo(7.175f, 15.425f, 6.4f, 15.15f)
            reflectiveQuadToRelative(-1.4f, -0.625f)
            verticalLineToRelative(2.475f)
            quadToRelative(0.125f, 0.375f, 0.7875f, 0.725f)
            reflectiveQuadToRelative(1.6625f, 0.6375f)
            quadToRelative(1f, 0.2875f, 2.2f, 0.4625f)
            reflectiveQuadToRelative(2.35f, 0.175f)
            close()
        }
    }.build()
}
