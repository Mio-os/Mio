package com.mine.minechat.core.designsystem.icon.imagevector

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import com.mine.minechat.core.designsystem.theme.Dimens

// 数据详情 data_usage：饼图 + 斜箭头（design/SVG/data2.svg，Material Symbols 960 画布缩至 24）
internal val Ic_Settings_DataUsage: ImageVector by lazy {
    ImageVector.Builder(
        name = "Ic_Settings_DataUsage",
        defaultWidth = Dimens.iconMedium,
        defaultHeight = Dimens.iconMedium,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(fill = SolidColor(Color.Black)) {
            moveTo(12f, 22f)
            quadToRelative(-2.075f, 0f, -3.9f, -0.7875f)
            reflectiveQuadToRelative(-3.175f, -2.15f)
            quadTo(3.575f, 17.7f, 2.7875f, 15.875f)
            reflectiveQuadTo(2f, 12f)
            quadToRelative(0f, -3.925f, 2.6f, -6.75f)
            reflectiveQuadToRelative(6.4f, -3.2f)
            verticalLineToRelative(3f)
            quadToRelative(-2.575f, 0.35f, -4.2875f, 2.3125f)
            reflectiveQuadTo(5f, 12f)
            quadToRelative(0f, 2.9f, 2.05f, 4.95f)
            reflectiveQuadToRelative(4.95f, 2.05f)
            quadToRelative(1.65f, 0f, 3.0875f, -0.7f)
            reflectiveQuadToRelative(2.4125f, -1.9f)
            lineToRelative(2.6f, 1.5f)
            quadToRelative(-1.35f, 1.875f, -3.475f, 2.9875f)
            reflectiveQuadTo(12f, 22f)
            close()
            moveToRelative(9.15f, -5.95f)
            lineToRelative(-2.6f, -1.5f)
            quadToRelative(0.225f, -0.6f, 0.3375f, -1.2375f)
            reflectiveQuadTo(19f, 12f)
            quadToRelative(0f, -2.675f, -1.7125f, -4.6375f)
            reflectiveQuadTo(13f, 5.05f)
            verticalLineToRelative(-3f)
            quadToRelative(3.8f, 0.375f, 6.4f, 3.2f)
            reflectiveQuadToRelative(2.6f, 6.75f)
            quadToRelative(0f, 1.1f, -0.2f, 2.125f)
            reflectiveQuadToRelative(-0.65f, 1.925f)
            close()
        }
    }.build()
}
