package com.mine.minechat.feature.chat.background

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.tooling.preview.Preview
import coil3.compose.AsyncImage
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.Assistant

/**
 * 助手聊天背景（复刻 MR）：始终铺一层 [MaterialTheme.colorScheme.background] 兜底，
 * 之上按优先级渲染「渐变背景」或「背景图 + 渐变遮罩」；无背景时退回纯色底。
 * 该层即是毛玻璃的 hazeSource：模糊纯色 = 不可见，模糊渐变/背景图才出「毛」。
 */
@Composable
fun AssistantBackground(
    assistant: Assistant?,
    modifier: Modifier = Modifier,
) {
    val backgroundColor = MaterialTheme.colorScheme.background
    val a = assistant
    Box(modifier = modifier.background(backgroundColor)) {
        if (a != null && a.useGradientBackground) {
            MeshGradientBackground(Modifier.fillMaxSize())
        } else if (a != null && a.background.isNotBlank()) {
            val backgroundOpacity = a.backgroundOpacity.coerceIn(0f, 1f)
            AsyncImage(
                model = a.background,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .alpha(backgroundOpacity),
            )
            // 全屏渐变遮罩（背景色 0.2 → 0.5，压暗图片保证前景可读）
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                backgroundColor.copy(alpha = 0.2f),
                                backgroundColor.copy(alpha = 0.5f),
                            ),
                        ),
                    ),
            )
        }
    }
}

@Preview(showBackground = true, widthDp = 400, heightDp = 800)
@Composable
private fun AssistantBackgroundGradientPreview() {
    MineChatTheme {
        AssistantBackground(assistant = Assistant(id = "a", name = "A", avatar = "A", systemPrompt = "", modelId = "", useGradientBackground = true))
    }
}

@Preview(showBackground = true, widthDp = 400, heightDp = 800)
@Composable
private fun AssistantBackgroundNonePreview() {
    MineChatTheme {
        AssistantBackground(assistant = null)
    }
}