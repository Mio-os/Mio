package com.mine.minechat.core.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import coil3.compose.AsyncImage
import com.mine.minechat.core.designsystem.theme.style.Backdrop
import com.mine.minechat.core.designsystem.theme.style.LocalBackdrop
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource

// 页面/容器背景公共件（D15）：纯色兜底 + 自定义层（渐变/动效）或图片 + 渐变压暗遮罩；
// 自带采样源（hazeSource）并向子树 provide LocalBackdrop——玻璃表面取最近祖先背景。
// 聊天页 AssistantBackground 是首个消费者；任意页面/侧边栏可各自配背景（嵌套 depth+1，
// 子树玻璃自动改采本层背景）。
@Composable
fun PageBackdrop(
    hazeState: HazeState = remember { HazeState() },
    depth: Int = 0,
    modifier: Modifier = Modifier,
    baseColor: Color = MaterialTheme.colorScheme.background,
    // 自定义背景层（渐变/动效）；非空时优先于 imageModel
    gradientContent: (@Composable () -> Unit)? = null,
    imageModel: Any? = null,
    imageOpacity: Float = 1f,
    imageContent: (@Composable (cover: @Composable () -> Unit) -> Unit)? = null,
    content: @Composable () -> Unit = {},
) {
    val backdrop = remember(hazeState, depth) { Backdrop(hazeState, depth) }
    CompositionLocalProvider(LocalBackdrop provides backdrop) {
        // 采样源挂背景层外侧、底色画在内侧——底色与各内容层都进采样（与聊天页原链序一致）
        Box(modifier = modifier.hazeSource(hazeState).background(baseColor)) {
            if (gradientContent != null) {
                gradientContent()
            } else if (imageModel != null) {
                val imageModifier = Modifier.fillMaxSize().alpha(imageOpacity.coerceIn(0f, 1f))
                if (imageContent == null) {
                    BackdropImage(imageModel, imageModifier)
                } else {
                    Box(imageModifier) {
                        imageContent { BackdropImage(imageModel, Modifier.fillMaxSize()) }
                    }
                }
                // 全屏渐变遮罩（背景色 0.2 → 0.5，压暗图片保证前景可读）
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(
                                    baseColor.copy(alpha = 0.2f),
                                    baseColor.copy(alpha = 0.5f),
                                ),
                            ),
                        ),
                )
            }
            content()
        }
    }
}

@Composable
private fun BackdropImage(model: Any, modifier: Modifier) {
    AsyncImage(
        model = model,
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = modifier,
    )
}
