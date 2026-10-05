package com.mine.minechat.core.designsystem.icon.imagevector

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import com.mine.minechat.core.designsystem.theme.Dimens

// 模型标签·模态指向右箭（实心三角）：design/SVG/right.svg，Material Symbols 960 画布缩至 24 后
// 再绕中心 (12,12) 等比 ×1.2（用户修订：×1.6 偏大改 1.2）——草稿三角仅占 viewport 5×10，
// 原比例 16dp 盒下实三角不足 4dp 宽；放大后高 12/24，形状仍取草稿
internal val Ic_Model_TagArrow: ImageVector by lazy {
    ImageVector.Builder(
        name = "Ic_Model_TagArrow",
        defaultWidth = Dimens.iconMedium,
        defaultHeight = Dimens.iconMedium,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(fill = SolidColor(Color.Black)) {
            moveTo(9.6f, 18f)
            verticalLineTo(6f)
            lineTo(15.6f, 12f)
            close()
        }
    }.build()
}
