package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

import com.mine.minechat.core.model.log.MineLog

/**
 * 缓存装饰引擎（[RichRenderEngine] KDoc 契约「缓存在引擎侧先查，命中零 WebView」）：
 * 快照仓命中 ⇒ 直接回 [RichSnapshotPayload]（一次索引查 + 一次小文件读，IO 内派）；
 * 未命中 ⇒ 委托真引擎渲染，成功后按 [RichSnapshotPayload.Kind] 落仓（A 类 SVG 文本 / B 类位图字节）。
 * 渲染失败不落仓（Failed 定格 = 不缓存坏结果——修复/重试路径干净）。
 *
 * **定格通道跳读不跳写**（快照一屏化 D2）：document ≠ null ⇒ 跳过仓读（必须真渲——用户要的就是
 * 换新定格帧，命中旧帧等于没按）+ 成功照常落仓（**同键覆盖** = 定格产物成为该键最新真相）。
 */
internal class CachedRichRenderEngine(
    private val store: RichContentSnapshotStore,
    private val delegate: RichRenderEngine,
) : RichRenderEngine {

    override suspend fun render(spec: RichRenderSpec, document: String?): RichSnapshotPayload {
        val key = cacheKey(spec)
        if (document == null) {
            store.get(key)?.let {
                MineLog.w(TAG, "缓存: 命中 lang=${spec.language} w=${spec.widthPx} src=${spec.sourceHash.take(8)}") // TODO(debug) 复现诊断，结案后移除
                return it
            }
        }
        val payload = delegate.render(spec, document)
        when (payload.kind) {
            RichSnapshotPayload.Kind.Svg -> payload.svg?.let { store.putSvg(key, payload.aspectRatio, it) }
            RichSnapshotPayload.Kind.Raster -> (payload.raster as? ByteArray)
                ?.let { store.putRaster(key, payload.aspectRatio, it) }
        }
        MineLog.w(TAG, "缓存: 落盘 lang=${spec.language} w=${spec.widthPx} src=${spec.sourceHash.take(8)}") // TODO(debug) 复现诊断，结案后移除
        return payload
    }

    private fun cacheKey(spec: RichRenderSpec) = RichContentSnapshotStore.Key(
        language = spec.language,
        sourceHash = spec.sourceHash,
        themeStamp = spec.themeStamp,
        widthPx = spec.widthPx,
    )

    private companion object {
        const val TAG = "RichRepro" // TODO(debug) 复现诊断，结案后移除
    }
}
