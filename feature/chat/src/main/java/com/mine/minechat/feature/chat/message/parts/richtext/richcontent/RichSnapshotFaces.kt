package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.svg.SvgDecoder
import com.mine.minechat.feature.chat.R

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
