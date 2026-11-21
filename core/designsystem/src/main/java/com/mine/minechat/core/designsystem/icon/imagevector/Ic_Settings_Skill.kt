package com.mine.minechat.core.designsystem.icon.imagevector

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import com.mine.minechat.core.designsystem.theme.Dimens

// 设置·技能（四角闪星 sparkle，fill 风格；24×24 画布自绘：主星 + 右上伴星，寓意「按需点亮的能力包」；
// 功能配置入口（知识库下方、记忆上方））
internal val Ic_Settings_Skill: ImageVector by lazy {
    ImageVector.Builder(
        name = "Ic_Settings_Skill",
        defaultWidth = Dimens.iconMedium,
        defaultHeight = Dimens.iconMedium,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        // 主四角闪星：中心 (10.5, 13.5)，四臂菱形星
        path(fill = SolidColor(Color.Black)) {
            moveTo(10.5f, 6.5f)
            lineTo(12.1f, 11.9f)
            lineTo(17.5f, 13.5f)
            lineTo(12.1f, 15.1f)
            lineTo(10.5f, 20.5f)
            lineTo(8.9f, 15.1f)
            lineTo(3.5f, 13.5f)
            lineTo(8.9f, 11.9f)
            close()
        }
        // 右上伴星：中心 (17.8, 6.2)，小四角星（fill 同款保持实心语言统一）
        path(fill = SolidColor(Color.Black)) {
            moveTo(17.8f, 3.4f)
            lineTo(18.7f, 5.3f)
            lineTo(20.6f, 6.2f)
            lineTo(18.7f, 7.1f)
            lineTo(17.8f, 9f)
            lineTo(16.9f, 7.1f)
            lineTo(15f, 6.2f)
            lineTo(16.9f, 5.3f)
            close()
        }
    }.build()
}
