package com.mine.minechat.core.designsystem.icon.imagevector

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import com.mine.minechat.core.designsystem.theme.Dimens

// 设置·A2UI 试点（窗口卡片 + 中心四角星光）：填充风格，Agent 生成界面的意象——画布窗口里长出一颗星
internal val Ic_Settings_A2ui: ImageVector by lazy {
    ImageVector.Builder(
        name = "Ic_Settings_A2ui",
        defaultWidth = Dimens.iconMedium,
        defaultHeight = Dimens.iconMedium,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        addPath(
            // 外框顺时针、内框逆时针 → 非零环绕留下环带；四角星走 Q 曲线收腰
            pathData = addPathNodes(
                "M4 4h16q1.2 0 2.1 0.9T23 7v10q0 1.2 -0.9 2.1T20 20H4q-1.2 0 -2.1 -0.9T1 17V7q0 -1.2 0.9 -2.1T4 4Z" +
                    "M4 6q-0.4 0 -0.7 0.3T3 7v10q0 0.4 0.3 0.7T4 18h16q0.4 0 0.7 -0.3t0.3 -0.7V7q0 -0.4 -0.3 -0.7T20 6H4Z" +
                    "M12 7.5q0.55 2.95 2.025 4.425T18.5 14q-2.45 0.6 -3.95 2.075T12 20.5q-0.55 -2.95 -2.025 -4.425T5.5 14q2.45 -0.6 3.95 -2.075T12 7.5Z" +
                    "M17.6 5.2l0.4 1.1 1.1 0.4 -1.1 0.4 -0.4 1.1 -0.4 -1.1 -1.1 -0.4 1.1 -0.4Z",
            ),
            fill = SolidColor(Color.Black),
        )
    }.build()
}
