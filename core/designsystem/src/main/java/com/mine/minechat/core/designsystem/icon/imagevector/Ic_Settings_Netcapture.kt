package com.mine.minechat.core.designsystem.icon.imagevector

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import com.mine.minechat.core.designsystem.theme.Dimens

// 设置·网络抓包（信号弧 + 窗口）：填充风格，源 design/SVG/network 捕获.svg（Material Symbols 960 画布等比缩至 24×24）
internal val Ic_Settings_Netcapture: ImageVector by lazy {
    ImageVector.Builder(
        name = "Ic_Settings_Netcapture",
        defaultWidth = Dimens.iconMedium,
        defaultHeight = Dimens.iconMedium,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        addPath(
            pathData = addPathNodes("M12 12Zm8 8H15q0-0.5-0.0375-1t-0.1125-1h5.15v-12H4v1.15q-0.5-0.075-1-0.1125T2 7v-1q0-0.825 0.5875-1.4125T4 4h16q0.825 0 1.4125 0.5875T22 6v12q0 0.825-0.5875 1.4125T20 20Zm-18 0v-3q1.25 0 2.125 0.875t0.875 2.125H2Zm5 0q0-2.075-1.4625-3.5375T2 15v-2q2.925 0 4.9625 2.0375T9 20h-2Zm4 0q0-1.875-0.7125-3.5125t-1.925-2.85q-1.2125-1.2125-2.85-1.925T2 11v-2q2.275 0 4.275 0.8625T9.775 12.225q1.5 1.5 2.3625 3.5T13 20h-2Z"),
            fill = SolidColor(Color.Black),
        )
    }.build()
}
