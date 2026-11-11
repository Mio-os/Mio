package com.mine.minechat.core.designsystem.icon.imagevector

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.graphics.vector.group
import com.mine.minechat.core.designsystem.theme.Dimens

// Agent / 自动化 / 子代理图标（齿轮双节点，填充风格），源 design/SVG/automation.svg；
// 按 ui-rules §3.6 铁律 6 以内容包围盒归一化：bbox (1.9767, 3.0000)-(22.0382, 21.0000)、
// 中心 (12.0075, 12.0000)、最长边 20.0615 ⇒ scale = 18/20.0615 = 0.89724，平移 (−0.0075, 0)
internal val Ic_Agent: ImageVector by lazy {
    ImageVector.Builder(
        name = "Ic_Agent",
        defaultWidth = Dimens.iconMedium,
        defaultHeight = Dimens.iconMedium,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        group(
            scaleX = 0.89724f,
            scaleY = 0.89724f,
            pivotX = 12.0075f,
            pivotY = 12f,
            translationX = -0.0075f,
            translationY = 0f,
        ) {
            addPath(
                pathData = addPathNodes(
                    "M7.4,17.25 q-1.05,0.88 -2.19,0.8 T3.23,17.27 q-0.85,-0.7 -1.16,-1.84 T2.48,13.1 " +
                        "L4.35,10 Q3.73,9.45 3.36,8.67 T3,7 Q3,5.35 4.18,4.17 T7,3 T9.83,4.17 T11,7 " +
                        "T9.83,9.82 T7,11 q-0.22,0 -0.45,-0.03 T6.13,10.9 L4.2,14.15 " +
                        "Q3.93,14.6 4.03,15.04 t0.42,0.71 t0.78,0.31 T6.1,15.75 L16.6,6.72 " +
                        "q1.05,-0.88 2.2,-0.79 q1.15,0.09 2,0.79 q0.85,0.7 1.15,1.84 T21.53,10.9 " +
                        "L19.65,14 q0.63,0.55 0.99,1.32 T21,17 q0,1.65 -1.17,2.82 T17,21 " +
                        "t-2.82,-1.18 T13,17 t1.18,-2.83 T17,13 q0.23,0 0.44,0.02 t0.41,0.08 " +
                        "L19.8,9.85 q0.28,-0.45 0.18,-0.89 T19.55,8.25 q-0.32,-0.28 -0.77,-0.31 " +
                        "T17.9,8.25 l-10.5,9 Z " +
                        "M8.41,8.41 Q9,7.82 9,7 T8.41,5.59 Q7.83,5 7,5 T5.59,5.59 Q5,6.18 5,7 " +
                        "T5.59,8.41 T7,9 Q7.83,9 8.41,8.41 Z " +
                        "m10,10 Q19,17.83 19,17 t-0.59,-1.41 T17,15 t-1.41,0.59 T15,17 t0.59,1.41 " +
                        "T17,19 t1.41,-0.59 Z M7,7 Z M17,17 Z",
                ),
                fill = SolidColor(Color.Black),
            )
        }
    }.build()
}
