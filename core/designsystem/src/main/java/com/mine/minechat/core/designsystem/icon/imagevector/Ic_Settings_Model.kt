package com.mine.minechat.core.designsystem.icon.imagevector

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import com.mine.minechat.core.designsystem.theme.Dimens

// 模型（立方体线框）：材质图标 view_in_ar（960 网格坐标已按 /40 缩放 + y 平移 24 转换到 24×24）
internal val Ic_Settings_Model: ImageVector by lazy {
    ImageVector.Builder(
        name = "Ic_Settings_Model",
        defaultWidth = Dimens.iconMedium,
        defaultHeight = Dimens.iconMedium,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(fill = SolidColor(Color.Black)) {
            // 左面（与外框反向缠绕 → 镂空）
            moveTo(11f, 19.425f)
            lineTo(11f, 12.575f)
            lineTo(5f, 9.1f)
            lineTo(5f, 15.95f)
            close()
            // 右面
            moveTo(13f, 19.425f)
            lineTo(19f, 15.95f)
            lineTo(19f, 9.1f)
            lineTo(13f, 12.575f)
            close()
            // 顶面
            moveTo(12f, 10.85f)
            lineTo(17.925f, 7.425f)
            lineTo(12f, 4f)
            lineTo(6.075f, 7.425f)
            close()
            // 外框
            moveTo(4f, 17.7f)
            quadTo(3.525f, 17.425f, 3.2625f, 16.975f)
            reflectiveQuadTo(3f, 15.975f)
            lineTo(3f, 8.025f)
            quadTo(3f, 7.475f, 3.2625f, 7.025f)
            reflectiveQuadTo(4f, 6.3f)
            lineTo(11f, 2.275f)
            quadTo(11.475f, 2f, 12f, 2f)
            reflectiveQuadTo(13f, 2.275f)
            lineTo(20f, 6.3f)
            quadTo(20.475f, 6.575f, 20.7375f, 7.025f)
            reflectiveQuadTo(21f, 8.025f)
            lineTo(21f, 15.975f)
            quadTo(21f, 16.525f, 20.7375f, 16.975f)
            reflectiveQuadTo(20f, 17.7f)
            lineTo(13f, 21.725f)
            quadTo(12.525f, 22f, 12f, 22f)
            reflectiveQuadTo(11f, 21.725f)
            lineTo(4f, 17.7f)
            close()
        }
    }.build()
}