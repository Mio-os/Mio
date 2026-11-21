package com.mine.minechat.core.designsystem.icon.imagevector

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import com.mine.minechat.core.designsystem.theme.Dimens

// 工作环境·详情（圆框 + i：圆心点 fill + 竖干描边）：自绘对齐 Material Symbols info 风格，
// 圆框描边 1.5（与 Ic_Open_External 同族）；包围盒 (3.75,3.75)-(20.25,20.25) = 中心 (12,12)、
// 含描边最长边 18（ui-rules §3.6 铁律 6 同基准）
internal val Ic_Workenv_Info: ImageVector by lazy {
    ImageVector.Builder(
        name = "Ic_Workenv_Info",
        defaultWidth = Dimens.iconMedium,
        defaultHeight = Dimens.iconMedium,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        // 圆框：中心 (12,12)、半径 8.25（+描边 0.75 = 外缘 9，直径 18）
        path(
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.5f,
            strokeLineCap = StrokeCap.Round,
        ) {
            moveTo(12f, 3.75f)
            curveTo(16.556f, 3.75f, 20.25f, 7.444f, 20.25f, 12f)
            curveTo(20.25f, 16.556f, 16.556f, 20.25f, 12f, 20.25f)
            curveTo(7.444f, 20.25f, 3.75f, 16.556f, 3.75f, 12f)
            curveTo(3.75f, 7.444f, 7.444f, 3.75f, 12f, 3.75f)
        }
        // i 的圆心点（fill，直径 ≈ 描边宽）
        path(fill = SolidColor(Color.Black)) {
            moveTo(11.15f, 8.3f)
            curveTo(11.15f, 7.83f, 11.53f, 7.45f, 12f, 7.45f)
            curveTo(12.47f, 7.45f, 12.85f, 7.83f, 12.85f, 8.3f)
            curveTo(12.85f, 8.77f, 12.47f, 9.15f, 12f, 9.15f)
            curveTo(11.53f, 9.15f, 11.15f, 8.77f, 11.15f, 8.3f)
            close()
        }
        // i 的竖干（描边 1.5、圆头）
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.5f,
            strokeLineCap = StrokeCap.Round,
        ) {
            moveTo(12f, 11.15f)
            lineTo(12f, 15.55f)
        }
    }.build()
}
