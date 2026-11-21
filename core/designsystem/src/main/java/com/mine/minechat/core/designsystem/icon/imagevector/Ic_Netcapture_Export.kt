package com.mine.minechat.core.designsystem.icon.imagevector

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import com.mine.minechat.core.designsystem.theme.Dimens

// 网络请求·导出（下载入盘箭头）：单路径两子路径，Material file_download 语义（24×24 原生画布）
internal val Ic_Netcapture_Export: ImageVector by lazy {
    ImageVector.Builder(
        name = "Ic_Netcapture_Export",
        defaultWidth = Dimens.iconMedium,
        defaultHeight = Dimens.iconMedium,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        addPath(
            pathData = addPathNodes("M5,20h14v-2H5V20zM19,9h-4V3H9v6H5l7,7L19,9z"),
            fill = SolidColor(Color.Black),
        )
    }.build()
}
