// 来源：Material Symbols「deployed_code」（filled 填充风格）
// 原始：Material Symbols / VectorDrawable drawable/deployed_code_24.xml，viewport 960×960，含 group translateY=960
// 已把 translateY 折算进所有绝对 Y 坐标；相对命令（v/l/m/q/t）不受 translate 影响。
// 注意：此图标为「填充」风格且 viewport=960，与其余 HugeIcons 描边（stroke / 24×24）不同，
//       正式入 ui/icon/imagevector 时需决定：统一成 24×24 视口、或换 HugeIcons 的描边 server 图标。
package com.mine.minechat.ui.icon.imagevector

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

internal val IcSettingsProvider: ImageVector by lazy {
    ImageVector.Builder(
        name = "IcSettingsProvider",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 960f,
        viewportHeight = 960f,
    ).apply {
        path(fill = SolidColor(Color.Black)) {
            // 外层六边形徽章 + 内部 </> 与上箭头
            moveTo(160f, 708f)
            quadToRelative(-19f, -11f, -29.5f, -29f)
            reflectiveQuadTo(120f, 639f)
            verticalLineToRelative(-318f)
            quadToRelative(0f, -22f, 10.5f, -40f)
            reflectiveQuadToRelative(29.5f, -29f)
            lineToRelative(280f, -161f)
            quadToRelative(19f, -11f, 40f, -11f)
            reflectiveQuadToRelative(40f, 11f)
            lineToRelative(280f, 161f)
            quadToRelative(19f, 11f, 29.5f, 29f)
            reflectiveQuadToRelative(10.5f, 40f)
            verticalLineToRelative(318f)
            quadToRelative(0f, 22f, -10.5f, 40f)
            reflectiveQuadTo(800f, 708f)
            lineTo(520f, 869f)
            quadToRelative(-19f, 11f, -40f, 11f)
            reflectiveQuadToRelative(-40f, -11f)
            lineTo(160f, 708f)
            close()
            // 左括号 <
            moveTo(440f, 777f)
            verticalLineToRelative(-274f)
            lineTo(200f, 364f)
            verticalLineToRelative(274f)
            lineToRelative(240f, 139f)
            close()
            // 右括号 >
            moveToRelative(80f, 0f)
            lineToRelative(240f, -139f)
            verticalLineToRelative(-274f)
            lineTo(520f, 503f)
            verticalLineToRelative(274f)
            close()
            // 中间上箭头（菱形）
            moveToRelative(-40f, -343f)
            lineToRelative(237f, -137f)
            lineToRelative(-237f, -137f)
            lineToRelative(-237f, 137f)
            lineToRelative(237f, 137f)
            close()
            // 原始 path 尾部的空子路径（m320,-228 Z），无可见效果，略去
        }
    }.build()
}
