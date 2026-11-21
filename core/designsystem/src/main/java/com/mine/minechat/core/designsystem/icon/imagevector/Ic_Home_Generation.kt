package com.mine.minechat.core.designsystem.icon.imagevector

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import com.mine.minechat.core.designsystem.theme.Dimens

internal val Ic_Home_Generation: ImageVector by lazy {
    ImageVector.Builder(
        name = "Ic_Home_Generation",
        defaultWidth = Dimens.iconMedium,
        defaultHeight = Dimens.iconMedium,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).addPath(
        pathData = addPathNodes(
            "M12,13.5l6-4l-6-4v8Z" +
                "M12.7,19h5.6q-0.18,0.65-0.6,1.05q-0.42,0.4-1.1,0.5L5.7,21.88Q4.88,22 4.21,21.49T3.45,20.15" +
                "L2.13,9.23Q2.03,8.4 2.53,7.75T3.85,7L5,6.85v2L4.1,8.98L5.45,19.9L12.7,19Z" +
                "M9,17q-0.82,0-1.41-0.59T7,15V4Q7,3.17 7.59,2.59T9,2H20q0.83,0 1.41,0.59T22,4V15" +
                "q0,0.82-0.59,1.41T20,17H9Zm0-2H20V4H9V15Zm5.5-5.5ZM5.45,19.9Z",
        ),
        fill = SolidColor(Color.Black),
    ).build()
}
