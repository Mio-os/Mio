package com.mine.minechat.core.designsystem.icon.imagevector

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.graphics.vector.group
import com.mine.minechat.core.designsystem.theme.Dimens

// 设置·调试（开发者/调试图标）：填充风格，源 design/SVG/developer_tiaoshi.svg
// 源为材料图标 960 栅格（24px=960 单位，viewBox y 轴 -960..0），故 viewport 取 960、
// group 平移 +960 把负 y 坐标还原到正坐标区间，与源图渲染一致（同 Ic_Settings_Tools 手法）。
internal val Ic_Settings_Developer: ImageVector by lazy {
    ImageVector.Builder(
        name = "Ic_Settings_Developer",
        defaultWidth = Dimens.iconMedium,
        defaultHeight = Dimens.iconMedium,
        viewportWidth = 960f,
        viewportHeight = 960f,
    ).apply {
        group(translationY = 960f) {
            addPath(
                pathData = addPathNodes(
                    "M160-120q-33 0-56.5-23.5T80-200v-560q0-33 23.5-56.5T160-840h560q33 0 56.5 23.5T800-760v80h80v80h-80v80h80v80h-80v80h80v80h-80v80q0 33-23.5 56.5T720-120H160Zm0-80h560v-560H160v560Zm80-80h200v-160H240v160Zm240-280h160v-120H480v120Zm-240 80h200v-200H240v200Zm240 200h160v-240H480v240ZM160-760v560-560Z",
                ),
                fill = SolidColor(Color.Black),
            )
        }
    }.build()
}
