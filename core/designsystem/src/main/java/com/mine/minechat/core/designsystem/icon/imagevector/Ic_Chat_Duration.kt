package com.mine.minechat.core.designsystem.icon.imagevector

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import com.mine.minechat.core.designsystem.theme.Dimens

// 聊天·耗时（钟表），描边风格
internal val Ic_Chat_Duration: ImageVector by lazy {
    ImageVector.Builder(
        name = "Ic_Chat_Duration",
        defaultWidth = Dimens.iconMedium,
        defaultHeight = Dimens.iconMedium,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        // 外圆（四段三次贝塞尔近似，k≈0.5523）
        path(
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 2f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(12f, 4f)
            curveTo(16.418f, 4f, 20f, 7.582f, 20f, 12f)
            curveTo(20f, 16.418f, 16.418f, 20f, 12f, 20f)
            curveTo(7.582f, 20f, 4f, 16.418f, 4f, 12f)
            curveTo(4f, 7.582f, 7.582f, 4f, 12f, 4f)
            close()
        }
        // 指针
        path(
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 2f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(12f, 8f)
            lineTo(12f, 12f)
            lineTo(15f, 14f)
        }
    }.build()
}