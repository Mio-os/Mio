package com.mine.minechat.core.designsystem.icon.imagevector

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import com.mine.minechat.core.designsystem.theme.Dimens

// 后台中心图标（三层堆叠），源 design/SVG/task.svg；填充形、天然满足 24 栅格，不需归一化
internal val Ic_Chat_Task: ImageVector by lazy {
    ImageVector.Builder(
        name = "Ic_Chat_Task",
        defaultWidth = Dimens.iconMedium,
        defaultHeight = Dimens.iconMedium,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(fill = SolidColor(Color.Black)) {
            moveTo(12f, 14f)
            lineTo(1f, 8f)
            lineTo(12f, 2f)
            lineTo(23f, 8f)
            lineTo(12f, 14f)
            close()
            moveTo(12f, 18f)
            lineTo(1.58f, 12.33f)
            lineTo(3.68f, 11.18f)
            lineTo(12f, 15.73f)
            lineTo(20.33f, 11.18f)
            lineTo(22.43f, 12.33f)
            lineTo(12f, 18f)
            close()
            moveTo(12f, 22f)
            lineTo(1.58f, 16.33f)
            lineTo(3.68f, 15.18f)
            lineTo(12f, 19.73f)
            lineTo(20.33f, 15.18f)
            lineTo(22.43f, 16.33f)
            lineTo(12f, 22f)
            close()
            moveTo(12f, 11.72f)
            lineTo(18.83f, 8f)
            lineTo(12f, 4.27f)
            lineTo(5.18f, 8f)
            lineTo(12f, 11.73f)
            close()
            moveTo(12f, 8f)
            close()
        }
    }.build()
}
