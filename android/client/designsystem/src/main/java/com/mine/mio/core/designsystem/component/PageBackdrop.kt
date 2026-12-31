package com.mine.mio.core.designsystem.component

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.toBitmap
import com.mine.mio.core.designsystem.theme.style.Backdrop
import com.mine.mio.core.designsystem.theme.style.LocalBackdrop
import com.mine.mio.core.designsystem.theme.style.LocalStaticBlurredBackdrop
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.StaticBlurredBackdropState
import com.mine.mio.core.designsystem.theme.style.bakeStaticBlurredWallpaper
import com.mine.mio.core.designsystem.theme.style.rememberStaticBlurredBackdropState
import com.mine.mio.core.designsystem.theme.styleColors
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val StaticBackdropBlurRadius = 20.dp
private const val MinStaticBackdropBlurDp = 4f

// 页面/容器背景公共件（D15）：纯色兜底 + 自定义层（渐变/动效）或图片 + 渐变压暗遮罩；
// 自带采样源（hazeSource）并同步维护静态一次性预模糊纹理（LocalStaticBlurredBackdrop），
// 供滚动列表内的毛玻璃气泡免每帧高斯模糊直接 blit 消费。
@Composable
fun PageBackdrop(
    hazeState: HazeState = remember { HazeState() },
    depth: Int = 0,
    modifier: Modifier = Modifier,
    baseColor: Color = MaterialTheme.styleColors.colorScheme.background,
    // 自定义背景层（渐变/动效）；非空时优先于 imageModel
    gradientContent: (@Composable () -> Unit)? = null,
    imageModel: Any? = null,
    imageOpacity: Float = 1f,
    imageContent: (@Composable (cover: @Composable () -> Unit) -> Unit)? = null,
    // 外部共享的静态预模糊状态（当内容与 PageBackdrop 为兄弟节点时由上层传入并 provide）
    staticBackdrop: StaticBlurredBackdropState? = null,
    // 正在播放实况视频时置 true，静态预模糊自动退回动态 Haze
    dynamicVideoActive: Boolean = false,
    content: @Composable () -> Unit = {},
) {
    val backdrop = remember(hazeState, depth) { Backdrop(hazeState, depth) }
    val resolvedStatic = staticBackdrop ?: rememberStaticBlurredBackdropState()
    var containerSize by remember { mutableStateOf(IntSize.Zero) }
    var decodedBitmap by remember(imageModel) { mutableStateOf<Bitmap?>(null) }
    val surfaceEngine = LocalSurfaceEngine.current
    val blurRadiusPx = with(LocalDensity.current) {
        if (surfaceEngine.staticBackdropBlurDp > 0f) {
            surfaceEngine.staticBackdropBlurDp.coerceAtLeast(MinStaticBackdropBlurDp) * density
        } else {
            StaticBackdropBlurRadius.toPx()
        }
    }

    val hasGradient = gradientContent != null
    val usePreBlurredImage = !dynamicVideoActive && !hasGradient && imageModel != null
    LaunchedEffect(dynamicVideoActive, hasGradient, imageModel, baseColor) {
        when {
            dynamicVideoActive -> resolvedStatic.setDynamic()
            !usePreBlurredImage -> resolvedStatic.setPassthroughTint(
                canvasColor = baseColor,
                hasGradient = hasGradient,
            )
            else -> if (decodedBitmap == null) resolvedStatic.setPreBlurredImage(null, canvasColor = baseColor)
        }
    }
    LaunchedEffect(usePreBlurredImage, decodedBitmap, containerSize, baseColor, imageOpacity, blurRadiusPx) {
        if (!usePreBlurredImage) return@LaunchedEffect
        val src = decodedBitmap ?: return@LaunchedEffect
        if (containerSize.width <= 0 || containerSize.height <= 0) return@LaunchedEffect
        val baked = withContext(Dispatchers.Default) {
            bakeStaticBlurredWallpaper(
                sourceBitmap = src,
                viewportWidthPx = containerSize.width,
                viewportHeightPx = containerSize.height,
                baseColor = baseColor,
                imageOpacity = imageOpacity,
                blurRadiusPx = blurRadiusPx,
            )
        }
        resolvedStatic.setPreBlurredImage(baked, canvasColor = baseColor)
    }

    CompositionLocalProvider(
        LocalBackdrop provides backdrop,
        LocalStaticBlurredBackdrop provides resolvedStatic,
    ) {
        // 采样源挂背景层外侧、底色画在内侧——底色与各内容层都进采样（与聊天页原链序一致）
        Box(
            modifier = modifier
                .onGloballyPositioned { coords ->
                    val sz = coords.size
                    if (sz != containerSize) containerSize = sz
                    resolvedStatic.updateBounds(
                        origin = coords.positionInWindow(),
                        size = sz,
                        screenOrigin = coords.positionOnScreen(),
                    )
                }
                .hazeSource(hazeState)
                .drawBehind { drawRect(baseColor) },
        ) {
            if (gradientContent != null) {
                gradientContent()
            } else if (imageModel != null) {
                val imageModifier = Modifier.fillMaxSize().alpha(imageOpacity.coerceIn(0f, 1f))
                if (imageContent == null) {
                    BackdropImage(imageModel, imageModifier, onBitmapDecoded = { decodedBitmap = it })
                } else {
                    Box(imageModifier) {
                        imageContent {
                            BackdropImage(imageModel, Modifier.fillMaxSize(), onBitmapDecoded = { decodedBitmap = it })
                        }
                    }
                }
                // 全屏渐变遮罩（背景色 0.2 → 0.5，压暗图片保证前景可读）
                val scrimBrush = Brush.verticalGradient(
                    colors = listOf(
                        baseColor.copy(alpha = 0.2f),
                        baseColor.copy(alpha = 0.5f),
                    ),
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .drawBehind { drawRect(scrimBrush) },
                )
            }
            content()
        }
    }
}

@Composable
private fun BackdropImage(
    model: Any,
    modifier: Modifier,
    onBitmapDecoded: (Bitmap) -> Unit,
) {
    AsyncImage(
        model = model,
        contentDescription = null,
        contentScale = ContentScale.Crop,
        onSuccess = { state ->
            runCatching { state.result.image.toBitmap() }.getOrNull()?.let(onBitmapDecoded)
        },
        modifier = modifier,
    )
}
