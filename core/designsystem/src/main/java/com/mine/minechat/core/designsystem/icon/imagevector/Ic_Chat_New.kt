package com.mine.minechat.core.designsystem.icon.imagevector

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import com.mine.minechat.core.designsystem.theme.Dimens

// 新建会话（环形箭头包着中心加号）：源 design/SVG/new-session.svg（DSH 侧栏 New Session 图标，
// 已按 1.5x 缩放到 24 栅格——坐标原样落 0..24，不做换算）。描边风格：stroke 1.5 与源一致，
// 物理线宽与既有描边图标（Ic_Settings_WorldBook / Ic_Chat_Gauge）同档，不缩不发虚；
// 端点/拐角沿用 SVG 默认（butt / miter，源文件未声明 linecap），不擅自改圆头。
// 包围盒核对（ui-rules §3.6-6）：曲线极值 x 2.2504..21.7502、y 2.2506..21.7504 ⇒ 字形 19.5×19.5、
// 中心 (12.0003, 12.0005)（含描边半边 0.75 后仍中心不变）——**天然满足「中心 (12,12)」**，故不加
// group 归一化（再缩到 18 只会把线宽压到 1.38、与同栏其它图标不齐）。最长边 19.5 属 Material Symbols
// 满栅格一族（Ic_Chat_CopyOutline 20、Ic_Settings_Moon 19 同档）。
internal val Ic_Chat_New: ImageVector by lazy {
    ImageVector.Builder(
        name = "Ic_Chat_New",
        defaultWidth = Dimens.iconMedium,
        defaultHeight = Dimens.iconMedium,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.5f,
        ) {
            // 环形弧：左下起笔 → 顺时针绕一圈 → 尾巴收在同侧下方（终点即源 SVG 的收笔点）
            moveTo(3.5564f, 16.8752f)
            curveTo(2.3812f, 14.8393f, 1.981f, 12.4475f, 2.4295f, 10.1401f)
            curveTo(2.8781f, 7.8327f, 4.1451f, 5.7649f, 5.9974f, 4.3177f)
            curveTo(7.8496f, 2.8704f, 10.1624f, 2.1411f, 12.5098f, 2.2639f)
            curveTo(14.8572f, 2.3867f, 17.0813f, 3.3534f, 18.7723f, 4.9861f)
            curveTo(20.4638f, 6.619f, 21.5081f, 8.8081f, 21.7131f, 11.1501f)
            curveTo(21.918f, 13.4921f, 21.27f, 15.8293f, 19.888f, 17.7313f)
            curveTo(18.5063f, 19.6332f, 16.4837f, 20.9719f, 14.1929f, 21.5006f)
            curveTo(12.2804f, 21.942f, 10.2884f, 21.7941f, 8.4748f, 21.0907f)
            curveTo(7.7568f, 20.8122f, 7.1544f, 20.2398f, 6.398f, 20.0951f)
            curveTo(5.5112f, 19.9252f, 4.4289f, 20.3397f, 3.0569f, 21.5006f)
        }
        path(
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.5f,
        ) {
            // 中心加号：竖臂
            moveTo(12f, 7.5f)
            verticalLineTo(16.5f)
        }
        path(
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.5f,
        ) {
            // 中心加号：横臂
            moveTo(7.5f, 12f)
            horizontalLineTo(16.5f)
        }
    }.build()
}
