package com.mine.mio.core.contentui.render

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import com.mine.mio.core.contentui.R
import com.mine.mio.core.designsystem.component.ShimmerBox
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.mioTween
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors
import dev.chrisbanes.haze.HazeState

// 图片块私有尺寸（集中声明，见 design/claude/ui-rules.md §3.7）
private val ImageBlockInnerPadding = 8.dp
private val ImageBlockInnerCorner = 10.dp
private val ImageBlockMinHeight = 72.dp
private val ImageBlockMaxHeight = 420.dp
private val ImageBlockMinSafeWidth = 1.dp
private val ImageBlockErrorIconSize = 40.dp
private const val ImageBlockDefaultPlaceholderAspect = 1.6f
private const val ImageBlockHeightAnimMillis = 220
private const val ImageBlockFadeInMillis = 180

internal data class MarkdownImageBoxGeometry(
    val height: Dp,
    val cropped: Boolean,
)

// 按可用宽度与已知/未知宽高比计算图片展示高：
// - 未知宽高比：中性 16:10 骨架占位，保留明确加载反馈；
// - 已知宽高比：常规图完整展示，超长竖图封顶 ImageBlockMaxHeight（420dp）裁切，点击全屏看完整原图。
internal fun computeMarkdownImageGeometry(
    availableWidth: Dp,
    aspectRatio: Float?,
    maxHeight: Dp = ImageBlockMaxHeight,
): MarkdownImageBoxGeometry {
    val safeWidth = availableWidth.coerceAtLeast(ImageBlockMinSafeWidth)
    if (aspectRatio == null || !aspectRatio.isFinite() || aspectRatio <= 0f) {
        val placeholder = (safeWidth / ImageBlockDefaultPlaceholderAspect).coerceIn(ImageBlockMinHeight, maxHeight)
        return MarkdownImageBoxGeometry(height = placeholder, cropped = false)
    }
    val natural = safeWidth / aspectRatio
    val cropped = natural > maxHeight
    return MarkdownImageBoxGeometry(
        height = natural.coerceIn(ImageBlockMinHeight, maxHeight),
        cropped = cropped,
    )
}

// Markdown 图片块：外框同代码块（表面风格槽 imageBlock + shapes.large 圆角），内部采用普通 AsyncImage（零子组合）。
// 首次加载由圆角框内无过冲 tween 缓动平滑过渡到真实高度，避免单帧硬跳与外层列表回拽抖动；
// 命中磁盘/内存比例缓存时首帧即占准真高（零动画零位移）。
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
            .then(if (onClick == null) Modifier else Modifier.clip(contour).clickable(onClick = onClick)),
        contentAlignment = Alignment.Center,
    ) {
        ImageBlockAsyncImage(src = src)
    }
}

@Composable
private fun ImageBlockAsyncImage(src: String) {
    var state by remember(src) { mutableStateOf<AsyncImagePainter.State>(AsyncImagePainter.State.Empty) }
    var aspect by remember(src) { mutableStateOf(MarkdownImageAspectCache.get(src)) }
    val shapes = com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit.current.shapes
    val innerShape = remember(shapes) { shapes.shapeFor(ImageBlockInnerCorner) }
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .padding(ImageBlockInnerPadding),
    ) {
        val geometry = computeMarkdownImageGeometry(availableWidth = maxWidth, aspectRatio = aspect)
        val displayHeight by animateDpAsState(
            targetValue = geometry.height,
            animationSpec = mioTween(durationMillis = ImageBlockHeightAnimMillis, easing = FastOutSlowInEasing),
            label = "markdownImageHeight",
        )
        val imageAlpha by animateFloatAsState(
            targetValue = if (state is AsyncImagePainter.State.Success) 1f else 0f,
            animationSpec = mioTween(durationMillis = ImageBlockFadeInMillis),
            label = "markdownImageAlpha",
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(displayHeight)
                .clip(innerShape),
            contentAlignment = Alignment.Center,
        ) {
            // ContentScale.Crop 在常规图稳态下与 FillWidth 像素一致；
            // 在首次展开过渡期与超长图 420dp 封顶态下均保持满宽居中无灰边，不产生比例拉扯。
            AsyncImage(
                model = src,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                onState = { next ->
                    state = next
                    if (next is AsyncImagePainter.State.Success) {
                        val w = next.result.image.width
                        val h = next.result.image.height
                        if (w > 0 && h > 0) {
                            val ratio = w.toFloat() / h.toFloat()
                            MarkdownImageAspectCache.put(src, ratio)
                            aspect = MarkdownImageAspectCache.get(src) ?: ratio
                        }
                    }
                },
                modifier = Modifier
                    .matchParentSize()
                    .graphicsLayer { alpha = imageAlpha },
            )
            when (state) {
                is AsyncImagePainter.State.Empty, is AsyncImagePainter.State.Loading -> {
                    ShimmerBox(modifier = Modifier.matchParentSize(), shape = innerShape)
                }
                is AsyncImagePainter.State.Error -> {
                    Icon(
                        imageVector = LocalMioIconPack.current.resolve(MioIconKey.AttachImage),
                        contentDescription = stringResource(R.string.chat_image_load_failed),
                        modifier = Modifier.size(ImageBlockErrorIconSize),
                        tint = MaterialTheme.styleColors.colorScheme.onSurfaceVariant,
                    )
                }
                is AsyncImagePainter.State.Success -> Unit
            }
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
