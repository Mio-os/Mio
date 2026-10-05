package com.mine.minechat.core.designsystem.icon.imagevector

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import com.mine.minechat.core.designsystem.theme.Dimens

// 模型标签·文本模态（大 T 小 T）：design/SVG/tag_text.svg，Material Symbols 960 画布缩至 24
internal val Ic_Model_TagText: ImageVector by lazy {
    ImageVector.Builder(
        name = "Ic_Model_TagText",
        defaultWidth = Dimens.iconMedium,
        defaultHeight = Dimens.iconMedium,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(fill = SolidColor(Color.Black)) {
            moveTo(7f, 20f)
            verticalLineTo(7f)
            horizontalLineTo(2f)
            verticalLineTo(4f)
            horizontalLineTo(15f)
            verticalLineTo(7f)
            horizontalLineTo(10f)
            verticalLineTo(20f)
            horizontalLineTo(7f)
            close()
            moveTo(16f, 20f)
            verticalLineTo(12f)
            horizontalLineTo(13f)
            verticalLineTo(9f)
            horizontalLineTo(22f)
            verticalLineTo(12f)
            horizontalLineTo(19f)
            verticalLineTo(20f)
            horizontalLineTo(16f)
            close()
        }
    }.build()
}
