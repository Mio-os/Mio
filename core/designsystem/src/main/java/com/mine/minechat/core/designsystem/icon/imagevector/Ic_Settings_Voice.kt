package com.mine.minechat.core.designsystem.icon.imagevector

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import com.mine.minechat.core.designsystem.theme.Dimens

// 设置·语音（五根竖起声波条，fill 风格；自绘，无外来 SVG 源）。
// 几何按「内容包围盒归一化」约定绘制：包围盒中心 = (12,12)、最长边（中间条高）= 18，
// 五条中心 x = 4/8/12/16/20、条宽 2（两端各 r=1 圆头）⇒ 横向 3..21 亦为 18。
// 语义 = 声音波形，同时覆盖「说出来」与「读出来」两个方向（ASR / TTS 共用一页）。
private val VoiceBarHeights = listOf(6f, 12f, 18f, 12f, 6f)
private val VoiceBarCenters = listOf(4f, 8f, 12f, 16f, 20f)
private const val VoiceBarHalfWidth = 1f
private const val VoiceBarCenterY = 12f

internal val Ic_Settings_Voice: ImageVector by lazy {
    ImageVector.Builder(
        name = "Ic_Settings_Voice",
        defaultWidth = Dimens.iconMedium,
        defaultHeight = Dimens.iconMedium,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(fill = SolidColor(Color.Black)) {
            VoiceBarCenters.forEachIndexed { index, centerX ->
                val halfHeight = VoiceBarHeights[index] / 2f
                val top = VoiceBarCenterY - halfHeight
                val bottom = VoiceBarCenterY + halfHeight
                val left = centerX - VoiceBarHalfWidth
                val right = centerX + VoiceBarHalfWidth
                moveTo(left, top + VoiceBarHalfWidth)
                lineTo(left, bottom - VoiceBarHalfWidth)
                quadTo(left, bottom, centerX, bottom)
                quadTo(right, bottom, right, bottom - VoiceBarHalfWidth)
                lineTo(right, top + VoiceBarHalfWidth)
                quadTo(right, top, centerX, top)
                quadTo(left, top, left, top + VoiceBarHalfWidth)
                close()
            }
        }
    }.build()
}
