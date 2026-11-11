package com.mine.minechat.core.designsystem.icon.imagevector

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.graphics.vector.group
import com.mine.minechat.core.designsystem.theme.Dimens

// 听/语音（喇叭 + 两道声波，描边风格；源 design/SVG/speech2.svg：24 栅格 / fill=none / stroke-width 2 / 圆头圆角）：
// 设置页语音入口 / 聊天听按钮 / 输入胶囊语音区共用一枚。
// 按 ui-rules §3.6 铁律 6 以内容包围盒归一化（含描边半宽）：bbox (1.250, 2.311)-(22.750, 21.689)、
// 中心 (12.000, 12.000) 本就居中、最长边 21.5001 ⇒ scale = 18/21.5001 = 0.83721，无平移。
// ⚠ 本图标是描边稿（fill = null + stroke）：不能改成 fill 填充，填出来是轮廓内腔而非字形。
internal val Ic_Settings_Voice: ImageVector by lazy {
    ImageVector.Builder(
        name = "Ic_Settings_Voice",
        defaultWidth = Dimens.iconMedium,
        defaultHeight = Dimens.iconMedium,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        group(
            scaleX = 0.83721f,
            scaleY = 0.83721f,
            pivotX = 12f,
            pivotY = 12f,
        ) {
            addPath(
                pathData = addPathNodes(
                    "M19.114 5.636a9 9 0 0 1 0 12.728" +
                        "M16.463 8.288a5.25 5.25 0 0 1 0 7.424" +
                        "M6.75 8.25l4.72-4.72a.75.75 0 0 1 1.28.53v15.88a.75.75 0 0 1-1.28.53l-4.72-4.72" +
                        "H4.51c-.88 0-1.704-.507-1.938-1.354A9 9 0 0 1 2.25 12" +
                        "c0-.83.112-1.633.322-2.396C2.806 8.756 3.63 8.25 4.51 8.25z",
                ),
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            )
        }
    }.build()
}