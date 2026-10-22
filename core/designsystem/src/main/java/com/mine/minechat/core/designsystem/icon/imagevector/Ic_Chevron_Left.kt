package com.mine.minechat.core.designsystem.icon.imagevector

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import com.mine.minechat.core.designsystem.theme.Dimens

/** 左向尖角（chevron_left）：Ic_Chevron_Right 的水平镜像（x → 24-x），返回按钮用。 */
internal val Ic_Chevron_Left: ImageVector by lazy {
    ImageVector.Builder(
        name = "Ic_Chevron_Left",
        defaultWidth = Dimens.iconMedium,
        defaultHeight = Dimens.iconMedium,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(fill = SolidColor(Color.Black)) {
            moveTo(14f, 6f)
            lineTo(15.41f, 7.41f)
            lineTo(10.83f, 12f)
            lineTo(15.41f, 16.59f)
            lineTo(14f, 18f)
            lineTo(8f, 12f)
            close()
        }
    }.build()
}