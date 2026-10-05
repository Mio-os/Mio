package com.mine.minechat.core.designsystem.icon.imagevector

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import com.mine.minechat.core.designsystem.theme.Dimens

// 聊天·复制（描边双页面，对齐 MR Copy01）：左上后页 L 形开放 + 右下前页圆角方，两页偏移叠放。
// 主聊天页 + 助手页复制按钮统一走此描边版；旧实心 Ic_Chat_Copy 已无引用。
internal val Ic_Chat_CopyOutline: ImageVector by lazy {
    ImageVector.Builder(
        name = "Ic_Chat_CopyOutline",
        defaultWidth = Dimens.iconMedium,
        defaultHeight = Dimens.iconMedium,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        // 前页（右下圆角方，左上角 45° 缺口让后页露出）
        path(
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 2f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(9f, 15f)
            curveTo(9f, 12.1716f, 9f, 10.7574f, 9.87868f, 9.87868f)
            curveTo(10.7574f, 9f, 12.1716f, 9f, 15f, 9f)
            lineTo(16f, 9f)
            curveTo(18.8284f, 9f, 20.2426f, 9f, 21.1213f, 9.87868f)
            curveTo(22f, 10.7574f, 22f, 12.1716f, 22f, 15f)
            verticalLineTo(16f)
            curveTo(22f, 18.8284f, 22f, 20.2426f, 21.1213f, 21.1213f)
            curveTo(20.2426f, 22f, 18.8284f, 22f, 16f, 22f)
            horizontalLineTo(15f)
            curveTo(12.1716f, 22f, 10.7574f, 22f, 9.87868f, 21.1213f)
            curveTo(9f, 20.2426f, 9f, 18.8284f, 9f, 16f)
            lineTo(9f, 15f)
        }
        // 后页（左上圆角方，右下角开放，只为露出未被前页遮挡的部分）
        path(
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 2f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(16.9999f, 9f)
            curveTo(16.9975f, 6.04291f, 16.9528f, 4.51121f, 16.092f, 3.46243f)
            curveTo(15.9258f, 3.25989f, 15.7401f, 3.07418f, 15.5376f, 2.90796f)
            curveTo(14.4312f, 2f, 12.7875f, 2f, 9.5f, 2f)
            curveTo(6.21252f, 2f, 4.56878f, 2f, 3.46243f, 2.90796f)
            curveTo(3.25989f, 3.07418f, 3.07418f, 3.25989f, 2.90796f, 3.46243f)
            curveTo(2f, 4.56878f, 2f, 6.21252f, 2f, 9.5f)
            curveTo(2f, 12.7875f, 2f, 14.4312f, 2.90796f, 15.5376f)
            curveTo(3.07418f, 15.7401f, 3.25989f, 15.9258f, 3.46243f, 16.092f)
            curveTo(4.51121f, 16.9528f, 6.04291f, 16.9975f, 9f, 16.9999f)
        }
    }.build()
}