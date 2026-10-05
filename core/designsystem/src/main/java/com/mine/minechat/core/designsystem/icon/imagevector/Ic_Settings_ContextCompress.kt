package com.mine.minechat.core.designsystem.icon.imagevector

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import com.mine.minechat.core.designsystem.theme.Dimens

// 设置·上下文压缩（上下两箭相对、指向中间横杠 = 「把两侧折向中线」；fill 风格）。
// ⚠ 自绘而非移植 Material Symbols：坐标即 24×24 原生画布给定（无 ÷40 / y+24 换算），
// 全部为轴对齐矩形 + 等腰三角，无需曲线、逐点可核。字形语义 = 压缩/折叠（不是「删除」也不是「下载」）。
internal val Ic_Settings_ContextCompress: ImageVector by lazy {
    ImageVector.Builder(
        name = "Ic_Settings_ContextCompress",
        defaultWidth = Dimens.iconMedium,
        defaultHeight = Dimens.iconMedium,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(fill = SolidColor(Color.Black)) {
            // 中间横杠（折叠后的落点）
            moveTo(4f, 11f)
            horizontalLineToRelative(16f)
            verticalLineToRelative(2f)
            horizontalLineTo(4f)
            close()
            // 上箭：箭杆 + 朝下的箭头
            moveTo(11f, 2f)
            horizontalLineToRelative(2f)
            verticalLineToRelative(3.5f)
            horizontalLineToRelative(-2f)
            close()
            moveTo(8.5f, 5.5f)
            horizontalLineToRelative(7f)
            lineTo(12f, 9.5f)
            close()
            // 下箭：朝上的箭头 + 箭杆
            moveTo(8.5f, 18.5f)
            horizontalLineToRelative(7f)
            lineTo(12f, 14.5f)
            close()
            moveTo(11f, 18.5f)
            horizontalLineToRelative(2f)
            verticalLineTo(22f)
            horizontalLineToRelative(-2f)
            close()
        }
    }.build()
}