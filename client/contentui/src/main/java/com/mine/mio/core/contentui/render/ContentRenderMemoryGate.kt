package com.mine.mio.core.contentui.render

import com.mine.mio.core.contentui.JsonContentCompiler
import com.mine.mio.core.contentui.PreparedCodeOwners
import com.mine.mio.core.contentui.clearLoadedCodes
import com.mine.mio.core.contentui.trimLoadedCodesToFraction
import com.mine.mio.core.renderengine.latex.LatexRenderMemoryGate

// 内容渲染内存压力统一收口门（对齐 Android 14+ 官方 onTrimMemory 契约）：
// - TRIM_MEMORY_BACKGROUND (40+)：进程退入后台 LRU，清空全部可重建渲染缓存以大幅降低被 LMK 杀进程概率；
// - TRIM_MEMORY_UI_HIDDEN (20..39)：界面不可见但用户可能短时切回，仅将 UI 重型池裁至 25% 预算，保当前会话热命中。
object ContentRenderMemoryGate {

    private const val TRIM_UI_HIDDEN = 20
    private const val TRIM_BACKGROUND = 40
    private const val UI_HIDDEN_KEEP_FRACTION = 0.25f

    fun onTrimMemory(level: Int) {
        when {
            level >= TRIM_BACKGROUND -> {
                TablePreparation.clear()
                RichInlineCache.clear()
                HighlightLinesCache.clear()
                MarkdownParseCache.clear()
                MarkdownDocumentOwners.clear()
                JsonContentCompiler.clear()
                clearLoadedCodes()
                PreparedCodeOwners.clear()
                CodeLineIndexes.clear()
                StableTextLayout.clearCache()
                VirtualizedBlockHeightCache.clear()
                CodeBlockLayoutCache.clear()
                ParagraphLayoutCache.clear()
                LatexRenderMemoryGate.clear()
                // MarkdownImageAspectCache 仅占几十 KB 且有磁盘镜像，保留在内存以免返前景图片二次重排。
            }
            level >= TRIM_UI_HIDDEN -> {
                TablePreparation.trimToFraction(UI_HIDDEN_KEEP_FRACTION)
                RichInlineCache.trimToFraction(UI_HIDDEN_KEEP_FRACTION)
                HighlightLinesCache.trimToFraction(UI_HIDDEN_KEEP_FRACTION)
                MarkdownParseCache.trimToFraction(UI_HIDDEN_KEEP_FRACTION)
                MarkdownDocumentOwners.trimToFraction(UI_HIDDEN_KEEP_FRACTION)
                JsonContentCompiler.trimToFraction(UI_HIDDEN_KEEP_FRACTION)
                trimLoadedCodesToFraction(UI_HIDDEN_KEEP_FRACTION)
                PreparedCodeOwners.trimToFraction(UI_HIDDEN_KEEP_FRACTION)
                CodeLineIndexes.trimToFraction(UI_HIDDEN_KEEP_FRACTION)
                StableTextLayout.trimToFraction(UI_HIDDEN_KEEP_FRACTION)
                VirtualizedBlockHeightCache.trimToFraction(UI_HIDDEN_KEEP_FRACTION)
                CodeBlockLayoutCache.trimToFraction(UI_HIDDEN_KEEP_FRACTION)
                ParagraphLayoutCache.trimToFraction(UI_HIDDEN_KEEP_FRACTION)
                LatexRenderMemoryGate.trimToFraction(UI_HIDDEN_KEEP_FRACTION)
            }
        }
    }
}
