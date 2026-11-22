package com.mine.minechat.core.designsystem.icon.imagevector

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import com.mine.minechat.core.designsystem.theme.Dimens

// 通用·导出文件（落盘托盘：向下箭头 + 底部浅 U 形托盘，与 Ic_Workenv_Import 镜像成套，2dp 圆头线框，24×24 画布）
internal val Ic_Export: ImageVector by lazy {
    ImageVector.Builder(
        name = "Ic_Export",
        defaultWidth = Dimens.iconMedium,
        defaultHeight = Dimens.iconMedium,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 2f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            // 底部浅 U 形托盘
            moveTo(4f, 15f)
            verticalLineTo(18f)
            quadTo(4f, 20f, 6f, 20f)
            horizontalLineTo(18f)
            quadTo(20f, 20f, 20f, 18f)
            verticalLineTo(15f)
            // 向下箭杆
            moveTo(12f, 4f)
            verticalLineTo(15f)
            // 向下箭头
            moveTo(7.5f, 10.5f)
            lineTo(12f, 15f)
            lineTo(16.5f, 10.5f)
        }
    }.build()
}
