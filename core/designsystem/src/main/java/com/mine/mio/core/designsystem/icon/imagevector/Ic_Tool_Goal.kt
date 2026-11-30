package com.mine.mio.core.designsystem.icon.imagevector

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import com.mine.mio.core.designsystem.theme.Dimens

// 工具·长期目标（同心靶心，24×24 线性风格）
internal val Ic_Tool_Goal: ImageVector by lazy {
    ImageVector.Builder(
        name = "Ic_Tool_Goal",
        defaultWidth = Dimens.iconMedium,
        defaultHeight = Dimens.iconMedium,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.8f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            // 外环
            moveTo(12f, 3f)
            arcToRelative(9f, 9f, 0f, true, true, 0f, 18f)
            arcToRelative(9f, 9f, 0f, true, true, 0f, -18f)
            // 内环
            moveTo(12f, 7.5f)
            arcToRelative(4.5f, 4.5f, 0f, true, true, 0f, 9f)
            arcToRelative(4.5f, 4.5f, 0f, true, true, 0f, -9f)
        }
        path(fill = SolidColor(Color.Black)) {
            moveTo(12f, 10.6f)
            arcToRelative(1.4f, 1.4f, 0f, true, true, 0f, 2.8f)
            arcToRelative(1.4f, 1.4f, 0f, true, true, 0f, -2.8f)
        }
    }.build()
}
