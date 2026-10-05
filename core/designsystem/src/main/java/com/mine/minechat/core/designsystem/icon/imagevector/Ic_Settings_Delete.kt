package com.mine.minechat.core.designsystem.icon.imagevector

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import com.mine.minechat.core.designsystem.theme.Dimens

// 设置·删除：垃圾桶轮廓版（用户供 design/SVG/删除.svg，Material Symbols delete outline 手写移植）。
// 960 网格坐标 ÷40 归一进 24×24 viewport；四段子路径同属一个 Path，
// 靠默认 nonZero 环绕（轮廓与内腔反向、竖槽与轮廓同向）成空腔与两道竖槽镂空；
// 原 SVG 末尾零面积退化子路径（v520-520 原路往返）不产生渲染，省略。
internal val Ic_Settings_Delete: ImageVector by lazy {
    ImageVector.Builder(
        name = "Ic_Settings_Delete",
        defaultWidth = Dimens.iconMedium,
        defaultHeight = Dimens.iconMedium,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(fill = SolidColor(Color.Black)) {
            // 桶身轮廓（含盖沿与提手）
            moveTo(7f, 21f)
            quadTo(6.175f, 21f, 5.5875f, 20.4125f)
            // 原 SVG 的 T（反射二次贝塞尔）：控制点 = 2×上段终点 − 上段控制点，手工展开为 quadTo
            quadTo(5f, 19.825f, 5f, 19f)
            verticalLineTo(6f)
            horizontalLineTo(4f)
            verticalLineTo(4f)
            horizontalLineTo(9f)
            verticalLineTo(3f)
            horizontalLineTo(15f)
            verticalLineTo(4f)
            horizontalLineTo(20f)
            verticalLineTo(6f)
            horizontalLineTo(19f)
            verticalLineTo(19f)
            quadTo(19f, 19.825f, 18.4125f, 20.4125f)
            quadTo(17.825f, 21f, 17f, 21f)   // T 反射控制点手工展开（同上）
            horizontalLineTo(7f)
            close()
            // 桶身内腔（与轮廓反向 → nonZero 镂空）
            moveTo(17f, 6f)
            horizontalLineTo(7f)
            verticalLineTo(19f)
            horizontalLineTo(17f)
            verticalLineTo(6f)
            close()
            // 左竖槽（与轮廓同向 → 内腔中重新填实）
            moveTo(9f, 17f)
            horizontalLineTo(11f)
            verticalLineTo(8f)
            horizontalLineTo(9f)
            verticalLineTo(17f)
            close()
            // 右竖槽
            moveTo(13f, 17f)
            horizontalLineTo(15f)
            verticalLineTo(8f)
            horizontalLineTo(13f)
            verticalLineTo(17f)
            close()
        }
    }.build()
}
