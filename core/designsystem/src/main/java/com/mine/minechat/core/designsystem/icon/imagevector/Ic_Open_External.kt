package com.mine.minechat.core.designsystem.icon.imagevector

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import com.mine.minechat.core.designsystem.theme.Dimens

// 打开·外部（出框箭头，B 类富内容激活层「外部浏览器打开」钮），描边风格（先例 Ic_Chat_Expand）
internal val Ic_Open_External: ImageVector by lazy {
    ImageVector.Builder(
        name = "Ic_Open_External",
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
            // 缺顶盖的方框（上右角开口）+ 斜出箭头带箭头翼
            moveTo(4f, 10f)
            lineTo(4f, 17.5f)
            curveTo(4f, 18.88f, 5.12f, 20f, 6.5f, 20f)
            lineTo(17.5f, 20f)
            curveTo(18.88f, 20f, 20f, 18.88f, 20f, 17.5f)
            lineTo(20f, 14f)
            moveTo(12f, 12f)
            lineTo(19.5f, 4.5f)
            moveTo(19.5f, 4.5f)
            lineTo(15.5f, 4.5f)
            moveTo(19.5f, 4.5f)
            lineTo(19.5f, 8.5f)
        }
    }.build()
}
