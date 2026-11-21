package com.mine.minechat.core.designsystem.component

import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import coil3.BitmapImage
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.size.Size
import com.mine.minechat.core.model.cache.SynchronizedLruCache

// 图片引用判定：绝对路径或 http(s)/file URL；单字符头像值不命中
internal fun String.looksLikeImageRef(): Boolean =
    startsWith("/") || startsWith("http://") || startsWith("https://") || startsWith("file:")

// 头像 / 实体图标图片（EntityIcon 真实图片分支的底座）：固定解码尺寸 + 进程内同步缓存，
// 转场目标端首帧直接画真图；Coil 仍是唯一加载通道
@Composable
internal fun EntityImage(
    model: String,
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
    contentScale: ContentScale = ContentScale.Crop,
) {
    // 组合期同步查：命中即首帧就有图；未命中才回落异步加载
    val cached = remember(model) { EntityImageCache.get(model) }
    if (cached != null) {
        Image(
            bitmap = cached,
            contentDescription = contentDescription,
            contentScale = contentScale,
            modifier = modifier,
        )
    } else {
        EntityImageAsync(model, modifier, contentDescription, contentScale)
    }
}

// 未命中路径：固定尺寸请求 Coil，成功即写回 EntityImageCache
@Composable
private fun EntityImageAsync(
    model: String,
    modifier: Modifier,
    contentDescription: String?,
    contentScale: ContentScale,
) {
    AsyncImage(
        model = ImageRequest.Builder(LocalContext.current)
            .data(model)
            .size(EntityImageDecodeSize)
            .build(),
        contentDescription = contentDescription,
        contentScale = contentScale,
        modifier = modifier,
        // 写回只取原图引用包一层 ImageBitmap，不拷贝；非位图实现（动图等）不缓存
        onSuccess = { success ->
            (success.result.image as? BitmapImage)?.bitmap
                ?.asImageBitmap()
                ?.let { EntityImageCache.put(model, it) }
        },
    )
}

// 头像解码尺寸（px)：覆盖最大显示档位（88dp × 3.5 = 308px，取 320 留余量）；两端必须同值
private val EntityImageDecodeSize = Size(320, 320)

// 已解码头像的进程内同步缓存（跨页面/跨转场复用）：键 = 图片引用字符串；
// 头像文件名带时间戳、重选必换名，键天然不失效；读写分居两处故用 SynchronizedLruCache
internal object EntityImageCache {

    // 容量：覆盖「列表 ↔ 详情」多次来回所需的活跃头像数
    internal const val MAX_ENTRIES = 8

    private val store = SynchronizedLruCache<String, ImageBitmap>(MAX_ENTRIES)

    fun get(model: String): ImageBitmap? = store.get(model)

    fun put(model: String, image: ImageBitmap) {
        store.put(model, image)
    }
}