package com.mine.minechat.core.designsystem.icon.imagevector

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import com.mine.minechat.core.designsystem.theme.Dimens

internal val Ic_More_Vertical: ImageVector by lazy {
    ImageVector.Builder(
        name = "Ic_More_Vertical",
        defaultWidth = Dimens.iconMedium,
        defaultHeight = Dimens.iconMedium,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(fill = SolidColor(Color.Black)) {
            // 三个实心点（圆心 x=12，y=5/12/19，半径 2）
            moveTo(14f, 5f)
            arcTo(2f, 2f, 0f, false, true, 10f, 5f)
            arcTo(2f, 2f, 0f, false, true, 14f, 5f)
            close()
            moveTo(14f, 12f)
            arcTo(2f, 2f, 0f, false, true, 10f, 12f)
            arcTo(2f, 2f, 0f, false, true, 14f, 12f)
            close()
            moveTo(14f, 19f)
            arcTo(2f, 2f, 0f, false, true, 10f, 19f)
            arcTo(2f, 2f, 0f, false, true, 14f, 19f)
            close()
        }
    }.build()
}