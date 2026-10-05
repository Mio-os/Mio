package com.mine.minechat.core.designsystem.icon.imagevector

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import com.mine.minechat.core.designsystem.theme.Dimens

// 聊天文本 chat：圆角气泡 + 两行文字（design/SVG/chat.svg，Material Symbols 960 画布缩至 24）
internal val Ic_Chat_Text: ImageVector by lazy {
    ImageVector.Builder(
        name = "Ic_Chat_Text",
        defaultWidth = Dimens.iconMedium,
        defaultHeight = Dimens.iconMedium,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(fill = SolidColor(Color.Black)) {
            moveTo(6f, 14f)
            horizontalLineToRelative(8f)
            verticalLineToRelative(-2f)
            horizontalLineTo(6f)
            verticalLineToRelative(2f)
            close()
            moveToRelative(0f, -3f)
            horizontalLineToRelative(12f)
            verticalLineToRelative(-2f)
            horizontalLineTo(6f)
            verticalLineToRelative(2f)
            close()
            moveToRelative(0f, -3f)
            horizontalLineToRelative(12f)
            verticalLineToRelative(-2f)
            horizontalLineTo(6f)
            verticalLineToRelative(2f)
            close()
            moveTo(2f, 22f)
            verticalLineToRelative(-18f)
            quadToRelative(0f, -0.825f, 0.5875f, -1.4125f)
            reflectiveQuadTo(4f, 2f)
            horizontalLineToRelative(16f)
            quadToRelative(0.825f, 0f, 1.4125f, 0.5875f)
            reflectiveQuadTo(22f, 4f)
            verticalLineToRelative(12f)
            quadToRelative(0f, 0.825f, -0.5875f, 1.4125f)
            reflectiveQuadTo(20f, 18f)
            horizontalLineTo(6f)
            lineTo(2f, 22f)
            close()
            moveToRelative(3.15f, -6f)
            horizontalLineToRelative(14.85f)
            verticalLineToRelative(-12f)
            horizontalLineTo(4f)
            verticalLineToRelative(13.125f)
            lineToRelative(1.15f, -1.125f)
            close()
            moveToRelative(-1.15f, 0f)
            verticalLineToRelative(-12f)
            verticalLineToRelative(12f)
            close()
        }
    }.build()
}
