package com.mine.minechat.core.designsystem.icon.imagevector

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import com.mine.minechat.core.designsystem.theme.Dimens

// 主页 home：房子轮廓（尖顶屋顶 + 两侧墙体 + 中间门下凹）（design/SVG/home.svg，Material Symbols 960 画布缩至 24）
internal val Ic_Home_Tab: ImageVector by lazy {
    ImageVector.Builder(
        name = "Ic_Home_Tab",
        defaultWidth = Dimens.iconMedium,
        defaultHeight = Dimens.iconMedium,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(fill = SolidColor(Color.Black)) {
            moveTo(6f, 19f)
            horizontalLineToRelative(3f)
            verticalLineToRelative(-6f)
            horizontalLineToRelative(6f)
            verticalLineToRelative(6f)
            horizontalLineToRelative(3f)
            verticalLineToRelative(-9f)
            lineTo(12f, 5.5f)
            lineTo(6f, 10f)
            verticalLineToRelative(9f)
            close()
            moveToRelative(-2f, 2f)
            verticalLineToRelative(-12f)
            lineToRelative(8f, -6f)
            lineToRelative(8f, 6f)
            verticalLineToRelative(12f)
            horizontalLineTo(13f)
            verticalLineToRelative(-6f)
            horizontalLineToRelative(-2f)
            verticalLineToRelative(6f)
            horizontalLineTo(4f)
            close()
            moveToRelative(8f, -8.75f)
            close()
        }
    }.build()
}