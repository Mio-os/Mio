package com.mine.minechat.feature.chat.message.parts.richtext

import com.mine.minechat.core.model.cache.SynchronizedLruCache
import com.mine.minechat.core.model.log.MineLog
import com.mine.minechat.feature.chat.message.RichPerfProbe
import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.util.IdentityHashMap

// 单条消息的完整渲染前置产物：markdown 解析结果（html + 公式表）+ jsoup DOM（已清洗）+ 清洗报告。
// DOM 下游全程只读可跨组合共享；nodeIndex = 节点身份序号表（记忆化键的"产物世代"来源），必须随产物一起被 LRU 逐出。
internal class MarkdownArtifact(
    val formulas: List<String>,
    val document: Document,
    val nodeIndex: RichNodeIndex = RichNodeIndex(),
    sourceLength: Int = 0,
    savedPrefix: IntArray? = null,
) {
    val blocks = document.body().childNodes()
    val blockPrefixChars = savedPrefix ?: if (sourceLength > BodyPagingEnableChars) {
        bodyPrefixChars(blocks)
    } else {
        IntArray(0)
    }
    val preElements: List<Element> = document.select("pre").toList()
    val preOrdinals = IdentityHashMap<Element, Int>()
    val codeBlocks = IdentityHashMap<Element, MarkdownCodeSource>()
    val tables = IdentityHashMap<Element, TableModel?>()

    init {
        preElements.forEachIndexed { index, element ->
            preOrdinals[element] = index
            codeBlocks[element] = markdownCodeSource(element)
        }
        document.select("table").forEach { tables[it] = buildTableModel(it) }
    }
}

internal val LocalMarkdownArtifact = staticCompositionLocalOf<MarkdownArtifact?> { null }
private val MarkdownDispatcher = Dispatchers.Default.limitedParallelism(2)
private val MarkdownParseLocks = Array(32) { Mutex() }

internal suspend fun loadMarkdownArtifact(
    content: String,
    latex: Boolean,
    cacheResult: Boolean = true,
): MarkdownArtifact =
    MarkdownParseCache.get(content, latex) ?: withContext(MarkdownDispatcher) {
        val lockIndex = (content.hashCode() and Int.MAX_VALUE) % MarkdownParseLocks.size
        MarkdownParseLocks[lockIndex].withLock { parseToArtifactCached(content, latex, cacheResult) }
    }

// Markdown 解析产物的组合外缓存：键 =（内容, latex 开关），值 = MarkdownArtifact。
// 冷组合与流式异步路径统一经 parseToArtifactCached 读写，滚回已读消息即命中；LRU 有界、单锁互斥保证跨线程安全。
internal object MarkdownParseCache {

    // 容量：512 = 10 页，长会话翻页驻留窗（5 页 250 条）全覆盖——LRU 逐出曾是回屏同步解析的主因
    //（2026-11-08 诊断：128 < 驻留窗，滑回被逐出区 = 主线程现场解析掉帧）；满则逐出最久未用。
    internal const val MAX_ENTRIES = 512

    // 键：内容本体 + latex 开关（同内容两种开关下产物不同，不可共槽）。
    private data class Key(val latex: Boolean, val content: String)

    private val store = SynchronizedLruCache<Key, MarkdownArtifact>(MAX_ENTRIES)

    fun get(content: String, latex: Boolean): MarkdownArtifact? = store.get(Key(latex, content))

    fun put(content: String, latex: Boolean, artifact: MarkdownArtifact) {
        store.put(Key(latex, content), artifact)
    }

    // 测试专用：清空（单测互不污染）。
    fun clearForTest() {
        store.clear()
    }
}

// 带缓存解析（完整产物）：命中直返、未命中「markdown 解析 + jsoup 解析 + 显示端清洗」；
// cacheResult=false 用于流式中间稿（只读共享缓存不回写，防止挤占 512 项历史消息缓存）。
internal fun parseToArtifactCached(
    content: String,
    latex: Boolean,
    cacheResult: Boolean = true,
): MarkdownArtifact {
    MarkdownParseCache.get(content, latex)?.let { return it }
    return RichPerfProbe.cost("解析未命中", "len${lenBucket(content.length)}") {
        val parsed = RichPerfProbe.cost("解析段", "markdown") { parseMarkdown(content, latex = latex) }
        // ST 同序：**先**在字符串阶段摘掉 style/script（encodeStyleTags 位），再进解析器
        val stage = RichPerfProbe.cost("解析段", "样式提取") { HtmlStyleExtractor.extract(parsed.html) }
        val parsedDoc = runCatching { RichPerfProbe.cost("解析段", "jsoup") { Jsoup.parse(stage.html) } }
        val rawDoc = parsedDoc.getOrElse { Jsoup.parse("") }
        // 「绝不抛」契约补全：清洗步异常退守守恒兜底（fallback ⇒ 纯文本文档，正文零丢失），
        // 异常记 anomalies + 一行 WARN 供取证。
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
        MarkdownArtifact(
            parsed.formulas, document, sourceLength = content.length,
        ).also { if (cacheResult) MarkdownParseCache.put(content, latex, it) }
    }
}

// 长度档：聚合标签用（避免明细碎片化，同时保留「越长越慢」相关性）。TODO(debug) 结案后删。
private fun lenBucket(n: Int): String = when {
    n < 500 -> "小"
    n < 2000 -> "中"
    n < 8000 -> "大"
    else -> "超大"
}

// 守恒失配兜底文档：纯文本渲染（剥标签、剔除已闭合 style/script 区、丢掉空壳行、换行 → <br>）。
private fun plainTextDocument(content: String): Document {
    val document = Jsoup.parse("")
    val paragraph = document.body().appendElement("p")
    HtmlDisplaySanitizer.plainText(content).split('\n').forEachIndexed { index, line ->
        if (index > 0) paragraph.appendElement("br")
        if (line.isNotEmpty()) paragraph.appendText(line)
    }
    return document
}
