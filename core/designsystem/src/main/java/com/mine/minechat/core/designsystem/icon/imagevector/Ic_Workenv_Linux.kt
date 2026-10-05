package com.mine.minechat.core.designsystem.icon.imagevector

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import com.mine.minechat.core.designsystem.theme.Dimens

// 工作环境·Linux 环境（列表页顶栏入口；源 design/SVG/workenv_linux.svg = Material desktop_windows，显示器喻环境，fill 风格，24×24 画布）
internal val Ic_Workenv_Linux: ImageVector by lazy {
    ImageVector.Builder(
        name = "Ic_Workenv_Linux",
        defaultWidth = Dimens.iconMedium,
        defaultHeight = Dimens.iconMedium,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(fill = SolidColor(Color.Black)) {
            // 显示器外廓 + 底座
            moveTo(21f, 2f)
            horizontalLineTo(3f)
            curveToRelative(-1.1f, 0f, -2f, 0.9f, -2f, 2f)
            verticalLineTo(16f)
            curveToRelative(0f, 1.1f, 0.9f, 2f, 2f, 2f)
            horizontalLineTo(10f)
            verticalLineToRelative(2f)
            horizontalLineTo(8f)
            verticalLineToRelative(2f)
            horizontalLineTo(16f)
            verticalLineToRelative(-2f)
            horizontalLineToRelative(-2f)
            verticalLineToRelative(-2f)
            horizontalLineTo(21f)
            curveToRelative(1.1f, 0f, 2f, -0.9f, 2f, -2f)
            verticalLineTo(4f)
            curveToRelative(0f, -1.1f, -0.9f, -2f, -2f, -2f)
            close()
            // 屏幕（反向绕行成孔）
            moveTo(21f, 16f)
            horizontalLineTo(3f)
            verticalLineTo(4f)
            horizontalLineTo(21f)
            verticalLineTo(16f)
            close()
        }
    }.build()
}
