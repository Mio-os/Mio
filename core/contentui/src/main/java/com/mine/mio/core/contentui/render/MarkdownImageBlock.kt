package com.mine.mio.core.contentui.render

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import com.mine.mio.core.contentui.R
import com.mine.mio.core.designsystem.component.ShimmerBox
import com.mine.mio.core.designsystem.icon.AppIcons
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.surface
import dev.chrisbanes.haze.HazeState

// 图片块私有尺寸（集中声明，见 design/claude/ui-rules.md §3.7）
private val ImageBlockInnerPadding = 8.dp
private val ImageBlockPlaceholderHeight = 160.dp
private val ImageBlockErrorIconSize = 40.dp

// Markdown 图片块：外框同代码块（表面风格槽 imageBlock + shapes.large 圆角），内部采用普通 AsyncImage（零子组合）。
@Composable
fun MarkdownImageBlock(
    src: String,
    modifier: Modifier = Modifier,
    hazeState: HazeState? = null,
    onClick: (() -> Unit)? = null,
) {
    val contour = MaterialTheme.shapes.large
    val style = LocalSurfaceEngine.current.surface(SurfaceSlot.ImageBlock, hazeState).respectMessageSurface()
    Box(
        modifier = modifier
            .surface(style, contour, hazeState)
            .then(if (onClick == null) Modifier else Modifier.clickable(onClick = onClick)),
        contentAlignment = Alignment.Center,
    ) {
        ImageBlockAsyncImage(src = src)
    }
}

// Coil 异步图像本体：按官方列表推荐改用普通 AsyncImage + onState 叠放加载/失败态，替代 SubcomposeAsyncImage 子组合。
@Composable
private fun ImageBlockAsyncImage(src: String) {
    var state by remember(src) { mutableStateOf<AsyncImagePainter.State>(AsyncImagePainter.State.Empty) }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(ImageBlockInnerPadding),
        contentAlignment = Alignment.Center,
    ) {
        AsyncImage(
            model = src,
            contentDescription = null,
            contentScale = ContentScale.FillWidth,
            onState = { state = it },
            modifier = Modifier.fillMaxWidth(),
        )
        when (state) {
            is AsyncImagePainter.State.Empty, is AsyncImagePainter.State.Loading -> {
                ShimmerBox(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(ImageBlockPlaceholderHeight),
                )
            }
            is AsyncImagePainter.State.Error -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(ImageBlockPlaceholderHeight),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = AppIcons.Composer_Image,
                        contentDescription = stringResource(R.string.chat_image_load_failed),
                        modifier = Modifier.size(ImageBlockErrorIconSize),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            is AsyncImagePainter.State.Success -> Unit
        }
    }
}

@Preview(showBackground = true, widthDp = 360)
@Composable
private fun MarkdownImageBlockPreview() {
    MioTheme {
        MarkdownImageBlock(
            src = "https://storage.moegirl.org.cn/moegirl/commons/2/22/Moegirlpedia-logo.png",
        )
    }
}
