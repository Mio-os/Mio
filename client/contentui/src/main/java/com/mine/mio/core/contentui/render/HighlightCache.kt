package com.mine.mio.core.contentui.render

import androidx.compose.ui.text.AnnotatedString
import com.mine.mio.core.contentui.SharedPreparation
import com.mine.mio.core.designsystem.theme.CodeHighlightColors
import com.mine.mio.core.highlight.HighlightedCodeLines
import com.mine.mio.core.model.cache.WeightedLruCache

// 代码块语法着色结果的组合外 L0 内容寻址缓存：
// 1) HighlightCache：键 =（代码, 语言, 色板），值 = AnnotatedString；
// 2) HighlightLinesCache：键 =（代码, 语言），值 = HighlightedCodeLines（与色板无关，全屏查看器按可见段按需贴色）。
// 两者同归 ContentRenderMemoryGate 统一裁剪/清理，LRU 有界逐出。
internal object HighlightCache {

    // 容量：128 ≈ 2.5 页代码块量级；满则逐出最久未用。
    internal const val MAX_ENTRIES = 128

    // 键：着色结果由「代码 + 语言 + 色板」三者共同决定，缺一不可共槽。
    private data class Key(
        val code: String,
        val language: String,
        val colors: CodeHighlightColors,
    )

    private val store = WeightedLruCache<Key, AnnotatedString>(MAX_ENTRIES, 8L * 1024 * 1024) { key, value ->
        2L * (key.code.length + value.length) + value.spanStyles.size * 48L
    }
    private val preparation = SharedPreparation(store)

    fun get(code: String, language: String, colors: CodeHighlightColors): AnnotatedString? =
        store.get(Key(code, language, colors))

    fun put(code: String, language: String, colors: CodeHighlightColors, value: AnnotatedString) {
        store.put(Key(code, language, colors), value)
    }

    suspend fun prepare(code: String, language: String, colors: CodeHighlightColors, build: () -> AnnotatedString): AnnotatedString =
        preparation.get(Key(code, language, colors)) { build() }

    internal fun stats() = store.stats()

    internal fun trimToFraction(fraction: Float) {
        store.trimToFraction(fraction)
        HighlightLinesCache.trimToFraction(fraction)
    }

    internal fun clear() {
        store.clear()
        HighlightLinesCache.clear()
    }
}

// 大文档全屏查看器用行级词法快照缓存：与主题色板解耦，明暗切换零重扫，滚动仅对可见段构造 AnnotatedString。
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
