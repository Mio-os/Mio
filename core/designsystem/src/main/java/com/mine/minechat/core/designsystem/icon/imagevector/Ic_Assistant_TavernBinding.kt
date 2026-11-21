package com.mine.minechat.core.designsystem.icon.imagevector

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import com.mine.minechat.core.designsystem.theme.Dimens

// 助手详情·Tavern 绑定（圆角方框 + 中心圆环 + 顶部圆点 link，fill 风格；源 design/SVG/link.svg（Material Symbols 960 空间），坐标 ÷40、y+24 换算为 24×24 画布）
internal val Ic_Assistant_TavernBinding: ImageVector by lazy {
    ImageVector.Builder(
        name = "Ic_Assistant_TavernBinding",
        defaultWidth = Dimens.iconMedium,
        defaultHeight = Dimens.iconMedium,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(fill = SolidColor(Color.Black)) {
            // 圆角方框外缘
            moveTo(8f, 21f)
            quadToRelative(-2.075f, 0f, -3.5375f, -1.4625f)
            reflectiveQuadTo(3f, 16f)
            verticalLineToRelative(-8f)
            quadToRelative(0f, -2.075f, 1.4625f, -3.5375f)
            reflectiveQuadTo(8f, 3f)
            horizontalLineToRelative(8f)
            quadToRelative(2.075f, 0f, 3.5375f, 1.4625f)
            reflectiveQuadTo(21f, 8f)
            verticalLineToRelative(8f)
            quadToRelative(0f, 2.075f, -1.4625f, 3.5375f)
            reflectiveQuadTo(16f, 21f)
            horizontalLineTo(8f)
            close()
            // 方框内缘（反向绕行走 NonZero 挖空成框）
            moveToRelative(0f, -2f)
            horizontalLineToRelative(8f)
            quadToRelative(1.25f, 0f, 2.125f, -0.875f)
            reflectiveQuadToRelative(0.875f, -2.125f)
            verticalLineToRelative(-8f)
            quadToRelative(0f, -1.25f, -0.875f, -2.125f)
            reflectiveQuadToRelative(-2.125f, -0.875f)
            horizontalLineTo(8f)
            quadToRelative(-1.25f, 0f, -2.125f, 0.875f)
            reflectiveQuadToRelative(-0.875f, 2.125f)
            verticalLineToRelative(8f)
            quadToRelative(0f, 1.25f, 0.875f, 2.125f)
            reflectiveQuadToRelative(2.125f, 0.875f)
            close()
            // 中心圆环外缘
            moveToRelative(7.1875f, -3.3125f)
            quadTo(16.5f, 14.375f, 16.5f, 12.5f)
            reflectiveQuadToRelative(-1.3125f, -3.1875f)
            quadTo(13.875f, 8f, 12f, 8f)
            reflectiveQuadToRelative(-3.1875f, 1.3125f)
            quadTo(7.5f, 10.625f, 7.5f, 12.5f)
            reflectiveQuadToRelative(1.3125f, 3.1875f)
            quadTo(10.125f, 17f, 12f, 17f)
            reflectiveQuadToRelative(3.1875f, -1.3125f)
            close()
            // 圆环内缘（反向绕行走 NonZero 挖空成环）
            moveTo(12f, 15f)
            quadToRelative(-1.05f, 0f, -1.775f, -0.725f)
            reflectiveQuadToRelative(-0.725f, -1.775f)
            quadToRelative(0f, -1.05f, 0.725f, -1.775f)
            reflectiveQuadToRelative(1.775f, -0.725f)
            quadToRelative(1.05f, 0f, 1.775f, 0.725f)
            reflectiveQuadToRelative(0.725f, 1.775f)
            quadToRelative(0f, 1.05f, -0.725f, 1.775f)
            reflectiveQuadToRelative(-1.775f, 0.725f)
            close()
            // 顶部小圆点
            moveToRelative(0f, -7.5f)
            quadToRelative(0.425f, 0f, 0.7125f, -0.2875f)
            reflectiveQuadTo(13f, 6.5f)
            quadToRelative(0f, -0.425f, -0.2875f, -0.7125f)
            reflectiveQuadTo(12f, 5.5f)
            quadToRelative(-0.425f, 0f, -0.7125f, 0.2875f)
            reflectiveQuadTo(11f, 6.5f)
            quadToRelative(0f, 0.425f, 0.2875f, 0.7125f)
            reflectiveQuadTo(12f, 7.5f)
            close()
            // 源 SVG 尾部退化子路径（无渲染，忠实保留）
            moveToRelative(0f, 5f)
            close()
        }
    }.build()
}
