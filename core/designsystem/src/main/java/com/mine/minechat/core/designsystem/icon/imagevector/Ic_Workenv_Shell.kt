package com.mine.minechat.core.designsystem.icon.imagevector

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import com.mine.minechat.core.designsystem.theme.Dimens

// 工作环境·Shell（详情设置 TAB 活状态行语义图标；源 design/SVG/workenv_shell.svg = 自绘终端：圆角框 fill 挖孔 + 「>_」提示符描边，24×24 画布）
internal val Ic_Workenv_Shell: ImageVector by lazy {
    ImageVector.Builder(
        name = "Ic_Workenv_Shell",
        defaultWidth = Dimens.iconMedium,
        defaultHeight = Dimens.iconMedium,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(fill = SolidColor(Color.Black)) {
            // 终端外框（圆角矩形）
            moveTo(6f, 3f)
            horizontalLineTo(18f)
            curveToRelative(1.66f, 0f, 3f, 1.34f, 3f, 3f)
            verticalLineTo(18f)
            curveToRelative(0f, 1.66f, -1.34f, 3f, -3f, 3f)
            horizontalLineTo(6f)
            curveToRelative(-1.66f, 0f, -3f, -1.34f, -3f, -3f)
            verticalLineTo(6f)
            curveToRelative(0f, -1.66f, 1.34f, -3f, 3f, -3f)
            close()
            // 内屏（反向绕行成孔）
            moveTo(6f, 5f)
            curveToRelative(-0.55f, 0f, -1f, 0.45f, -1f, 1f)
            verticalLineTo(18f)
            curveToRelative(0f, 0.55f, 0.45f, 1f, 1f, 1f)
            horizontalLineTo(18f)
            curveToRelative(0.55f, 0f, 1f, -0.45f, 1f, -1f)
            verticalLineTo(6f)
            curveToRelative(0f, -0.55f, -0.45f, -1f, -1f, -1f)
            horizontalLineTo(6f)
            close()
        }
        path(
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.8f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            // 「>」提示符
            moveTo(7.5f, 9.5f)
            lineTo(10f, 12f)
            lineTo(7.5f, 14.5f)
            // 「_」下划线
            moveTo(13f, 15f)
            lineTo(16.5f, 15f)
        }
    }.build()
}
