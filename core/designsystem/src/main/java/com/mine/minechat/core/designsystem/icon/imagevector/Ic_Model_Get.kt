package com.mine.minechat.core.designsystem.icon.imagevector

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.graphics.vector.group
import com.mine.minechat.core.designsystem.theme.Dimens

// 通用·获取模型（带缺口对号圆）：填充风格，源 design/SVG/modelget.svg（960 栅格）；
// 圆环右上角留缺口，数字角标叠右上角时不压笔画
internal val Ic_Model_Get: ImageVector by lazy {
    ImageVector.Builder(
        name = "Ic_Model_Get",
        defaultWidth = Dimens.iconMedium,
        defaultHeight = Dimens.iconMedium,
        viewportWidth = 960f,
        viewportHeight = 960f,
    ).apply {
        group(translationY = 960f) {
            addPath(
                pathData = addPathNodes(
                    "M325-111.5q-73-31.5-127.5-86t-86-127.5Q80-398 80-480.5t31.5-155q31.5-72.5 86-127t127.5-86Q398-880 480-880q17 0 28.5 11.5T520-840q0 17-11.5 28.5T480-800q-133 0-226.5 93.5T160-480q0 133 93.5 226.5T480-160q133 0 226.5-93.5T800-480q0-17 11.5-28.5T840-520q17 0 28.5 11.5T880-480q0 82-31.5 155t-86 127.5q-54.5 54.5-127 86T480.5-80Q398-80 325-111.5Z",
                ),
                fill = SolidColor(Color.Black),
            )
            addPath(
                pathData = addPathNodes(
                    "M280-485 340-545 435-450 625-640 685-580 435-330Z",
                ),
                fill = SolidColor(Color.Black),
            )
        }
    }.build()
}
