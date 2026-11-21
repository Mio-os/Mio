package com.mine.minechat.core.designsystem.icon.imagevector

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import com.mine.minechat.core.designsystem.theme.Dimens

internal val Ic_Composer_Image: ImageVector by lazy {
    ImageVector.Builder(
        name = "Ic_Composer_Image",
        defaultWidth = Dimens.iconMedium,
        defaultHeight = Dimens.iconMedium,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(fill = SolidColor(Color.Black)) {
            // 外框
            moveTo(5f, 21f)
            quadToRelative(-0.825f, 0f, -1.4125f, -0.5875f)
            reflectiveQuadTo(3f, 19f)
            verticalLineToRelative(-14f)
            quadToRelative(0f, -0.825f, 0.5875f, -1.4125f)
            reflectiveQuadTo(5f, 3f)
            horizontalLineToRelative(14f)
            quadToRelative(0.825f, 0f, 1.4125f, 0.5875f)
            reflectiveQuadTo(21f, 5f)
            verticalLineToRelative(14f)
            quadToRelative(0f, 0.825f, -0.5875f, 1.4125f)
            reflectiveQuadTo(19f, 21f)
            horizontalLineTo(5f)
            close()
            // 内框挖空
            moveToRelative(0f, -2f)
            horizontalLineToRelative(14f)
            verticalLineToRelative(-14f)
            horizontalLineTo(5f)
            verticalLineToRelative(14f)
            close()
            // 山形图案
            moveToRelative(1f, -2f)
            horizontalLineToRelative(12f)
            lineTo(14.25f, 12f)
            lineTo(11.25f, 16f)
            lineToRelative(-2.25f, -3f)
            lineToRelative(-3f, 4f)
            close()
            // 右上角闪光标记（Material 源的退化线，evenodd 语义）
            moveToRelative(-1f, 2f)
            verticalLineToRelative(-14f)
            verticalLineToRelative(14f)
            close()
        }
    }.build()
}