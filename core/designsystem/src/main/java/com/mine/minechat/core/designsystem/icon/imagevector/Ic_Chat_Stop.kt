package com.mine.minechat.core.designsystem.icon.imagevector

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import com.mine.minechat.core.designsystem.theme.Dimens

// 停止方块圆角半径（24 视口单位）：M3 rounded 风格标准圆度；圆弧用 arcTo 画
private const val stopSquareCornerRadius = 2f

internal val Ic_Chat_Stop: ImageVector by lazy {
    val r = stopSquareCornerRadius
    ImageVector.Builder(
        name = "Ic_Chat_Stop",
        defaultWidth = Dimens.iconMedium,
        defaultHeight = Dimens.iconMedium,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(fill = SolidColor(Color.Black)) {
            moveTo(6f + r, 6f)
            lineTo(18f - r, 6f)
            arcTo(r, r, 0f, false, true, 18f, 6f + r) // 右上
            lineTo(18f, 18f - r)
            arcTo(r, r, 0f, false, true, 18f - r, 18f) // 右下
            lineTo(6f + r, 18f)
            arcTo(r, r, 0f, false, true, 6f, 18f - r) // 左下
            lineTo(6f, 6f + r)
            arcTo(r, r, 0f, false, true, 6f + r, 6f) // 左上
            close()
        }
    }.build()
}