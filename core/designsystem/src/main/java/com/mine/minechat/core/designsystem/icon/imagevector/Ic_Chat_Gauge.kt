package com.mine.minechat.core.designsystem.icon.imagevector

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import com.mine.minechat.core.designsystem.theme.Dimens

// 聊天·表盘（统计栏块 1「请求次数 + 输出速度」；源 design/SVG/统计1.svg，坐标 ×1.5 换算 16→24 画布，
// stroke 1→1.5 等比；表盘弧 + 指针 stroke、中心点 fill）
internal val Ic_Chat_Gauge: ImageVector by lazy {
    ImageVector.Builder(
        name = "Ic_Chat_Gauge",
        defaultWidth = Dimens.iconMedium,
        defaultHeight = Dimens.iconMedium,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        // 表盘半圆弧（0点刻度 → 底部）
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.5f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(5.106f, 19.644f)
            curveTo(3.743f, 18.281f, 2.814f, 16.543f, 2.438f, 14.652f)
            curveTo(2.062f, 12.761f, 2.255f, 10.8f, 2.993f, 9.019f)
            curveTo(3.731f, 7.237f, 4.98f, 5.715f, 6.584f, 4.643f)
            curveTo(8.187f, 3.572f, 10.072f, 3.0f, 12.0f, 3.0f)
            curveTo(13.928f, 3.0f, 15.813f, 3.572f, 17.417f, 4.643f)
            curveTo(19.02f, 5.715f, 20.27f, 7.237f, 21.008f, 9.019f)
            curveTo(21.745f, 10.8f, 21.938f, 12.761f, 21.562f, 14.652f)
            curveTo(21.186f, 16.543f, 20.258f, 18.281f, 18.894f, 19.644f)
        }
        // 指针（中心 → 右上刻度）
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.5f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(12f, 12.75f)
            lineTo(17.417f, 7.333f)
        }
        // 中心圆点
        path(fill = SolidColor(Color.Black)) {
            moveTo(12f, 14.625f)
            curveTo(13.036f, 14.625f, 13.875f, 13.786f, 13.875f, 12.75f)
            curveTo(13.875f, 11.714f, 13.036f, 10.875f, 12f, 10.875f)
            curveTo(10.964f, 10.875f, 10.125f, 11.714f, 10.125f, 12.75f)
            curveTo(10.125f, 13.786f, 10.964f, 14.625f, 12f, 14.625f)
            close()
        }
    }.build()
}
