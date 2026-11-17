package com.mine.minechat.core.designsystem.icon.imagevector

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import com.mine.minechat.core.designsystem.theme.Dimens

// 上下文压缩：三条逐行缩短的圆头文本线。
internal val Ic_Settings_ContextCompress: ImageVector by lazy {
    ImageVector.Builder(
        name = "Ic_Settings_ContextCompress",
        defaultWidth = Dimens.iconMedium,
        defaultHeight = Dimens.iconMedium,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(stroke = SolidColor(Color.Black), strokeLineWidth = 2f, strokeLineCap = StrokeCap.Round) {
            moveTo(3f, 7f)
            horizontalLineTo(21f)
            moveTo(3f, 12f)
            horizontalLineTo(16f)
            moveTo(3f, 17f)
            horizontalLineTo(11f)
        }
    }.build()
}
