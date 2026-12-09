package com.mine.mio.feature.chat.background

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.component.PageBackdrop
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.StaticBlurredBackdropState
import com.mine.mio.core.model.ChatBackgroundSettings
import dev.chrisbanes.haze.HazeState

// 聊天背景层（由「偏好设置 → 外观 → 聊天背景」全局驱动）：MeshGradient 渐变或图片/实况图 + 透明度，无背景退回纯色底。
@Composable
fun ChatBackground(
    settings: ChatBackgroundSettings,
    hazeState: HazeState,
    modifier: Modifier = Modifier,
    staticBackdrop: StaticBlurredBackdropState? = null,
) {
    val backgroundColor = MaterialTheme.colorScheme.background
    val imagePath = settings.takeUnless { it.useGradientBackground }
        ?.activeBackground?.takeIf { it.isNotBlank() }
    val motionPhotoPath = imagePath?.takeIf(::isLocalJpegBackground)
    var liveVideoActive by remember(motionPhotoPath) { mutableStateOf(false) }
    PageBackdrop(
        hazeState = hazeState,
        baseColor = backgroundColor,
        modifier = modifier,
        gradientContent = if (settings.useGradientBackground) {
            { MeshGradientBackground(Modifier.fillMaxSize()) }
        } else {
            null
        },
        imageModel = imagePath,
        imageOpacity = settings.backgroundOpacity,
        imageContent = if (motionPhotoPath != null) {
            { cover ->
                MotionPhotoBackground(
                    path = motionPhotoPath,
                    cover = cover,
                    onLiveVideoActive = { liveVideoActive = it },
                )
            }
        } else {
            null
        },
        staticBackdrop = staticBackdrop,
        dynamicVideoActive = liveVideoActive,
    )
}

@Preview(showBackground = true, widthDp = 400, heightDp = 800)
@Composable
private fun ChatBackgroundGradientPreview() {
    MioTheme {
        ChatBackground(
            settings = ChatBackgroundSettings(useGradientBackground = true),
            hazeState = HazeState(),
        )
    }
}

@Preview(showBackground = true, widthDp = 400, heightDp = 800)
@Composable
private fun ChatBackgroundNonePreview() {
    MioTheme {
        ChatBackground(settings = ChatBackgroundSettings(), hazeState = HazeState())
    }
}
