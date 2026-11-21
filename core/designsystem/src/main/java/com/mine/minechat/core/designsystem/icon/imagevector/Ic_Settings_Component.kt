package com.mine.minechat.core.designsystem.icon.imagevector

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import com.mine.minechat.core.designsystem.theme.Dimens

// 设置·组件（九宫格 grid_view）：四角方块 + 菱形，填充风格（Material Symbols）
internal val Ic_Settings_Component: ImageVector by lazy {
    ImageVector.Builder(
        name = "Ic_Settings_Component",
        defaultWidth = Dimens.iconMedium,
        defaultHeight = Dimens.iconMedium,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(fill = SolidColor(Color.Black)) {
            // 右上菱形
            moveTo(16.65f, 13f)
            lineTo(11f, 7.35f)
            lineToRelative(5.65f, -5.65f)
            lineToRelative(5.65f, 5.65f)
            lineToRelative(-5.65f, 5.65f)
            close()
            // 左上方块
            moveToRelative(-13.65f, -2f)
            verticalLineToRelative(-8f)
            horizontalLineToRelative(8f)
            verticalLineToRelative(8f)
            horizontalLineTo(3f)
            close()
            // 右下方块
            moveToRelative(10f, 10f)
            verticalLineToRelative(-8f)
            horizontalLineToRelative(8f)
            verticalLineToRelative(8f)
            horizontalLineTo(13f)
            close()
            // 左下大方块
            moveToRelative(-10f, 0f)
            verticalLineToRelative(-8f)
            horizontalLineToRelative(8f)
            verticalLineToRelative(8f)
            horizontalLineTo(3f)
            close()
            // 中间方块
            moveToRelative(2f, -12f)
            horizontalLineToRelative(4f)
            verticalLineToRelative(-4f)
            horizontalLineTo(5f)
            verticalLineToRelative(4f)
            close()
            // 中右菱形
            moveToRelative(11.675f, 1.2f)
            lineToRelative(2.825f, -2.825f)
            lineToRelative(-2.825f, -2.825f)
            lineToRelative(-2.825f, 2.825f)
            lineToRelative(2.825f, 2.825f)
            close()
            // 中下方块
            moveToRelative(-1.675f, 8.8f)
            horizontalLineToRelative(4f)
            verticalLineToRelative(-4f)
            horizontalLineTo(15f)
            verticalLineToRelative(4f)
            close()
            // 中下方块（左）
            moveToRelative(-10f, 0f)
            horizontalLineToRelative(4f)
            verticalLineToRelative(-4f)
            horizontalLineTo(5f)
            verticalLineToRelative(4f)
            close()
            moveToRelative(4f, -10f)
            close()
            moveToRelative(4.85f, -1.625f)
            close()
            moveTo(9f, 15f)
            close()
            moveToRelative(6f, 0f)
            close()
        }
    }.build()
}