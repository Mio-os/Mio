package com.mine.mio.core.contentui.render

import android.util.Log
import androidx.compose.runtime.Immutable
import com.mine.mio.core.model.cache.WeightedLruCache
import com.mine.mio.core.contentui.BuildConfig
import com.mine.mio.core.contentui.diagnostics.RichPerfProbe
import com.mine.mio.core.contentui.document.ChatDocumentCompiler
import com.mine.mio.core.contentui.document.CompletionMode
import com.mine.mio.core.contentui.document.DisplayOptions
import com.mine.mio.core.contentui.document.DocumentBlock
import com.mine.mio.core.contentui.document.DocumentId
import com.mine.mio.core.contentui.document.SourceStamp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private const val ParseLogTag = "MioMarkdown"
private val ColdDocumentId = DocumentId("cache/cold/body0")
private val StreamDocumentId = DocumentId("stream/live/body0")

// 顶层 Markdown 块的不可变稳定包装：按跨世代语义内容签名判等，使 Strong Skipping 在流式增量解析时
// 直接跳过前序已闭合的块（0 重组/0 测量），同时随块携带预计算的代码/表格产物避免重复构建。
@Immutable
class StableMarkdownBlock(
    val signature: String,
    val block: DocumentBlock,
    val codeSource: MarkdownCodeSource? = null,
    val tableModel: TableModel? = null,
    val stableKey: String = block.blockId,
) {
    internal var inlineSignatures: InlineSignatureIndex? = null
    val preOrdinal: Int? get() = (block as? DocumentBlock.CodeFence)?.codeOrdinal

    internal fun withStableKey(key: String): StableMarkdownBlock =
        if (key == stableKey) this else StableMarkdownBlock(signature, block, codeSource, tableModel, key).also {
            it.inlineSignatures = inlineSignatures
        }

    override fun equals(other: Any?): Boolean =
        this === other || (other is StableMarkdownBlock && preOrdinal == other.preOrdinal && signature == other.signature)

    override fun hashCode(): Int = 31 * signature.hashCode() + (preOrdinal ?: 0)
}

// 单条消息的完整渲染前置产物（AST-first 语义块列表 + 公式表 + 代码/表格预计算模型 + 块级稳定包装）。
// 普通 Markdown 零 HTML/Jsoup 往返；仅原生 HTML 上下文在编译期经 HtmlContextAdapter 转入同一 DocumentBlock。
class MarkdownArtifact(
    val formulas: List<String>,
    val blocks: List<DocumentBlock>,
    sourceLength: Int = 0,
    savedPrefix: IntArray? = null,
    previous: MarkdownArtifact? = null,
    val frozenBlockCount: Int = blocks.size,
) {
    internal val preparation: MarkdownBlockPreparation = MarkdownBlockPreparation(previous?.preparation)
    var sourceText: String? = null
    val blockPrefixChars: IntArray = savedPrefix ?: if (sourceLength > BodyPagingEnableChars) {
        IntArray(blocks.size + 1).apply {
            for (index in blocks.indices) {
                val old = previous?.takeIf { it.blocks.getOrNull(index) === blocks[index] && it.blockPrefixChars.size > index + 1 }
                val count = if (old != null) old.blockPrefixChars[index + 1] - old.blockPrefixChars[index] else bodyBlockChars(blocks[index])
                this[index + 1] = this[index] + count
            }
        }
    } else {
        IntArray(0)
    }
    val codeSources: List<MarkdownCodeSource>
    val stableBlocks: List<StableMarkdownBlock>

    init {
        val seenKeys = HashMap<String, Int>(blocks.size)
        stableBlocks = blocks.map { block ->
            val prepared = preparation.prepare(block)
            val base = block.blockId
            val count = (seenKeys[base] ?: 0) + 1
            seenKeys[base] = count
            if (count == 1) prepared else prepared.withStableKey("$base#$count")
        }
        codeSources = preparation.codes(blocks)
    }
}

val MarkdownDispatcher = com.mine.mio.core.contentui.ContentPreparationDispatcher
private val MarkdownParseLocks = Array(32) { Mutex() }

