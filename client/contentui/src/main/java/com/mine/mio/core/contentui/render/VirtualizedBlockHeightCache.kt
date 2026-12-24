package com.mine.mio.core.contentui.render

import androidx.compose.ui.unit.Density
import com.mine.mio.core.model.cache.WeightedLruCache

// 虚拟化 Markdown 块/段的 L0 纯内容寻址高度账本：
// 按 (可用宽度, 块间距, 密度/字号倍率, htmlEnabled, 合批模式, 首/中/尾签名) 缓存整篇实测与估算高度数组，
// 消除长消息滑出 LazyColumn 再滑回时的 O(B) 重估开销与实测高度丢失回跳。
// 归 ContentRenderMemoryGate 统一受内存压力裁剪/清空，跨节点完全安全。
internal object VirtualizedBlockHeightCache {

    private const val MAX_ENTRIES = 256
    private const val MAX_WEIGHT_BYTES = 8L * 1024 * 1024

    internal data class Key(
        val widthPx: Int,
        val gapPx: Int,
        val densityBits: Int,
        val fontScaleBits: Int,
        val htmlEnabled: Boolean,
        val segmented: Boolean,
        val count: Int,
        val firstKey: String,
        val firstSig: String,
        val midSig: String,
        val lastKey: String,
        val lastSig: String,
    )

    internal class Entry(
        val heights: IntArray,
        val measuredSignatures: Array<String?>,
        @Volatile var lastOriginY: Float = Float.NaN,
    )

    private val store = WeightedLruCache<Key, Entry>(MAX_ENTRIES, MAX_WEIGHT_BYTES) { _, value ->
        value.heights.size * 12L + 256L
    }

    fun keyOf(
        blocks: List<StableMarkdownBlock>,
        count: Int,
        widthPx: Int,
        gapPx: Int,
        density: Density,
        htmlEnabled: Boolean = false,
    ): Key {
        val first = blocks[0]
        val mid = blocks[count ushr 1]
        val last = blocks[count - 1]
        return Key(
            widthPx = widthPx,
            gapPx = gapPx,
            densityBits = density.density.toRawBits(),
            fontScaleBits = density.fontScale.toRawBits(),
            htmlEnabled = htmlEnabled,
            segmented = false,
            count = count,
            firstKey = first.stableKey,
            firstSig = first.signature,
            midSig = mid.signature,
            lastKey = last.stableKey,
            lastSig = last.signature,
        )
    }

    fun keyOfSegments(
        segments: List<MarkdownRenderSegment>,
        widthPx: Int,
        gapPx: Int,
        density: Density,
        htmlEnabled: Boolean,
    ): Key {
        val count = segments.size
        val first = segments[0]
        val mid = segments[count ushr 1]
        val last = segments[count - 1]
        return Key(
            widthPx = widthPx,
            gapPx = gapPx,
            densityBits = density.density.toRawBits(),
            fontScaleBits = density.fontScale.toRawBits(),
            htmlEnabled = htmlEnabled,
            segmented = true,
            count = count,
            firstKey = first.stableSegmentKey(),
            firstSig = first.segmentSignature(),
            midSig = mid.segmentSignature(),
            lastKey = last.stableSegmentKey(),
            lastSig = last.segmentSignature(),
        )
    }

    fun get(key: Key): Entry? = store.get(key)

    fun put(key: Key, entry: Entry) {
        store.put(key, entry)
    }

    internal fun trimToFraction(fraction: Float) = store.trimToFraction(fraction)

    internal fun clear() = store.clear()
}
