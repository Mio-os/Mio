package com.mine.minechat.core.designsystem.icon.imagevector

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import com.mine.minechat.core.designsystem.theme.Dimens

// 设置·UI（界面）：圆角屏幕外框 + 顶部标题栏，填充风格（Material Symbols）
internal val Ic_Settings_Ui: ImageVector by lazy {
    ImageVector.Builder(
        name = "Ic_Settings_Ui",
        defaultWidth = Dimens.iconMedium,
        defaultHeight = Dimens.iconMedium,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(fill = SolidColor(Color.Black)) {
            // 顶部标题栏（实心横条）
            moveTo(6f, 17f)
            horizontalLineToRelative(12f)
            verticalLineToRelative(-3f)
            horizontalLineTo(6f)
            verticalLineToRelative(3f)
            close()
            // 圆角屏幕外框（外轮廓）
            moveToRelative(-2f, 3f)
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
            // 屏幕内框（与外框反向，挖出边框厚度，屏幕区域镂空）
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