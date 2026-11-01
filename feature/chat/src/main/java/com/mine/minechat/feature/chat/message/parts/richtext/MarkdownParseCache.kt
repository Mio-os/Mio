package com.mine.minechat.feature.chat.message.parts.richtext

import android.os.Looper
import com.mine.minechat.core.domain.chat.ChainPager
import com.mine.minechat.core.model.cache.SynchronizedLruCache
import com.mine.minechat.core.model.log.MineLog
import com.mine.minechat.feature.chat.message.RichPerfProbe
import org.jsoup.Jsoup
import org.jsoup.nodes.Document

/**
 * 单条消息的完整渲染前置产物：markdown 解析结果（html + 公式表）+ jsoup DOM（已过 [HtmlDisplaySanitizer]
 * 清洗；守恒失配时 document 已是纯文本文档）+ 清洗报告（CSS 提取量 / 可见文本计数 / 异常记录）。
 * DOM 下游全程只读（渲染管线只做 tagName/attr/childNodes/text 读取），可安全跨 composition 共享。
 *
 * [nodeIndex] = 本产物的节点身份序号表（2026-11-01）：段落记忆化键的"产物世代"来源。**必须住在产物里**
 * ——它随产物一起被 LRU 逐出，且同一产物跨组合/跨 item 回收（滚回）保持同一 generation ⇒
 * 滚回时 `RichInlineCache` 才能命中；若放在组合里（remember），滚回即换代、缓存永miss。
 */
internal class MarkdownArtifact(
    val parsed: Parsed,
    val document: Document,
    val display: SanitizedDisplay,
    val nodeIndex: RichNodeIndex = RichNodeIndex(),
)

/**
 * Markdown 解析产物的组合外缓存。
 *
 * 背景：LazyColumn 按设计销毁离屏 item 的 composition（虚拟化列表的正常语义），而解析产物
 * （[parseMarkdown] 的 html + 公式表、jsoup DOM）此前只活在被销毁 composition 的 remember 里——
 * 滚回已读消息 = 冷启动在 fling 帧内主线程同步重付「正则公式抽取 + markdown AST + HtmlGenerator
 * + jsoup 解析」全账单（卡顿源）。本缓存把这些产物提离组合：键 =（内容, latex 开关），
 * 值 = [MarkdownArtifact]；冷组合路径与流式异步路径都经 [parseToArtifactCached] 读写——
 * 流式落定的内容自动入缓存，滚回即命中，bind 只剩 Compose 组装。
 *
 * 边界：LRU 满 [MAX_ENTRIES] 逐出，内存有界（键与消息持有同一 String 实例，无额外内容拷贝）；
 * 冷路径（主线程）与流式路径（Dispatchers.Default）并发读写由 [SynchronizedLruCache] 单锁互斥
 * （同时给 Document 跨线程安全发布）。
 */
internal object MarkdownParseCache {

    /**
     * 容量：128 = 2.5 页（[ChainPager.PAGE_SIZE]=50）。自 32 扩容——旧值连一页都装不下，
     * 整页重进 / 翻一页再回必逐出重解析；配合 [MarkdownPreheat] 装载期预热，128 覆盖「当前页 +
     * 向上翻一页半」的回滚深度。内存上界：常态（中档消息 ≈ 数十 KB 产物）≈ 8MB；极端全超大会话
     * （单条 8K+ 字 ⇒ 产物数百 KB）≈ 数十 MB——同为可再生缓存的量级（富内容位图 64MiB 同款取舍）。
     * 满则逐出最久未用。
     */
    internal const val MAX_ENTRIES = 128

    /** 键：内容本体 + latex 开关（同内容两种开关下产物不同，不可共槽）。 */
    private data class Key(val latex: Boolean, val content: String)

    private val store = SynchronizedLruCache<Key, MarkdownArtifact>(MAX_ENTRIES)

    fun get(content: String, latex: Boolean): MarkdownArtifact? = store.get(Key(latex, content))

    fun put(content: String, latex: Boolean, artifact: MarkdownArtifact) {
        store.put(Key(latex, content), artifact)
    }

    /** 测试专用：清空（单测互不污染）。 */
    fun clearForTest() {
        store.clear()
    }
}

