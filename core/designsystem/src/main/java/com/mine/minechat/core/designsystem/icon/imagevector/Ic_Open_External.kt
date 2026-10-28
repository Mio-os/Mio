package com.mine.minechat.core.designsystem.icon.imagevector

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import com.mine.minechat.core.designsystem.theme.Dimens

// 打开·外部（开放方框 + 右上斜出箭头，B 类富内容激活层「用其他应用打开」钮）。
// 源 design/SVG/share.svg（用户指定，2026-10-28 替换原「缺顶盖方框」自绘形）：
// 路径包围盒实测 (3,3)-(21,21) ⇒ 中心 (12,12)、最长边 18，天然满足 ui-rules §3.6 铁律 6 的
// 「中心归 (12,12)、最长边 ≈18」基准 ⇒ **无需 group 缩放平移，源坐标直接落 24 栅格**；
// 描边宽度 1.5f 与源文件一致（同 design/SVG 直译先例 Ic_Chat_New）。
internal val Ic_Open_External: ImageVector by lazy {
    ImageVector.Builder(
        name = "Ic_Open_External",
        defaultWidth = Dimens.iconMedium,
        defaultHeight = Dimens.iconMedium,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.5f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            // 开放方框：右上角留口（末段收到 (21,14) 前收笔于 (20.9999,13.9963)）
            moveTo(10.0017f, 3f)
            curveTo(7.05534f, 3.03208f, 5.41096f, 3.21929f, 4.31838f, 4.31188f)
            curveTo(2.99988f, 5.63037f, 2.99988f, 7.75248f, 2.99988f, 11.9966f)
            curveTo(2.99988f, 16.2409f, 2.99988f, 18.363f, 4.31838f, 19.6815f)
            curveTo(5.63688f, 21f, 7.75899f, 21f, 12.0032f, 21f)
            curveTo(16.2474f, 21f, 18.3695f, 21f, 19.688f, 19.6815f)
            curveTo(20.7808f, 18.5887f, 20.9678f, 16.9438f, 20.9999f, 13.9963f)
            // 右上开口（顶边 + 右边缺段）与斜出箭头
            moveTo(14f, 3f)
            horizontalLineTo(18f)
            curveTo(19.4142f, 3f, 20.1213f, 3f, 20.5607f, 3.43934f)
            curveTo(21f, 3.87868f, 21f, 4.58579f, 21f, 6f)
            verticalLineTo(10f)
            moveTo(20f, 4f)
            lineTo(12f, 12f)
        }
    }.build()
}
