package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

import com.mine.minechat.core.model.log.MineLog

// 缓存装饰引擎：快照仓命中直接回快照（零 WebView），未命中委托真引擎渲染并将 SVG 落仓；
// 渲染失败不落仓。
internal class CachedRichRenderEngine(
    private val store: RichContentSnapshotStore,
    private val delegate: RichRenderEngine,
) : RichRenderEngine {

    override suspend fun render(spec: RichRenderSpec): RichSnapshotPayload {
        val key = cacheKey(spec)
        store.get(key)?.let {
            MineLog.w(TAG, "缓存: 命中 lang=${spec.language} w=${spec.widthPx} src=${spec.sourceHash.take(8)}")
            return it
        }
        val payload = delegate.render(spec)
        store.putSvg(key, payload.aspectRatio, payload.svg)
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
