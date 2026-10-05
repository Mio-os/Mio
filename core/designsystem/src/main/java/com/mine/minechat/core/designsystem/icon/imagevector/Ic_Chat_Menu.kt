package com.mine.minechat.core.designsystem.icon.imagevector

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import com.mine.minechat.core.designsystem.theme.Dimens

// 菜单（三条横线，首条短）：对齐 design/SVG/菜单.svg 的比例。
// 源 viewBox 为 Material Symbols 的 960 网格（0 -960 960 960），等比缩放到 24 视口。
internal val Ic_Chat_Menu: ImageVector by lazy {
    ImageVector.Builder(
        name = "Ic_Chat_Menu",
        defaultWidth = Dimens.iconMedium,
        defaultHeight = Dimens.iconMedium,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(fill = SolidColor(Color.Black)) {
            // 第一条（短，h480）
            moveTo(3f, 18f)
            lineTo(3f, 16f)
            lineTo(15f, 16f)
            lineTo(15f, 18f)
            close()
            // 第二条（长，h720）
            moveTo(3f, 13f)
            lineTo(3f, 11f)
            lineTo(21f, 11f)
            lineTo(21f, 13f)
            close()
            // 第三条（长，h720）
            moveTo(3f, 8f)
            lineTo(3f, 6f)
            lineTo(21f, 6f)
            lineTo(21f, 8f)
            close()
        }
    }.build()
}