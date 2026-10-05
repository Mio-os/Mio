package com.mine.minechat.core.designsystem.icon.imagevector

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import com.mine.minechat.core.designsystem.theme.Dimens

internal val Ic_Composer_Camera: ImageVector by lazy {
    ImageVector.Builder(
        name = "Ic_Composer_Camera",
        defaultWidth = Dimens.iconMedium,
        defaultHeight = Dimens.iconMedium,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(fill = SolidColor(Color.Black)) {
            // 镜头外圈
            moveTo(12f, 17.5f)
            quadToRelative(1.875f, 0f, 3.1875f, -1.3125f)
            reflectiveQuadTo(16.5f, 13f)
            quadToRelative(0f, -1.875f, -1.3125f, -3.1875f)
            reflectiveQuadTo(12f, 8.5f)
            quadToRelative(-1.875f, 0f, -3.1875f, 1.3125f)
            reflectiveQuadTo(7.5f, 13f)
            quadToRelative(0f, 1.875f, 1.3125f, 3.1875f)
            reflectiveQuadTo(12f, 17.5f)
            close()
            // 镜头内圈（玻璃）
            moveToRelative(0f, -2f)
            quadToRelative(-1.05f, 0f, -1.775f, -0.725f)
            reflectiveQuadToRelative(-0.725f, -1.775f)
            quadToRelative(0f, -1.05f, 0.725f, -1.775f)
            reflectiveQuadToRelative(1.775f, -0.725f)
            quadToRelative(1.05f, 0f, 1.775f, 0.725f)
            reflectiveQuadToRelative(0.725f, 1.775f)
            quadToRelative(0f, 1.05f, -0.725f, 1.775f)
            reflectiveQuadToRelative(-1.775f, 0.725f)
            close()
            // 机身外框
            moveTo(4f, 21f)
            quadToRelative(-0.825f, 0f, -1.4125f, -0.5875f)
            reflectiveQuadTo(2f, 19f)
            verticalLineToRelative(-12f)
            quadToRelative(0f, -0.825f, 0.5875f, -1.4125f)
            reflectiveQuadTo(4f, 5f)
            horizontalLineToRelative(3.15f)
            lineToRelative(1.85f, -2f)
            horizontalLineToRelative(6f)
            lineToRelative(1.85f, 2f)
            horizontalLineToRelative(3.15f)
            quadToRelative(0.825f, 0f, 1.4125f, 0.5875f)
            reflectiveQuadTo(22f, 7f)
            verticalLineToRelative(12f)
            quadToRelative(0f, 0.825f, -0.5875f, 1.4125f)
            reflectiveQuadTo(20f, 21f)
            horizontalLineTo(4f)
            close()
            // 机身内挖空
            moveToRelative(0f, -2f)
            horizontalLineToRelative(16f)
            verticalLineToRelative(-12f)
            horizontalLineTo(15.95f)
            lineToRelative(-1.825f, -2f)
            horizontalLineTo(9.875f)
            lineToRelative(-1.825f, 2f)
            horizontalLineTo(4f)
            verticalLineToRelative(12f)
            close()
            // 镜头中心点（挖孔）
            moveToRelative(8f, -6f)
            close()
        }
    }.build()
}