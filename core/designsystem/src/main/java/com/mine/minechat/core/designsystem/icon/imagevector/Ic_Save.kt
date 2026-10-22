package com.mine.minechat.core.designsystem.icon.imagevector

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.graphics.vector.group
import com.mine.minechat.core.designsystem.theme.Dimens

// 通用·保存（软盘）：填充风格，源 design/SVG/save.svg
// 源为材料图标 960 栅格（24px=960 单位，viewBox y 轴 -960..0），故 viewport 取 960、
// group 平移 +960 把负 y 坐标还原到正坐标区间，与源图渲染一致。
internal val Ic_Save: ImageVector by lazy {
    ImageVector.Builder(
        name = "Ic_Save",
        defaultWidth = Dimens.iconMedium,
        defaultHeight = Dimens.iconMedium,
        viewportWidth = 960f,
        viewportHeight = 960f,
    ).apply {
        group(translationY = 960f) {
            addPath(
                pathData = addPathNodes(
                    "M840-680v480q0 33-23.5 56.5T760-120H200q-33 0-56.5-23.5T120-200v-560q0-33 23.5-56.5T200-840h480l160 160Zm-80 34L646-760H200v560h560v-446ZM565-275q35-35 35-85t-35-85q-35-35-85-35t-85 35q-35 35-35 85t35 85q35 35 85 35t85-35ZM240-560h360v-160H240v160Zm-40-86v446-560 114Z",
                ),
                fill = SolidColor(Color.Black),
            )
        }
    }.build()
}
