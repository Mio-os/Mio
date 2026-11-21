package com.mine.minechat.core.designsystem.icon.imagevector

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import com.mine.minechat.core.designsystem.theme.Dimens

// 设置·功能（分档滑块）：三条横向档位 + 方形滑块，填充风格（Material Symbols）
internal val Ic_Settings_Feature: ImageVector by lazy {
    ImageVector.Builder(
        name = "Ic_Settings_Feature",
        defaultWidth = Dimens.iconMedium,
        defaultHeight = Dimens.iconMedium,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(fill = SolidColor(Color.Black)) {
            // 主轮廓：三条横向档位，经竖直连杆上下连通
            moveTo(15f, 21f)
            verticalLineToRelative(-3f)
            horizontalLineTo(11f)
            verticalLineToRelative(-10f)
            horizontalLineToRelative(-2f)
            verticalLineToRelative(3f)
            horizontalLineTo(2f)
            verticalLineToRelative(-8f)
            horizontalLineToRelative(7f)
            verticalLineToRelative(3f)
            horizontalLineToRelative(6f)
            verticalLineToRelative(-3f)
            horizontalLineToRelative(7f)
            verticalLineToRelative(8f)
            horizontalLineTo(15f)
            verticalLineToRelative(-3f)
            horizontalLineToRelative(-2f)
            verticalLineToRelative(8f)
            horizontalLineToRelative(2f)
            verticalLineToRelative(-3f)
            horizontalLineToRelative(7f)
            verticalLineToRelative(8f)
            horizontalLineTo(15f)
            close()
            // 左侧档位连杆 + 滑块
            moveTo(4f, 5f)
            verticalLineToRelative(4f)
            verticalLineToRelative(-4f)
            close()
            // 右侧下档连杆
            moveToRelative(13f, 10f)
            verticalLineToRelative(4f)
            verticalLineToRelative(-4f)
            close()
            // 右侧上档连杆
            moveToRelative(0f, -10f)
            verticalLineToRelative(4f)
            verticalLineToRelative(-4f)
            close()
            // 右侧上档滑块（方形）
            moveToRelative(0f, 4f)
            horizontalLineToRelative(3f)
            verticalLineToRelative(-4f)
            horizontalLineTo(17f)
            verticalLineToRelative(4f)
            close()
            // 右侧下档滑块（方形）
            moveToRelative(0f, 10f)
            horizontalLineToRelative(3f)
            verticalLineToRelative(-4f)
            horizontalLineTo(17f)
            verticalLineToRelative(4f)
            close()
            // 左侧档位滑块（方形）
            moveTo(4f, 9f)
            horizontalLineToRelative(3f)
            verticalLineToRelative(-4f)
            horizontalLineTo(4f)
            verticalLineToRelative(4f)
            close()
        }
    }.build()
}