/**
 * 带缓存解析（完整产物）：命中直返、未命中「markdown 解析 + jsoup 解析 + 显示端清洗」后写回——
 * [MarkdownText] 冷组合与流式异步两条通道的统一入口。jsoup 失败退空文档（同历史行为，绝不抛）。
 *
 * 清洗步 [HtmlDisplaySanitizer] 是台账 #33 问题二的修复：ST 的 `DOMPurify.sanitize` 等价物
 * （剥壳留文本 / style 提 CSS / script 剔内容）+ head 前移 + 文本守恒兜底。
 */
internal fun parseToArtifactCached(content: String, latex: Boolean): MarkdownArtifact {
    MarkdownParseCache.get(content, latex)?.let { return it }
    // TODO(debug) 复现取证（结案后删）：冷组合下本函数**同步跑在主线程**（MarkdownText 的 remember 无 key，
    // 异步通道只覆盖内容变化、不覆盖冷组合）——「气泡组合」卡顿首要嫌疑。分段量 markdown / 样式提取 /
    // jsoup / 清洗 各自占比；按「线程 × 长度档」聚合，既保相关性又不让标签碎片化。
    val onMain = Looper.myLooper() == Looper.getMainLooper()
    val where = if (onMain) "主线程" else "后台"
    return RichPerfProbe.cost("解析未命中", "$where len${lenBucket(content.length)}") {
        val parsed = RichPerfProbe.cost("解析段", "markdown") { parseMarkdown(content, latex = latex) }
        // ST 同序：**先**在字符串阶段摘掉 style/script（encodeStyleTags 位），再进解析器
        val stage = RichPerfProbe.cost("解析段", "样式提取") { HtmlStyleExtractor.extract(parsed.html) }
        val parsedDoc = runCatching { RichPerfProbe.cost("解析段", "jsoup") { Jsoup.parse(stage.html) } }
        val rawDoc = parsedDoc.getOrElse { Jsoup.parse("") }
        // 「绝不抛」契约补全：jsoup 步有退空文档待遇，清洗步此前裸跑——内容形态触发的异常会沿预热
        // 协程（Default、无 handler）直杀进程。退守守恒兜底同款语义：
        // fallback ⇒ 纯文本文档，正文零丢失；异常记 anomalies + 一行 WARN 供取证。
        val display = RichPerfProbe.cost("解析段", "清洗") {
            runCatching { HtmlDisplaySanitizer.sanitize(rawDoc, content, stage) }.getOrElse { e ->
                MineLog.w("RichParse", "清洗异常退纯文本: len=${content.length} ${e::class.simpleName}: ${e.message}")
                SanitizedDisplay(
                    css = stage.css,
                    expectedText = HtmlDisplaySanitizer.expectedVisibleText(content),
                    visibleText = 0,
                    anomalies = stage.anomalies + "sanitize-error(${e::class.simpleName})",
                    fallback = true,
                )
            }
        }
        val document = if (display.fallback) plainTextDocument(content) else rawDoc
        MarkdownArtifact(parsed, document, display).also { MarkdownParseCache.put(content, latex, it) }
    }
}

/** 长度档：聚合标签用（避免明细碎片化，同时保留「越长越慢」相关性）。TODO(debug) 结案后删。 */
private fun lenBucket(n: Int): String = when {
    n < 500 -> "小"
    n < 2000 -> "中"
    n < 8000 -> "大"
    else -> "超大"
}

/**
 * 守恒失配兜底文档：纯文本渲染（剥标签、剔除**已闭合**的 style/script 区、**丢掉空壳行**、换行 → `<br>`）。
 * 触发条件见 [HtmlDisplaySanitizer]（应可见 − 可视 > 300 字且可视不足三分之一）。
 */
private fun plainTextDocument(content: String): Document {
    val document = Jsoup.parse("")
    val paragraph = document.body().appendElement("p")
    HtmlDisplaySanitizer.plainText(content).split('\n').forEachIndexed { index, line ->
        if (index > 0) paragraph.appendElement("br")
        if (line.isNotEmpty()) paragraph.appendText(line)
    }
    return document
}