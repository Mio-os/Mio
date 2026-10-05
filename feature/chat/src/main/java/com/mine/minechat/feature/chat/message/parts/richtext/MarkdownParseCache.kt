package com.mine.minechat.feature.chat.message.parts.richtext

import org.jsoup.Jsoup
import org.jsoup.nodes.Document

/**
 * 单条消息的完整渲染前置产物：markdown 解析结果（html + 公式表）+ jsoup DOM。
 * DOM 下游全程只读（渲染管线只做 tagName/attr/childNodes/text 读取），可安全跨 composition 共享。
 */
internal class MarkdownArtifact(val parsed: Parsed, val document: Document)

/**
 * Markdown 解析产物的组合外缓存（滚动卡顿治理第 1 层，2026-09-19）。
 *
 * 背景：LazyColumn 按设计销毁离屏 item 的 composition（虚拟化列表的正常语义），而解析产物
 * （[parseMarkdown] 的 html + 公式表、jsoup DOM）此前只活在被销毁 composition 的 remember 里——
 * 滚回已读消息 = 冷启动在 fling 帧内主线程同步重付「正则公式抽取 + markdown AST + HtmlGenerator
 * + jsoup 解析」全账单（卡顿源）。本缓存把这些产物提离组合：键 =（内容, latex 开关），
 * 值 = [MarkdownArtifact]；冷组合路径与流式异步路径都经 [parseToArtifactCached] 读写——
 * 流式落定的内容自动入缓存，滚回即命中，bind 只剩 Compose 组装。
 *
 * 边界：LRU 满 [MAX_ENTRIES] 逐出，内存有界（键与消息持有同一 String 实例，无额外内容拷贝）；
 * 冷路径（主线程）与流式路径（Dispatchers.Default）并发读写，synchronized 整体加锁
 * （同时给 Document 跨线程安全发布）。
 */
internal object MarkdownParseCache {

    /** 容量：约一屏半长消息的解析产物，覆盖正常回滚深度；满则逐出最久未用。 */
    internal const val MAX_ENTRIES = 32

    /** 键：内容本体 + latex 开关（同内容两种开关下产物不同，不可共槽）。 */
    private data class Key(val latex: Boolean, val content: String)

    // accessOrder=true：get 也刷新新鲜度，实现真 LRU 逐出
    private val store = object : LinkedHashMap<Key, MarkdownArtifact>(MAX_ENTRIES + 1, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Key, MarkdownArtifact>): Boolean = size > MAX_ENTRIES
    }

    fun get(content: String, latex: Boolean): MarkdownArtifact? = synchronized(store) { store[Key(latex, content)] }

    fun put(content: String, latex: Boolean, artifact: MarkdownArtifact) {
        synchronized(store) { store[Key(latex, content)] = artifact }
    }

    /** 测试专用：清空（单测互不污染）。 */
    fun clearForTest() {
        synchronized(store) { store.clear() }
    }
}

/**
 * 带缓存解析（完整产物）：命中直返、未命中「markdown 解析 + jsoup 解析」后写回——
 * [MarkdownText] 冷组合与流式异步两条通道的统一入口。jsoup 失败退空文档（同历史行为，绝不抛）。
 */
internal fun parseToArtifactCached(content: String, latex: Boolean): MarkdownArtifact =
    MarkdownParseCache.get(content, latex) ?: run {
        val parsed = parseMarkdown(content, latex = latex)
        val document = runCatching { Jsoup.parse(parsed.html) }.getOrElse { Jsoup.parse("") }
        MarkdownArtifact(parsed, document).also { MarkdownParseCache.put(content, latex, it) }
    }
