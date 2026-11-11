package com.mine.minechat.core.designsystem.icon.imagevector

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.graphics.vector.group
import com.mine.minechat.core.designsystem.theme.Dimens

// 设置·记忆（cookie 曲奇，fill 风格；源 design/SVG/cookie.svg，24 栅格）：
// 语义类比 = 本地缓存——有长期也有短期、可增删改查，三处消费同一枚；
// 按 ui-rules §3.6 铁律 6 以内容包围盒归一化：bbox (2.0000, 1.9800)-(22.0033, 22.0000)、
// 中心 (12.0017, 11.9900)、最长边 20.0200 ⇒ scale = 18/20.0200 = 0.89910，平移 (-0.0017, 0.01)
internal val Ic_Settings_Memory: ImageVector by lazy {
    ImageVector.Builder(
        name = "Ic_Settings_Memory",
        defaultWidth = Dimens.iconMedium,
        defaultHeight = Dimens.iconMedium,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        group(
            scaleX = 0.89910f,
            scaleY = 0.89910f,
            pivotX = 12.0017f,
            pivotY = 11.99f,
            translationX = -0.0017f,
            translationY = 0.01f,
        ) {
            addPath(
                pathData = addPathNodes(
                    "M12,22 q-2.07,0 -3.9,-0.79 q-1.82,-0.79 -3.17,-2.14 " +
                        "Q3.58,17.73 2.79,15.9 T2,12 q0,-1.88 0.73,-3.68 T4.75,5.11 T7.88,2.84 t4,-0.86 " +
                        "q0.53,0 1.08,0.05 T14.08,2.2 q-0.22,1.13 0.15,2.13 t1.13,1.66 T17.14,6.9 " +
                        "q1.04,0.25 2.14,-0.13 Q18.63,8.25 19.46,9.6 T21.95,11 q0.02,0.27 0.04,0.51 T22,12.02 " +
                        "q0,2.05 -0.79,3.86 t-2.14,3.18 q-1.35,1.36 -3.17,2.15 T12,22 Z " +
                        "M10.5,10 q0.63,0 1.06,-0.44 T12,8.5 T11.56,7.44 T10.5,7 T9.44,7.44 T9,8.5 " +
                        "T9.44,9.56 T10.5,10 Z " +
                        "m-2,5 q0.63,0 1.06,-0.44 T10,13.5 T9.56,12.44 T8.5,12 T7.44,12.44 T7,13.5 " +
                        "t0.44,1.06 T8.5,15 Z " +
                        "M15,16 q0.43,0 0.71,-0.29 T16,15 t-0.29,-0.71 T15,14 t-0.71,0.29 T14,15 t0.29,0.71 T15,16 Z " +
                        "m-3,4 q3.05,0 5.41,-2.1 T20,12.55 q-1.25,-0.55 -1.96,-1.5 T17.08,8.92 " +
                        "q-1.92,-0.28 -3.3,-1.65 t-1.7,-3.3 q-2,-0.05 -3.51,0.73 Q7.05,5.47 6.04,6.69 " +
                        "T4.51,9.32 T4,12 q0,3.32 2.34,5.66 T12,20 Z m0,-8.1 Z",
                ),
                fill = SolidColor(Color.Black),
            )
        }
    }.build()
}
