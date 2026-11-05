package com.mine.minechat.core.designsystem.icon.imagevector

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import com.mine.minechat.core.designsystem.theme.Dimens

// 设置·语音（五根竖起声波条，fill 风格，自绘）：ASR / TTS 共用一枚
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
