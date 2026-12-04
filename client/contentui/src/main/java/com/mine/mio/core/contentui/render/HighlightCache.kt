package com.mine.mio.core.contentui.render

import com.mine.mio.core.contentui.SharedPreparation
import com.mine.mio.core.highlight.HighlightedCodeLines
import com.mine.mio.core.model.cache.WeightedLruCache

// 大文档全屏查看器用行级词法快照 L0 缓存（键 = (代码, 语言)，与主题色板解耦，明暗切换零重扫，
// 滚动仅对可见段构造 AnnotatedString；归 ContentRenderMemoryGate 统一裁剪/清理）。
internal object HighlightLinesCache {

    private const val MaxEntries = 64

    private data class Key(val code: String, val language: String)

    private val store = WeightedLruCache<Key, HighlightedCodeLines>(MaxEntries, 8L * 1024 * 1024) { key, value ->
        2L * key.code.length + value.lineCount * 64L
    }
    private val preparation = SharedPreparation(store)

    fun get(code: String, language: String): HighlightedCodeLines? = store.get(Key(code, language))

    fun put(code: String, language: String, value: HighlightedCodeLines) {
        store.put(Key(code, language), value)
    }

    suspend fun prepare(code: String, language: String): HighlightedCodeLines =
        preparation.get(Key(code, language)) { sharedCodeHighlighter.highlightLines(code, language) }

    internal fun trimToFraction(fraction: Float) = store.trimToFraction(fraction)

    internal fun clear() = store.clear()
}
