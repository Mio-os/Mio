package com.mine.mio.core.contentui.render

import androidx.compose.ui.text.AnnotatedString
import com.mine.mio.core.designsystem.theme.CodeHighlightColors
import com.mine.mio.core.model.cache.WeightedLruCache
import com.mine.mio.core.contentui.SharedPreparation

// 代码块语法着色结果的组合外缓存：键 =（代码, 语言, 色板），值 = AnnotatedString；
// 键带整个色板而非明暗（data class 结构相等，色板一变自动失效重算），流式落定自动入缓存、滚回即命中。
// LRU 有界逐出，并发读写由 SynchronizedLruCache 单锁互斥。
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

    internal fun trimToFraction(fraction: Float) = store.trimToFraction(fraction)

    internal fun clear() = store.clear()
}
