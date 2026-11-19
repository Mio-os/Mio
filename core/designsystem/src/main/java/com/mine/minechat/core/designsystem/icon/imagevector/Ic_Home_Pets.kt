package com.mine.minechat.core.designsystem.icon.imagevector

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import com.mine.minechat.core.designsystem.theme.Dimens

// 桌宠（爪印线稿）：4 枚独立圆趾 + 底部掌垫中心线描边，避免内缩裁切导致小尺寸糊成黑点
internal val Ic_Home_Pets: ImageVector by lazy {
    ImageVector.Builder(
        name = "Ic_Home_Pets",
        defaultWidth = Dimens.iconMedium,
        defaultHeight = Dimens.iconMedium,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        val stroke = SolidColor(Color.Black)
        toeCircle(cx = 4.8f, cy = 10.6f, r = 2.0f, stroke = stroke)
        toeCircle(cx = 9.2f, cy = 6.2f, r = 2.1f, stroke = stroke)
        toeCircle(cx = 14.8f, cy = 6.2f, r = 2.1f, stroke = stroke)
        toeCircle(cx = 19.2f, cy = 10.6f, r = 2.0f, stroke = stroke)
        path(
            fill = null,
            stroke = stroke,
            strokeLineWidth = 1.9f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(12f, 11.8f)
            curveTo(14.6f, 11.8f, 17.3f, 14.3f, 17.9f, 16.8f)
            curveTo(18.4f, 18.6f, 17.3f, 20.2f, 15.3f, 20.2f)
            curveTo(14.2f, 20.2f, 13.3f, 19.65f, 12f, 19.65f)
            curveTo(10.7f, 19.65f, 9.8f, 20.2f, 8.7f, 20.2f)
            curveTo(6.7f, 20.2f, 5.6f, 18.6f, 6.1f, 16.8f)
            curveTo(6.7f, 14.3f, 9.4f, 11.8f, 12f, 11.8f)
            close()
        }
    }.build()
}

private fun ImageVector.Builder.toeCircle(
    cx: Float,
    cy: Float,
    r: Float,
    stroke: SolidColor,
) {
    path(
        fill = null,
        stroke = stroke,
        strokeLineWidth = 1.85f,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round,
    ) {
        moveTo(cx - r, cy)
        arcTo(r, r, 0f, isMoreThanHalf = true, isPositiveArc = true, cx + r, cy)
        arcTo(r, r, 0f, isMoreThanHalf = true, isPositiveArc = true, cx - r, cy)
        close()
    }
}
