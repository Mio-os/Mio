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
import com.mine.mio.core.model.Assistant
import dev.chrisbanes.haze.HazeState

// 助理聊天背景：PageBackdrop 首个实例——MeshGradient 渐变或背景图 + 渐变遮罩由助手配置驱动；无背景退回纯色底
@Composable
fun AssistantBackground(
    assistant: Assistant?,
    hazeState: HazeState,
    modifier: Modifier = Modifier,
    staticBackdrop: StaticBlurredBackdropState? = null,
) {
    val backgroundColor = MaterialTheme.colorScheme.background
    val imagePath = assistant?.takeUnless { it.useGradientBackground }
        ?.background?.takeIf { it.isNotBlank() }
    val motionPhotoPath = imagePath?.takeIf(::isLocalJpegBackground)
    var liveVideoActive by remember(motionPhotoPath) { mutableStateOf(false) }
    PageBackdrop(
        hazeState = hazeState,
        baseColor = backgroundColor,
        modifier = modifier,
        gradientContent = if (assistant?.useGradientBackground == true) {
            { MeshGradientBackground(Modifier.fillMaxSize()) }
        } else {
            null
        },
        imageModel = imagePath,
        imageOpacity = assistant?.backgroundOpacity ?: 1f,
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
private fun AssistantBackgroundGradientPreview() {
    MioTheme {
        AssistantBackground(
            assistant = Assistant(id = "a", name = "A", avatar = "A", modelId = "", useGradientBackground = true),
            hazeState = HazeState(),
        )
    }
}

@Preview(showBackground = true, widthDp = 400, heightDp = 800)
@Composable
private fun AssistantBackgroundNonePreview() {
    MioTheme {
        AssistantBackground(assistant = null, hazeState = HazeState())
    }
}
