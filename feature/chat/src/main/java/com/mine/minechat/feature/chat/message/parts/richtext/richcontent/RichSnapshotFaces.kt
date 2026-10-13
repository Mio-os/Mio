package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.svg.SvgDecoder
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.feature.chat.R

/**
 * 富内容**快照三种面**（② 原生面 / B 类位图面 / A 类 SVG 面）——2026-10-12 卡顿取证埋点触
 * 300 行硬门，自 [RichContentBlockCard] 原样平移（纯搬运、显示逻辑一字不改，仅 `private` → `internal`
 * 以便原宿主调用）。拆出后宿主只留「请求纪律 + 粘性面 + 分派」。
 */

/**
 * ② 原生面（T11，净档）：块级树 → [RichHtmlContent] 直接组合——**内在量高**（无 aspectRatio
 * 预留）、卡内自带视图态交互（details 折叠）。**零激活入口**（无展开钮/长按）：激活层 = ③ 的
 * 活 WebView 专属，净档走 ② 的零实例验收线；内容已全量在卡，激活无增量信息。
 */
@Composable
internal fun NativeFace(
    blocks: List<RichHtmlBlock>,
    language: String,
    onCopy: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val contour = MaterialTheme.shapes.large
    Box(
        modifier = modifier
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, contour)
            .clip(contour)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(8.dp),
    ) {
        RichHtmlContent(
            blocks = blocks,
            modifier = Modifier.fillMaxWidth(),
        )
        // 原生面文本不可选中 ⇒ 同款左上复制钮（块源码直达，与快照面一致）
        IconButton(onClick = onCopy, modifier = Modifier.align(Alignment.TopStart)) {
            Icon(
                imageVector = AppIcons.Chat_CopyOutline,
                contentDescription = stringResource(R.string.chat_rich_copy_code),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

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
