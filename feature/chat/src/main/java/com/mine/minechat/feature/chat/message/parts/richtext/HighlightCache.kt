package com.mine.minechat.feature.chat.message.parts.richtext

import androidx.compose.ui.text.AnnotatedString
import com.mine.minechat.core.designsystem.theme.CodeHighlightColors
import com.mine.minechat.core.model.cache.SynchronizedLruCache

/**
 * 代码块语法着色结果的组合外缓存（缓存原语见 [SynchronizedLruCache]，与 [MarkdownParseCache] 同款）。
 *
 * 背景：LazyColumn 按设计销毁离屏 item 的 composition，而着色结果此前只活在 `remember` 里——
 * 滚回已读消息 = 在 fling 帧内主线程重付「分词 + 建 AnnotatedString」全账单。本缓存把结果提离组合：
 * 键 =（代码, 语言, 色板），值 = [AnnotatedString]；组合初值与 Default 侧补色都经
 * [rememberHighlightedAsync] 读写——流式落定的内容自动入缓存，滚回即命中。
 *
 * 键里带**整个色板**而非 `isDark`：色板的 `fallback` 槽取自当前主题的 `onSurface`，同为浅色的两个
 * 主题也可能取到不同前景色，只按明暗分槽会返回串色的结果。[CodeHighlightColors] 是 data class，
 * 结构化相等天然可做键（色板一变即不命中，自动重算）。
 *
 * 边界：LRU 满 [MAX_ENTRIES] 逐出，内存有界；[AnnotatedString] 不可变，跨线程读安全，
 * 冷路径（主线程）与异步路径并发读写由 [SynchronizedLruCache] 单锁互斥。
 */
internal object HighlightCache {

    /**
     * 容量：128 = 2.5 页（一页 50 条消息的代码块量级，多条消息共一页）。2026-10-14 自 32 扩容——
     * 旧值连一整页的代码块都装不下（一条消息可含多块），整页重进必逐出重扫；与 [MarkdownParseCache]
     * 同轮对齐。AnnotatedString 体积远小于解析产物，常态内存 ≈ 数 MB。满则逐出最久未用。
     */
    internal const val MAX_ENTRIES = 128

    /** 键：着色结果由「代码 + 语言 + 色板」三者共同决定，缺一不可共槽。 */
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

    /** 测试专用：清空（单测互不污染）。 */
    fun clearForTest() {
        store.clear()
    }
}