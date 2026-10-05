package com.mine.minechat.core.designsystem.icon.imagevector

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import com.mine.minechat.core.designsystem.theme.Dimens

/** 提供商卡片右上角拖动把手（3 列 × 2 行圆点，共 6 点，横向）。 */
internal val Ic_Provider_Drag: ImageVector by lazy {
    ImageVector.Builder(
        name = "Ic_Provider_Drag",
        defaultWidth = Dimens.iconMedium,
        defaultHeight = Dimens.iconMedium,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(fill = SolidColor(Color.Black)) {
            fun dot(cx: Float, cy: Float) {
                val r = 1.8f
                moveTo(cx - r, cy)
                arcTo(r, r, 0f, isMoreThanHalf = false, isPositiveArc = true, cx + r, cy)
                arcTo(r, r, 0f, isMoreThanHalf = false, isPositiveArc = true, cx - r, cy)
                close()
            }
            dot(5f, 9f)
            dot(12f, 9f)
            dot(19f, 9f)
            dot(5f, 15f)
            dot(12f, 15f)
            dot(19f, 15f)
        }
    }.build()
}