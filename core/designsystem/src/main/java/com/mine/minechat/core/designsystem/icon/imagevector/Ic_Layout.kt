package com.mine.minechat.core.designsystem.icon.imagevector

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import com.mine.minechat.core.designsystem.theme.Dimens

// 布局（方框 + 左侧满高栏 + 右侧上下两块）：实心风格，Material Symbols layout，源 design/SVG/layout.svg
// （viewBox「0 -960 960 960」，fill 版）。由 design/svg_to_path.py 转换到 24×24（cx = sx/40、cy = (sy+960)/40）。
// 单 path 四子路径：外框（首尾相扣成环）+ 左栏 + 右下 + 右上，NonZero 直接出「框线 + 三块」。
// 包围盒 3..21 满 18、中心 (12,12)（ui-rules §3.6-6 达标）。
internal val Ic_Layout: ImageVector by lazy {
    ImageVector.Builder(
        name = "Ic_Layout",
        defaultWidth = Dimens.iconMedium,
        defaultHeight = Dimens.iconMedium,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(fill = SolidColor(Color.Black)) {
            // 外框：圆角矩形的框线（外轮廓 + 反向内轮廓在下方三块里自然掏空）
            moveTo(5f, 21f)
            quadTo(4.175f, 21f, 3.5875f, 20.4125f)
            quadTo(3f, 19.825f, 3f, 19f)
            verticalLineTo(5f)
            quadTo(3f, 4.175f, 3.5875f, 3.5875f)
            quadTo(4.175f, 3f, 5f, 3f)
            horizontalLineTo(19f)
            quadTo(19.825f, 3f, 20.4125f, 3.5875f)
            quadTo(21f, 4.175f, 21f, 5f)
            verticalLineTo(19f)
            quadTo(21f, 19.825f, 20.4125f, 20.4125f)
            quadTo(19.825f, 21f, 19f, 21f)
            horizontalLineTo(5f)
            close()
            // 左栏（满高）
            moveTo(5f, 19f)
            horizontalLineTo(11f)
            verticalLineTo(5f)
            horizontalLineTo(5f)
            verticalLineTo(19f)
            close()
            // 右下块
            moveTo(13f, 19f)
            horizontalLineTo(19f)
            verticalLineTo(12f)
            horizontalLineTo(13f)
            verticalLineTo(19f)
            close()
            // 右上块
            moveTo(13f, 10f)
            horizontalLineTo(19f)
            verticalLineTo(5f)
            horizontalLineTo(13f)
            verticalLineTo(10f)
            close()
        }
    }.build()
}
