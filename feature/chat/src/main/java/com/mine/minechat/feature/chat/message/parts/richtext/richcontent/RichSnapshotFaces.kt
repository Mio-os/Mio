package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.svg.SvgDecoder
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.feature.chat.R

// 富内容快照两种面：B 类位图面（RasterSnapshot）与 A 类 SVG 面（SvgSnapshot），供快照卡分派显示。

// B 类快照显示：PNG 字节 → 位图。
@Composable
internal fun RasterSnapshot(
    bytes: ByteArray?,
    language: String,
    modifier: Modifier = Modifier,
) {
    // 首帧同步窥视：命中直接出图（不经「占位→替换」闪换）；未命中由 await 单飞解码，组合期零解码。
    val peeked = remember(bytes) { RichBitmapCache.peek(bytes) }
    var decoded by remember(bytes) { mutableStateOf(peeked) }
    LaunchedEffect(bytes) {
        if (decoded == null && bytes != null) decoded = RichBitmapCache.await(bytes)
    }
    val fallback = stringResource(R.string.chat_rich_snapshot)
    val bitmap = decoded
    if (bitmap != null) {
        Image(
            bitmap = bitmap,
            contentDescription = "$language $fallback",
            contentScale = ContentScale.Fit,
            modifier = modifier,
        )
    } else {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = fallback,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.textColors.secondary,
                modifier = Modifier.padding(8.dp),
            )
        }
    }
}

// A 类快照显示：SVG 字节 → coil-svg 矢量解码（ContentScale.Fit 等比贴面）。
@Composable
internal fun SvgSnapshot(
    svg: String,
    language: String,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    // 独立 ImageLoader：SvgDecoder 非默认组件——remember 懒缓存（重复组合不重建）
    val loader = remember { ImageLoader.Builder(context).components { add(SvgDecoder.Factory()) }.build() }
    val request = remember(svg) {
        ImageRequest.Builder(context)
            .data(svg.toByteArray(Charsets.UTF_8))
            .decoderFactory(SvgDecoder.Factory())
            .build()
    }
    AsyncImage(
        model = request,
        imageLoader = loader,
        contentDescription = "$language ${stringResource(R.string.chat_rich_snapshot)}",
        contentScale = ContentScale.Fit,
        modifier = modifier,
    )
}
