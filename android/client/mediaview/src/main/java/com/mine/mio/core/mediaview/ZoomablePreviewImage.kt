package com.mine.mio.core.mediaview

import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.center
import androidx.compose.ui.unit.toOffset
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.compose.SubcomposeAsyncImage
import com.mine.mio.core.designsystem.component.MioCircularProgressIndicator
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.extendColors
import com.mine.mio.core.designsystem.theme.mioBorders

// 全屏预览手势参数（私有，仅本文件使用）
private const val MinZoomScale = 1f       // 缩放下限 = 铺满即原大
private const val MaxZoomScale = 5f       // 缩放上限
private const val DoubleTapScale = 2.5f   // 双击直达档位（再双击回 1x）
// 占位尺寸
private val PreviewProgressSize = 36.dp   // 加载中白色圈进度
private val PreviewErrorIconSize = 56.dp  // 失败态图片图标

// 可缩放全屏预览图：黑底居中 Fit，双指捏合缩放 1x–5x + 平移钳制，双击 2.5x↔1x，单击回调关闭。
// 加载中/失败显示居中占位。
@Composable
internal fun ZoomablePreviewImage(
    model: Any,
    onSingleTap: () -> Unit,
    modifier: Modifier = Modifier,
    imageLoader: ImageLoader = SingletonImageLoader.get(LocalContext.current),
    imageModifier: Modifier = Modifier,
    aspectRatio: Float? = null,
    placeholder: Painter? = null,
) {
    var scale by remember(model) { mutableFloatStateOf(1f) }
    var offset by remember(model) { mutableStateOf(Offset.Zero) }
    val dismiss by rememberUpdatedState(onSingleTap)
    val contentScale = if (aspectRatio == null) ContentScale.Fit else ContentScale.Crop
    BoxWithConstraints(
        modifier = modifier
            .pointerInput(model) {
                detectTransformGestures { _, pan, zoom, _ ->
                    scale = (scale * zoom).coerceIn(MinZoomScale, MaxZoomScale)
                    offset = clampPan(offset + pan, scale, size)
                }
            }
            .pointerInput(model) {
                detectTapGestures(
                    onTap = { dismiss() },
                    onDoubleTap = { tap ->
                        if (scale > MinZoomScale) {
                            scale = MinZoomScale
                            offset = Offset.Zero
                        } else {
                            scale = DoubleTapScale
                            // 把点击点带回屏幕中心：层绕中心缩放，平移量 = (中心 - 点击点) × 档位
                            offset = clampPan((size.center.toOffset() - tap) * DoubleTapScale, DoubleTapScale, size)
                        }
                    },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        val imageSize = if (aspectRatio == null) {
            Modifier.fillMaxSize()
        } else {
            val width = minOf(maxWidth, maxHeight * aspectRatio)
            Modifier.size(width, width / aspectRatio)
        }
        SubcomposeAsyncImage(
            model = model,
            imageLoader = imageLoader,
            contentDescription = null,
            contentScale = contentScale,
            modifier = imageModifier.then(imageSize).graphicsLayer {
                scaleX = scale
                scaleY = scale
                translationX = offset.x
                translationY = offset.y
            },
            loading = { LoadingPreviewImage(placeholder, contentScale) },
            error = { PreviewImageError() },
        )
    }
}

@Composable
private fun PreviewImageError() {
    PreviewPlaceholder {
        Icon(
            imageVector = LocalMioIconPack.current.resolve(MioIconKey.AttachImage),
            contentDescription = null,
            modifier = Modifier.size(PreviewErrorIconSize),
            tint = MaterialTheme.extendColors.onScrim.copy(alpha = 0.7f),
        )
    }
}

@Composable
private fun LoadingPreviewImage(placeholder: Painter?, contentScale: ContentScale) {
    if (placeholder != null) {
        Image(placeholder, contentDescription = null, Modifier.fillMaxSize(), contentScale = contentScale)
    } else {
        PreviewPlaceholder {
            MioCircularProgressIndicator(
                modifier = Modifier.size(PreviewProgressSize),
                color = MaterialTheme.extendColors.onScrim,
                strokeWidth = MaterialTheme.mioBorders.strong,
            )
        }
    }
}

// 居中占位（加载中/失败共用黑底居中版式）。
@Composable
private fun PreviewPlaceholder(content: @Composable () -> Unit) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { content() }
}

// 拖动平移钳制：倍率 s 时每方向最多平移 size×(s-1)/2，图缘不缩进视口内。
private fun clampPan(offset: Offset, scale: Float, size: IntSize): Offset {
    val maxX = size.width * (scale - 1f) / 2f
    val maxY = size.height * (scale - 1f) / 2f
    return Offset(
        x = offset.x.coerceIn(-maxX, maxX),
        y = offset.y.coerceIn(-maxY, maxY),
    )
}

@Preview(widthDp = 360, heightDp = 640, showBackground = true, backgroundColor = 0xFF000000)
@Composable
private fun ZoomablePreviewImagePreview() {
    ZoomablePreviewImage(
        model = "https://storage.moegirl.org.cn/moegirl/commons/2/22/Moegirlpedia-logo.png",
        onSingleTap = {},
        modifier = Modifier.fillMaxSize(),
    )
}
