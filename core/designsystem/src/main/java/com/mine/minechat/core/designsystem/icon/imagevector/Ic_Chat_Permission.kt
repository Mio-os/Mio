package com.mine.minechat.core.designsystem.icon.imagevector

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.graphics.vector.group
import com.mine.minechat.core.designsystem.theme.Dimens

// quanxian.svg 的内容范围为 (4, 2) 到 (20, 22)，以中心等比归一化到 18 格。
internal val Ic_Chat_Permission: ImageVector by lazy {
    ImageVector.Builder(
        name = "Ic_Chat_Permission",
        defaultWidth = Dimens.iconMedium,
        defaultHeight = Dimens.iconMedium,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        group(scaleX = 0.9f, scaleY = 0.9f, pivotX = 12f, pivotY = 12f) {
            addPath(
                pathData = addPathNodes(
                    "M12,22q-3.47-0.88-5.74-3.99T4,11.1V5l8-3l8,3v6.1q0,3.8-2.26,6.91T12,22Z" +
                        "m0-2.1q2.6-0.82 4.3-3.3T18,11.1V6.38L12,4.13L6,6.38V11.1q0,3.03 1.7,5.5T12,19.9Z",
                ),
                fill = SolidColor(Color.Black),
            )
        }
    }.build()
}
