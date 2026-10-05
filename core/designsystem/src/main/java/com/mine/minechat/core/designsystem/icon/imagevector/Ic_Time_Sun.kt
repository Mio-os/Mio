package com.mine.minechat.core.designsystem.icon.imagevector

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import com.mine.minechat.core.designsystem.theme.Dimens

// 时间卡片·太阳（昼夜间日滑块）：中心实心圆 r4.5 + 8 根圆头光芒（描边宽 1.7）。
// 来源 design/demo/time.html 主卡片图标。
internal val Ic_Time_Sun: ImageVector by lazy {
    ImageVector.Builder(
        name = "Ic_Time_Sun",
        defaultWidth = Dimens.iconMedium,
        defaultHeight = Dimens.iconMedium,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(fill = SolidColor(Color.Black)) {
            moveTo(7.5f, 12f)
            arcTo(4.5f, 4.5f, 0f, isMoreThanHalf = false, isPositiveArc = true, 16.5f, 12f)
            arcTo(4.5f, 4.5f, 0f, isMoreThanHalf = false, isPositiveArc = true, 7.5f, 12f)
            close()
        }
        path(
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.7f,
            strokeLineCap = StrokeCap.Round,
        ) {
            moveTo(12f, 1.9f)
            lineTo(12f, 3.9f)
            moveTo(12f, 20.1f)
            lineTo(12f, 22.1f)
            moveTo(1.9f, 12f)
            lineTo(3.9f, 12f)
            moveTo(20.1f, 12f)
            lineTo(22.1f, 12f)
            moveTo(4.9f, 4.9f)
            lineTo(6.3f, 6.3f)
            moveTo(17.7f, 17.7f)
            lineTo(19.1f, 19.1f)
            moveTo(4.9f, 19.1f)
            lineTo(6.3f, 17.7f)
            moveTo(17.7f, 6.3f)
            lineTo(19.1f, 4.9f)
        }
    }.build()
}
