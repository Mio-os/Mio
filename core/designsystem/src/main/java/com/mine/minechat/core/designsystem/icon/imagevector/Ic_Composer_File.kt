package com.mine.minechat.core.designsystem.icon.imagevector

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import com.mine.minechat.core.designsystem.theme.Dimens

internal val Ic_Composer_File: ImageVector by lazy {
    ImageVector.Builder(
        name = "Ic_Composer_File",
        defaultWidth = Dimens.iconMedium,
        defaultHeight = Dimens.iconMedium,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(fill = SolidColor(Color.Black)) {
            // 文件夹外框
            moveTo(4f, 20f)
            quadToRelative(-0.825f, 0f, -1.4125f, -0.5875f)
            reflectiveQuadTo(2f, 18f)
            verticalLineToRelative(-12f)
            quadToRelative(0f, -0.825f, 0.5875f, -1.4125f)
            reflectiveQuadTo(4f, 4f)
            horizontalLineToRelative(6f)
            lineToRelative(2f, 2f)
            horizontalLineToRelative(8f)
            quadToRelative(0.825f, 0f, 1.4125f, 0.5875f)
            reflectiveQuadTo(22f, 8f)
            verticalLineToRelative(10f)
            quadToRelative(0f, 0.825f, -0.5875f, 1.4125f)
            reflectiveQuadTo(20f, 20f)
            horizontalLineTo(4f)
            close()
            // 内框挖空（折角）
            moveToRelative(0f, -2f)
            horizontalLineToRelative(16f)
            verticalLineToRelative(-10f)
            horizontalLineTo(11.175f)
            lineToRelative(-2f, -2f)
            horizontalLineTo(4f)
            verticalLineToRelative(12f)
            close()
            // 折角消退线（Material 源的退化线）
            moveToRelative(0f, 0f)
            verticalLineToRelative(-12f)
            verticalLineToRelative(12f)
            close()
        }
    }.build()
}