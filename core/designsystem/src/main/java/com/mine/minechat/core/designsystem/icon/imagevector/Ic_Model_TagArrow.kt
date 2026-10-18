package com.mine.minechat.core.designsystem.icon.imagevector

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import com.mine.minechat.core.designsystem.theme.Dimens

// 模型标签·模态指向右箭（轻量 chevron，2026-10-18 用户拍板替换旧实心三角——实心笨重）：
// design/SVG/right.svg（Material Symbols chevron_right），960 画布缩至 24 原比例不放大
internal val Ic_Model_TagArrow: ImageVector by lazy {
    ImageVector.Builder(
        name = "Ic_Model_TagArrow",
        defaultWidth = Dimens.iconMedium,
        defaultHeight = Dimens.iconMedium,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(fill = SolidColor(Color.Black)) {
            moveTo(12.6f, 12f)
            lineTo(8f, 7.4f)
            lineTo(9.4f, 6f)
            lineTo(15.4f, 12f)
            lineTo(9.4f, 18f)
            lineTo(8f, 16.6f)
            lineTo(12.6f, 12f)
            close()
        }
    }.build()
}
