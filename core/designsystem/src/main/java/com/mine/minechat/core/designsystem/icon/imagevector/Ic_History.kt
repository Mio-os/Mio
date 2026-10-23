package com.mine.minechat.core.designsystem.icon.imagevector

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import com.mine.minechat.core.designsystem.theme.Dimens

// 历史记录（表盘 + 逆时针箭头）：实心风格，材质 = Material Symbols history（fill 版），
// 源 design/SVG/history_2.svg（viewBox「0 -960 960 960」）。
// 由 design/svg_to_path.py 转换到 24×24（cx = sx/40、cy = (sy+960)/40，保面积方向）。
// 单一 path 两子路径（外盘 + 内部指针），fill 即实心——不再用描边（旧版为 stroke 手绘近似）。
internal val Ic_History: ImageVector by lazy {
    ImageVector.Builder(
        name = "Ic_History",
        defaultWidth = Dimens.iconMedium,
        defaultHeight = Dimens.iconMedium,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(fill = SolidColor(Color.Black)) {
            // 表盘：开口在左的逆时针回溯箭头 + 圆环
            moveTo(12f, 22f)
            quadTo(8.125f, 22f, 5.275f, 19.425f)
            reflectiveQuadTo(2.05f, 13f)
            horizontalLineTo(4.075f)
            quadTo(4.45f, 16.025f, 6.7125f, 18.0125f)
            reflectiveQuadTo(12f, 20f)
            quadTo(15.35f, 20f, 17.675f, 17.675f)
            reflectiveQuadTo(20f, 12f)
            quadTo(20f, 8.65f, 17.675f, 6.325f)
            reflectiveQuadTo(12f, 4f)
            quadTo(9.85f, 4f, 8.0125f, 5.0625f)
            reflectiveQuadTo(5.1f, 8f)
            horizontalLineTo(8f)
            verticalLineTo(10f)
            horizontalLineTo(2.2f)
            quadTo(2.925f, 6.5f, 5.675f, 4.25f)
            reflectiveQuadTo(12f, 2f)
            quadTo(14.075f, 2f, 15.9f, 2.7875f)
            reflectiveQuadTo(19.075f, 4.925f)
            quadTo(20.425f, 6.275f, 21.2125f, 8.1f)
            reflectiveQuadTo(22f, 12f)
            quadTo(22f, 14.075f, 21.2125f, 15.9f)
            reflectiveQuadTo(19.075f, 19.075f)
            quadTo(17.725f, 20.425f, 15.9f, 21.2125f)
            reflectiveQuadTo(12f, 22f)
            close()
            // 指针：中心竖杆 + 指向右下的时针
            moveTo(14.8f, 16.2f)
            lineTo(11f, 12.4f)
            verticalLineTo(7f)
            horizontalLineTo(13f)
            verticalLineTo(11.6f)
            lineTo(16.2f, 14.8f)
            lineTo(14.8f, 16.2f)
            close()
        }
    }.build()
}
