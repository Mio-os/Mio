package com.mine.minechat.core.designsystem.icon.imagevector

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import com.mine.minechat.core.designsystem.theme.Dimens

// 设置·工作环境（文件夹 + 右上 AI 四角星，fill 风格；源 design/SVG/workenv.svg = Material folder + auto_awesome 星组合，24×24 画布；功能配置入口（知识库下方）)
internal val Ic_Settings_WorkEnv: ImageVector by lazy {
    ImageVector.Builder(
        name = "Ic_Settings_WorkEnv",
        defaultWidth = Dimens.iconMedium,
        defaultHeight = Dimens.iconMedium,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(fill = SolidColor(Color.Black)) {
            // 文件夹外廓（Material folder）
            moveTo(10f, 4f)
            horizontalLineTo(4f)
            curveToRelative(-1.1f, 0f, -1.99f, 0.9f, -1.99f, 2f)
            lineTo(2f, 18f)
            curveToRelative(0f, 1.1f, 0.9f, 2f, 2f, 2f)
            horizontalLineToRelative(16f)
            curveToRelative(1.1f, 0f, 2f, -0.9f, 2f, -2f)
            verticalLineTo(8f)
            curveToRelative(0f, -1.1f, -0.9f, -2f, -2f, -2f)
            horizontalLineToRelative(-8f)
            close()
            // 右上四角星（AI 工作区标记，与文件夹外廓不重叠）
            moveTo(20.5f, 5.5f)
            lineToRelative(0.78f, -1.72f)
            lineTo(23f, 3f)
            lineToRelative(-1.72f, -0.78f)
            lineTo(20.5f, 0.5f)
            lineToRelative(-0.78f, 1.72f)
            lineTo(18f, 3f)
            lineToRelative(1.72f, 0.78f)
            close()
        }
    }.build()
}
