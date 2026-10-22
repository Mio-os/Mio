package com.mine.minechat.core.designsystem.icon.imagevector

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.graphics.vector.group
import com.mine.minechat.core.designsystem.theme.Dimens

// 设置·记忆（书签描边，fill 风格；源 design/SVG/memory.svg = Material Symbols bookmark border，960 栅格）。
// 源 viewBox y 轴 -960..0 ⇒ viewport 取 960、group 平移 +960 还原正坐标（同 Ic_Settings_Tools 手法）。
// 语义 = 「把这段存下来留给以后」；设置功能配置、助手详情、聊天配置区三处消费同一枚。
internal val Ic_Settings_Memory: ImageVector by lazy {
    ImageVector.Builder(
        name = "Ic_Settings_Memory",
        defaultWidth = Dimens.iconMedium,
        defaultHeight = Dimens.iconMedium,
        viewportWidth = 960f,
        viewportHeight = 960f,
    ).apply {
        group(translationY = 960f) {
            addPath(
                pathData = addPathNodes(
                    "M200-120v-640q0-33 23.5-56.5T280-840h400q33 0 56.5 23.5T760-760v640L480-240 200-120Zm80-122 200-86 200 86v-518H280v518Zm0-518h400-400Z",
                ),
                fill = SolidColor(Color.Black),
            )
        }
    }.build()
}
