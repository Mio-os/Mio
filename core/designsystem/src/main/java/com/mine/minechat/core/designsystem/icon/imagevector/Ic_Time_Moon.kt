package com.mine.minechat.core.designsystem.icon.imagevector

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import com.mine.minechat.core.designsystem.theme.Dimens

// 时间卡片·月亮（昼夜间夜滑块）：实心新月（双弧，原 SVG 0.68 倍中心缩放已烘焙进坐标）
// + 右上四角 sparkle（不随缩放，与 demo 一致）。来源 design/demo/time.html 主卡片图标。
internal val Ic_Time_Moon: ImageVector by lazy {
    ImageVector.Builder(
        name = "Ic_Time_Moon",
        defaultWidth = Dimens.iconMedium,
        defaultHeight = Dimens.iconMedium,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(fill = SolidColor(Color.Black)) {
            moveTo(18.12f, 12.537f)
            arcTo(6.12f, 6.12f, 0f, isMoreThanHalf = true, isPositiveArc = true, 11.463f, 5.88f)
            arcTo(4.76f, 4.76f, 0f, isMoreThanHalf = false, isPositiveArc = false, 18.12f, 12.537f)
            close()
        }
        path(fill = SolidColor(Color.Black)) {
            moveTo(19.6f, 5.1f)
            lineToRelative(0.62f, 1.55f)
            lineToRelative(1.55f, 0.62f)
            lineToRelative(-1.55f, 0.62f)
            lineToRelative(-0.62f, 1.55f)
            lineToRelative(-0.62f, -1.55f)
            lineToRelative(-1.55f, -0.62f)
            lineToRelative(1.55f, -0.62f)
            close()
        }
    }.build()
}
