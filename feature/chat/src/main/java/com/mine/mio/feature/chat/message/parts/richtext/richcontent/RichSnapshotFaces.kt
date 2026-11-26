package com.mine.mio.feature.chat.message.parts.richtext.richcontent

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.svg.SvgDecoder
import com.mine.mio.feature.chat.R

// A 类快照显示：SVG 字节 → coil-svg 矢量解码（ContentScale.Fit 等比贴面）。
@Composable
internal fun SvgSnapshot(
    payload: RichSnapshotPayload,
    cacheKey: String,
    language: String,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val loader = SingletonImageLoader.get(context)
    val request = remember(payload, cacheKey) {
        ImageRequest.Builder(context)
            .data(payload.svgBytes)
            .memoryCacheKey(cacheKey)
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