suspend fun loadMarkdownArtifact(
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
object MarkdownParseCache {

    // 容量：512 = 10 页，长会话翻页驻留窗（5 页 250 条）全覆盖。
    const val MAX_ENTRIES = 512

    private data class Key(val latex: Boolean, val content: String)

    private val store = WeightedLruCache<Key, MarkdownArtifact>(MAX_ENTRIES, 32L * 1024 * 1024) { key, value ->
        16L * key.content.length + value.stableBlocks.sumOf { 2L * it.signature.length + 128L } +
            value.codeSources.sumOf { 2L * it.code.length } + value.blockPrefixChars.size * 4L
    }

    fun get(content: String, latex: Boolean): MarkdownArtifact? = store.get(Key(latex, content))

    fun put(content: String, latex: Boolean, artifact: MarkdownArtifact) {
        artifact.sourceText = content
        store.put(Key(latex, content), artifact)
    }

    // 测试专用：清空（单测互不污染）。
    fun clearForTest() {
        store.clear()
    }

    internal fun trimToFraction(fraction: Float) = store.trimToFraction(fraction)

    internal fun clear() = store.clear()
}

// 带缓存解析（AST-first 完整产物）：命中直返、未命中经 ChatDocumentCompiler 编译；
// cacheResult=false 用于流式中间稿（只读共享缓存不回写，防止挤占 512 项历史消息缓存）。
fun parseToArtifactCached(
    content: String,
    latex: Boolean,
    cacheResult: Boolean = true,
): MarkdownArtifact {
    MarkdownParseCache.get(content, latex)?.let { return it }
    return RichPerfProbe.cost("解析未命中", "len${lenBucket(content.length)}") {
        val doc = RichPerfProbe.cost("解析段", "ast") {
            ChatDocumentCompiler.compileCold(
                id = ColdDocumentId,
                stamp = SourceStamp(1L, 1L, CompletionMode.TERMINAL),
                options = DisplayOptions(markdownEnabled = true, latexEnabled = latex, htmlEnabled = true),
                s1Source = content,
            )
        }
        logMarkdownCompile(content.length, doc.blocks.size, doc.formulas.size, content.length)
        MarkdownArtifact(
            formulas = doc.formulas,
            blocks = doc.blocks,
            sourceLength = content.length,
        ).also {
            it.sourceText = content
            if (cacheResult) MarkdownParseCache.put(content, latex, it)
        }
    }
}

// 流式增量编译：复用调用方持有的 ChatDocumentCompiler 冻结前缀，仅重算活动尾段（O(tail)）。
internal fun compileStreamingArtifact(
    compiler: ChatDocumentCompiler,
    content: String,
    latex: Boolean,
    revision: Long,
    terminal: Boolean = false,
    documentKey: String = StreamDocumentId.value,
    epoch: Long = 1L,
    reuse: MarkdownArtifact? = null,
): MarkdownArtifact {
    val doc = compiler.compile(
        id = DocumentId(documentKey),
        stamp = SourceStamp(
            chainEpoch = epoch,
            revision = revision,
            completionMode = if (terminal) CompletionMode.TERMINAL else CompletionMode.STREAMING_REPAIR,
        ),
        options = DisplayOptions(markdownEnabled = true, latexEnabled = latex, htmlEnabled = true),
        s1Source = content,
    )
    val stats = compiler.lastCompileStats
    if (stats.parsedChars > 0) {
        logMarkdownCompile(content.length, doc.blocks.size, doc.formulas.size, stats.parsedChars)
    }
    if (reuse?.sourceText == content && reuse.blocks === doc.blocks && reuse.formulas === doc.formulas) return reuse
    return MarkdownArtifact(
        formulas = doc.formulas,
        blocks = doc.blocks,
        sourceLength = content.length,
        previous = reuse,
        frozenBlockCount = if (terminal) doc.blocks.size else stats.frozenBlockCount,
    ).also { it.sourceText = content }
}

private fun logMarkdownCompile(contentChars: Int, blockCount: Int, formulaCount: Int, parsedChars: Int) {
    if (BuildConfig.DEBUG) {
        runCatching {
            Log.d(
                ParseLogTag,
                "parseMarkdown: content=$contentChars chars → blocks=$blockCount, formulas=$formulaCount, parsed=$parsedChars",
            )
        }
    }
}

private fun lenBucket(n: Int): String = when {
    n < 500 -> "小"
    n < 2000 -> "中"
    n < 8000 -> "大"
    else -> "超大"
}
