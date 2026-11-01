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

/** 图片引用判定：绝对路径（相册复制到私有目录）或 http(s)/file URL；单字符头像值不命中。 */
internal fun String.looksLikeImageRef(): Boolean =
    startsWith("/") || startsWith("http://") || startsWith("https://") || startsWith("file:")

/**
 * 头像 / 实体图标图片（[EntityIcon] 真实图片分支的底座）。
 *
 * **要解决什么**：
 * 这两处此前直接 `AsyncImage(model = path)`，于是转场两端各解各的码——
 *  1. **两端解码键不同**：`AsyncImage` 按布局约束取尺寸 ⇒ 设置页头 52dp / 资料页 88dp（助手系是
 *     列表 [EntityIcon] 32dp ↔ 详情 [EntityIcon] 96dp）请求不同尺寸，而 Coil 记忆缓存键含 `coil#size`
 *     ⇒ 源端已解码那份对目标端**不命中**，12MP 相册原图（落盘无下采样）的解码 + 数 MB 分配正好
 *     砸在转场开头几帧 = 那一下卡。**本件的固定解码尺寸**（两端同键）把解码挪回源端显示时机。
 *  2. **`AsyncImage` 天生异步**：目标端「先组合 → 拿到结果 → 下一帧才有图」⇒ 共享元素 overlay 画的
 *     目标端首帧**必然是空的**（飞行体第一帧空白，与解码快慢无关）。**本件的进程内同步缓存**让
 *     源端已解码的那份在目标端**组合期同步命中**，首帧直接画真图。
 *
 * Coil 仍是唯一加载通道（缓存只存「已经解出来的那份」，不自己读盘/解码）；转场 overlay 画目标端
 * entry 图层这一机制见 core:datastore ProfileMirror KDoc。
 */
@Composable
internal fun EntityImage(
    model: String,
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
    contentScale: ContentScale = ContentScale.Crop,
) {
    // 组合期同步查（主线程）：命中即首帧就有图；未命中才回落异步加载（罕见：本进程内首次显示该图）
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

/** 未命中路径：固定尺寸请求 Coil，成功即把解出来的位图写回 [EntityImageCache]（供下一个组合同步命中）。 */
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
        // 写回只做「取原图引用 + 包一层 ImageBitmap」：BitmapImage 走原样引用，不拷贝、不占主线程，
        // 故无需协程；非位图实现（动图等）不缓存——罕见，回落异步即可
        onSuccess = { success ->
            (success.result.image as? BitmapImage)?.bitmap
                ?.asImageBitmap()
                ?.let { EntityImageCache.put(model, it) }
        },
    )
}

/**
 * 头像解码尺寸（px）：覆盖当前全部显示档位——资料页 88dp 最大，88dp × 3.5（最高密度屏）= 308px，
 * 取 320 留余量。**两端必须同值**，这正是「源端解好的那份目标端能命中」的前提。
 */
private val EntityImageDecodeSize = Size(320, 320)

/**
 * 已解码头像的进程内同步缓存（组合外，跨页面/跨转场复用）：键 = 图片引用字符串，值 = 位图包装。
 *
 * 键天然不会失效：头像文件名带时间戳、重选必换名（`user_<ts>.jpg` / `av_<ts>.jpg`）⇒ 同键恒等值；
 * 被删头像的条目永不再命中，随 LRU 自然逐出。容量 8 条 ≈ 3.3MB 上界（320² × 4B），内存有界。
 * 读写分居两处（主线程组合期读 / Coil 回调写）⇒ 用 [SynchronizedLruCache] 单锁互斥。
 */
internal object EntityImageCache {

    /** 容量：覆盖「列表 ↔ 详情」多次来回所需的活跃头像数；满则逐出最久未用。 */
    internal const val MAX_ENTRIES = 8

    private val store = SynchronizedLruCache<String, ImageBitmap>(MAX_ENTRIES)

    fun get(model: String): ImageBitmap? = store.get(model)

    fun put(model: String, image: ImageBitmap) {
        store.put(model, image)
    }
}