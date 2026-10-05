package com.mine.minechat.core.designsystem.icon.imagevector

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import com.mine.minechat.core.designsystem.theme.Dimens

// 设置·渲染（叠层）：两块叠加的圆角矩形（后层大、前层偏移叠放），填充风格（Material Symbols）
internal val Ic_Settings_Render: ImageVector by lazy {
    ImageVector.Builder(
        name = "Ic_Settings_Render",
        defaultWidth = Dimens.iconMedium,
        defaultHeight = Dimens.iconMedium,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(fill = SolidColor(Color.Black)) {
            // 后层圆角矩形（底层）
            moveTo(4f, 22f)
            quadToRelative(-0.825f, 0f, -1.4125f, -0.5875f)
            reflectiveQuadTo(2f, 20f)
            verticalLineToRelative(-12f)
            quadToRelative(0f, -0.825f, 0.5875f, -1.4125f)
            reflectiveQuadTo(4f, 6f)
            horizontalLineToRelative(2f)
            verticalLineToRelative(-2f)
            quadToRelative(0f, -0.825f, 0.5875f, -1.4125f)
            reflectiveQuadTo(8f, 2f)
            horizontalLineToRelative(12f)
            quadToRelative(0.825f, 0f, 1.4125f, 0.5875f)
            reflectiveQuadTo(22f, 4f)
            verticalLineToRelative(12f)
            quadToRelative(0f, 0.825f, -0.5875f, 1.4125f)
            reflectiveQuadTo(20f, 18f)
            horizontalLineToRelative(-2f)
            verticalLineToRelative(2f)
            quadToRelative(0f, 0.825f, -0.5875f, 1.4125f)
            reflectiveQuadTo(16f, 22f)
            horizontalLineTo(4f)
            close()
            // 前层圆角矩形（上层，挖出偏移叠放）
            moveToRelative(4f, -6f)
            horizontalLineToRelative(12f)
            verticalLineToRelative(-12f)
            horizontalLineTo(8f)
            verticalLineToRelative(12f)
            close()
        }
    }.build()
}