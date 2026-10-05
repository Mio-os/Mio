package com.mine.minechat.core.designsystem.icon.imagevector

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import com.mine.minechat.core.designsystem.theme.Dimens

// 聊天·工具（扳手），描边风格（对齐 MR 工具步骤图标；骨架期统一用此扳手占位）
internal val Ic_Chat_Tool: ImageVector by lazy {
    ImageVector.Builder(
        name = "Ic_Chat_Tool",
        defaultWidth = Dimens.iconMedium,
        defaultHeight = Dimens.iconMedium,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 2f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(14.7f, 6.3f)
            arcTo(1f, 1f, 0f, false, false, 14.7f, 7.7f)
            lineTo(16.3f, 9.3f)
            arcTo(1f, 1f, 0f, false, false, 17.7f, 9.3f)
            lineTo(21.47f, 5.53f)
            arcTo(6f, 6f, 0f, false, true, 13.53f, 13.47f)
            lineTo(6.62f, 20.38f)
            arcTo(2.12f, 2.12f, 0f, false, true, 3.62f, 17.38f)
            lineTo(10.53f, 10.47f)
            arcTo(6f, 6f, 0f, false, true, 18.47f, 2.53f)
            close()
        }
    }.build()
}