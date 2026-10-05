package com.mine.minechat.core.designsystem.icon.imagevector

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import com.mine.minechat.core.designsystem.theme.Dimens

// 设置·LogCat（窗口 + 心电折线）：填充风格，源 design/SVG/logcat抓取.svg（Material Symbols 960 画布等比缩至 24×24）
internal val Ic_Settings_Logcat: ImageVector by lazy {
    ImageVector.Builder(
        name = "Ic_Settings_Logcat",
        defaultWidth = Dimens.iconMedium,
        defaultHeight = Dimens.iconMedium,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        addPath(
            pathData = addPathNodes("M2 9v-4q0-0.825 0.5875-1.4125T4 3h16q0.825 0 1.4125 0.5875T22 5v4h-2v-4H4v4H2Zm2 9q-0.825 0-1.4125-0.5875T2 16v-5h2v5h16v-5h2v5q0 0.825-0.5875 1.4125T20 18H4ZM1 21v-2h22v2H1Zm11-10.5ZM2 11v-2h6q0.275 0 0.525 0.15t0.375 0.4l1.175 2.325 3.075-5.375q0.125-0.225 0.35-0.3625t0.5-0.1375q0.275 0 0.525 0.1375t0.375 0.4125l1.225 2.45h5.875v2H15.5q-0.275 0-0.525-0.1375T14.6 10.45l-0.65-1.325-3.075 5.375q-0.125 0.25-0.375 0.375t-0.525 0.125q-0.275 0-0.5125-0.15T9.1 14.45l-1.725-3.45H2Z"),
            fill = SolidColor(Color.Black),
        )
    }.build()
}
