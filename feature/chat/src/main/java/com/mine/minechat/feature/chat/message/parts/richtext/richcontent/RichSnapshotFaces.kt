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
import com.mine.minechat.feature.chat.R

/**
 * 富内容**快照两种面**（B 类位图面 / A 类 SVG 面）——2026-10-12 卡顿取证埋点触
 * 300 行硬门，自 [RichContentBlockCard] 原样平移（纯搬运、显示逻辑一字不改，仅 `private` → `internal`
 * 以便原宿主调用）。拆出后宿主只留「请求纪律 + 粘性面 + 分派」。② 原生面已随 ② 净档
 * 分派废除（2026-10-15）整族删除。
 */

/** B 类快照显示：PNG 字节 → 位图（**解码移出主线程 + 字节预算 LRU**，T17 2026-10-12）。 */
@Composable
internal fun RasterSnapshot(
    bytes: ByteArray?,
    language: String,
    modifier: Modifier = Modifier,
) {
    // 首帧同步窥视：命中则直接出图（不经过「占位→替换」的一次闪）。未命中返回 null，
    // 由下方 await 单飞解码后填充——组合期不做任何解码，主线程零阻塞。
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
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(8.dp),
            )
        }
    }
}

/** A 类快照显示：SVG 字节 → coil-svg 矢量解码（ContentScale.Fit 等比贴面）。 */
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
