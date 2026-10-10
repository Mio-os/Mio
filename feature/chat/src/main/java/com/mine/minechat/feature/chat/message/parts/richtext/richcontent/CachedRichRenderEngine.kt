package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

/**
 * 缓存装饰引擎（[RichRenderEngine] KDoc 契约「缓存在引擎侧先查，命中零 WebView」）：
 * 快照仓命中 ⇒ 直接回 [RichSnapshotPayload]（一次索引查 + 一次小文件读，IO 内派）；
 * 未命中 ⇒ 委托真引擎渲染，成功后按 [RichSnapshotPayload.Kind] 落仓（A 类 SVG 文本 / B 类位图字节）。
 * 渲染失败不落仓（Failed 定格 = 不缓存坏结果——修复/重试路径干净）。
 */
internal class CachedRichRenderEngine(
    private val store: RichContentSnapshotStore,
    private val delegate: RichRenderEngine,
) : RichRenderEngine {

    override suspend fun render(spec: RichRenderSpec): RichSnapshotPayload {
        val key = cacheKey(spec)
        store.get(key)?.let { return it }
        val payload = delegate.render(spec)
        when (payload.kind) {
            RichSnapshotPayload.Kind.Svg -> payload.svg?.let { store.putSvg(key, payload.aspectRatio, it) }
            RichSnapshotPayload.Kind.Raster -> (payload.raster as? ByteArray)
                ?.let { store.putRaster(key, payload.aspectRatio, it) }
        }
        return payload
    }

    private fun cacheKey(spec: RichRenderSpec) = RichContentSnapshotStore.Key(
        language = spec.language,
        sourceHash = spec.sourceHash,
        themeStamp = spec.themeStamp,
        widthPx = spec.widthPx,
    )
}
