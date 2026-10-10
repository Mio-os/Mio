package com.mine.minechat.core.designsystem.icon.imagevector

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import com.mine.minechat.core.designsystem.theme.Dimens

// 聊天·展开（四角全屏框，富内容快照卡「展开钮」= 激活层无障碍主入口），描边风格（先例 Ic_Chat_Tool）
internal val Ic_Chat_Expand: ImageVector by lazy {
    ImageVector.Builder(
        name = "Ic_Chat_Expand",
        defaultWidth = Dimens.iconMedium,
        defaultHeight = Dimens.iconMedium,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 2f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            // 四个圆角括号（左上/右上/左下/右下），中心留白 = 内容可缩放的含义
            moveTo(4f, 9f)
            lineTo(4f, 6.5f)
            curveTo(4f, 5.12f, 5.12f, 4f, 6.5f, 4f)
            lineTo(9f, 4f)
            moveTo(15f, 4f)
            lineTo(17.5f, 4f)
            curveTo(18.88f, 4f, 20f, 5.12f, 20f, 6.5f)
            lineTo(20f, 9f)
            moveTo(4f, 15f)
            lineTo(4f, 17.5f)
            curveTo(4f, 18.88f, 5.12f, 20f, 6.5f, 20f)
            lineTo(9f, 20f)
            moveTo(20f, 15f)
            lineTo(20f, 17.5f)
            curveTo(20f, 18.88f, 18.88f, 20f, 17.5f, 20f)
            lineTo(15f, 20f)
        }
    }.build()
}
