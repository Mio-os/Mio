package com.mine.minechat.feature.chat.message.parts.richtext

import androidx.compose.ui.text.AnnotatedString
import com.mine.minechat.core.designsystem.theme.CodeHighlightColors
import com.mine.minechat.core.model.cache.SynchronizedLruCache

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

    private val store = SynchronizedLruCache<Key, AnnotatedString>(MAX_ENTRIES)

    fun get(code: String, language: String, colors: CodeHighlightColors): AnnotatedString? =
        store.get(Key(code, language, colors))

    fun put(code: String, language: String, colors: CodeHighlightColors, value: AnnotatedString) {
        store.put(Key(code, language, colors), value)
    }

    // 测试专用：清空（单测互不污染）。
    fun clearForTest() {
        store.clear()
    }
}