package com.mine.minechat.core.designsystem.icon.imagevector

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import com.mine.minechat.core.designsystem.theme.Dimens

// 助手（圆脸 + 双眼）：描边风格
internal val Ic_Settings_Assistant: ImageVector by lazy {
    ImageVector.Builder(
        name = "Ic_Settings_Assistant",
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
            // 头：圆（半径 10，圆心 (12, 12)）
            moveTo(12f, 2f)
            curveTo(17.5228f, 2f, 22f, 6.4772f, 22f, 12f)
            curveTo(22f, 17.5228f, 17.5228f, 22f, 12f, 22f)
            curveTo(6.4772f, 22f, 2f, 17.5228f, 2f, 12f)
            curveTo(2f, 6.4772f, 6.4772f, 2f, 12f, 2f)
            close()
            // 左眼（小圆 + 居中竖线）
            moveTo(8.75f, 8.75f)
            curveTo(8.75f, 8.33579f, 8.58211f, 8f, 8.375f, 8f)
            curveTo(8.16789f, 8f, 8f, 8.33579f, 8f, 8.75f)
            curveTo(8f, 9.16421f, 8.16789f, 9.5f, 8.375f, 9.5f)
            curveTo(8.58211f, 9.5f, 8.75f, 9.16421f, 8.75f, 8.75f)
            close()
            moveTo(8.375f, 8.387f)
            lineTo(8.375f, 8.91649f)
            // 右眼（小圆 + 居中竖线）
            moveTo(16f, 8.75f)
            curveTo(16f, 8.33579f, 15.8321f, 8f, 15.625f, 8f)
            curveTo(15.4179f, 8f, 15.25f, 8.33579f, 15.25f, 8.75f)
            curveTo(15.25f, 9.16421f, 15.4179f, 9.5f, 15.625f, 9.5f)
            curveTo(15.8321f, 9.5f, 16f, 9.16421f, 16f, 8.75f)
            close()
            moveTo(15.625f, 8.387f)
            lineTo(15.625f, 8.91649f)
        }
    }.build()
}