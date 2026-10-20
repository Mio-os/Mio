package com.mine.minechat.core.designsystem.icon.imagevector

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import com.mine.minechat.core.designsystem.theme.Dimens

// 工作环境·Linux 环境（列表页顶栏入口；源 design/SVG/computer.svg = Material computer，显示器 + 底座横条喻环境，fill 挖孔屏幕，24×24 画布）
internal val Ic_Workenv_Linux: ImageVector by lazy {
    ImageVector.Builder(
        name = "Ic_Workenv_Linux",
        defaultWidth = Dimens.iconMedium,
        defaultHeight = Dimens.iconMedium,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(fill = SolidColor(Color.Black)) {
            // 底座横条（屏幕下沿接地）
            moveTo(1f, 21f)
            verticalLineToRelative(-2f)
            horizontalLineToRelative(22f)
            verticalLineToRelative(2f)
            horizontalLineTo(1f)
            close()
            // 显示器外廓（圆角 r≈1.41，顺时针）
            moveTo(4f, 18f)
            quadToRelative(-0.825f, 0f, -1.4125f, -0.5875f)
            quadToRelative(-0.5875f, -0.5875f, -0.5875f, -1.4125f)
            verticalLineToRelative(-11f)
            quadToRelative(0f, -0.825f, 0.5875f, -1.4125f)
            quadToRelative(0.5875f, -0.5875f, 1.4125f, -0.5875f)
            horizontalLineToRelative(16f)
            quadToRelative(0.825f, 0f, 1.4125f, 0.5875f)
            quadToRelative(0.5875f, 0.5875f, 0.5875f, 1.4125f)
            verticalLineToRelative(11f)
            quadToRelative(0f, 0.825f, -0.5875f, 1.4125f)
            quadToRelative(-0.5875f, 0.5875f, -1.4125f, 0.5875f)
            horizontalLineTo(4f)
            close()
            // 屏幕（反向绕行成孔）
            moveTo(4f, 16f)
            horizontalLineToRelative(16f)
            verticalLineToRelative(-11f)
            horizontalLineTo(4f)
            verticalLineTo(16f)
            close()
        }
    }.build()
}
