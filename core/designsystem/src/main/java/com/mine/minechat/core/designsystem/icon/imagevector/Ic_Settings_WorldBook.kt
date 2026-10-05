package com.mine.minechat.core.designsystem.icon.imagevector

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import com.mine.minechat.core.designsystem.theme.Dimens

// 世界书（摊开的书：左右两页 + 中缝）：描边风格，对标 MR 设置页 Book03
internal val Ic_Settings_WorldBook: ImageVector by lazy {
    ImageVector.Builder(
        name = "Ic_Settings_WorldBook",
        defaultWidth = Dimens.iconMedium,
        defaultHeight = Dimens.iconMedium,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.5f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            // 左页（内上角沿页缘外翻到书口，再垂直到页脚收回中缝底部）
            moveTo(12f, 6.8f)
            curveTo(10.4f, 5.4f, 8.4f, 4.7f, 6f, 4.7f)
            curveTo(5f, 4.7f, 4.2f, 4.9f, 3.5f, 5.2f)
            lineTo(3.5f, 17.8f)
            curveTo(4.2f, 17.5f, 5f, 17.3f, 6f, 17.3f)
            curveTo(8.4f, 17.3f, 10.4f, 18f, 12f, 19.4f)
            // 右页（镜像）
            moveTo(12f, 6.8f)
            curveTo(13.6f, 5.4f, 15.6f, 4.7f, 18f, 4.7f)
            curveTo(19f, 4.7f, 19.8f, 4.9f, 20.5f, 5.2f)
            lineTo(20.5f, 17.8f)
            curveTo(19.8f, 17.5f, 19f, 17.3f, 18f, 17.3f)
            curveTo(15.6f, 17.3f, 13.6f, 18f, 12f, 19.4f)
            // 中缝
            moveTo(12f, 6.8f)
            lineTo(12f, 19.4f)
        }
    }.build()
}
