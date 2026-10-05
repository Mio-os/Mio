package com.mine.minechat.core.designsystem.icon.imagevector

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import com.mine.minechat.core.designsystem.theme.Dimens

// 停止方块圆角半径（24 视口单位）：M3 rounded 风格标准圆度（2026-09-19 用户明令加圆角）。
// 圆角用 SVG 风格 arcTo(rx, ry, theta, isMoreThanHalf, isPositiveArc, x1, y1) 画 90° 真圆弧
//（与 Ic_Chat_Tool/Ic_More_Vertical 同手法；addRoundRect/quadraticBezierTo/arcTo(Rect) 在
// ui-graphics 1.13.0-alpha01 均不可用，编译报错实证）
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