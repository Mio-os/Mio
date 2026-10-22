package com.mine.minechat.core.designsystem.icon.imagevector

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.graphics.vector.group
import com.mine.minechat.core.designsystem.theme.Dimens

// 提供商·模型测试（波形/脉冲）：填充风格，源 design/SVG/model-test.svg
// 源为材料图标 960 栅格（24px=960 单位，viewBox y 轴 -960..0），故 viewport 取 960、
// group 平移 +960 把负 y 坐标还原到正坐标区间，与源图渲染一致。
internal val Ic_Model_Test: ImageVector by lazy {
    ImageVector.Builder(
        name = "Ic_Model_Test",
        defaultWidth = Dimens.iconMedium,
        defaultHeight = Dimens.iconMedium,
        viewportWidth = 960f,
        viewportHeight = 960f,
    ).apply {
        group(translationY = 960f) {
            addPath(
                pathData = addPathNodes(
                    "M326-171q-15-11-22-28l-92-241H40v-80h228l92 244 184-485q7-17 22-28t34-11q19 0 34 11t22 28l92 241h172v80H692l-92-244-184 485q-7 17-22 28t-34 11q-19 0-34-11Z",
                ),
                fill = SolidColor(Color.Black),
            )
        }
    }.build()
}
