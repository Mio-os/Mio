package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

import com.mine.minechat.core.model.log.MineLog

// 缓存装饰引擎：快照仓命中直接回快照（零 WebView），未命中委托真引擎渲染并按类型落仓；
// 渲染失败不落仓。定格通道（document ≠ null）跳读不跳写，成功同键覆盖。
internal class CachedRichRenderEngine(
    private val store: RichContentSnapshotStore,
    private val delegate: RichRenderEngine,
) : RichRenderEngine {

    override suspend fun render(spec: RichRenderSpec, document: String?): RichSnapshotPayload {
        val key = cacheKey(spec)
        if (document == null) {
            store.get(key)?.let {
                MineLog.w(TAG, "缓存: 命中 lang=${spec.language} w=${spec.widthPx} src=${spec.sourceHash.take(8)}")
                return it
            }
        }
        val payload = delegate.render(spec, document)
        when (payload.kind) {
            RichSnapshotPayload.Kind.Svg -> payload.svg?.let { store.putSvg(key, payload.aspectRatio, it) }
            RichSnapshotPayload.Kind.Raster -> (payload.raster as? ByteArray)
                ?.let { store.putRaster(key, payload.aspectRatio, it) }
        }
        MineLog.w(TAG, "缓存: 落盘 lang=${spec.language} w=${spec.widthPx} src=${spec.sourceHash.take(8)}")
        return payload
    }

    private fun cacheKey(spec: RichRenderSpec) = RichContentSnapshotStore.Key(
        language = spec.language,
        sourceHash = spec.sourceHash,
        themeStamp = spec.themeStamp,
        widthPx = spec.widthPx,
    )

    private companion object {
        const val TAG = "RichRepro"
    }
}
