package com.mine.minechat.feature.chat.message.parts.richtext

import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import com.mine.minechat.core.model.cache.SynchronizedLruCache
import com.mine.minechat.core.renderengine.latex.LatexInlineMeasurer

/** 段落记忆化产物：构建完成即只读（AnnotatedString 与行内占位表同代）。 */
internal class RenderedParagraph(
    val text: AnnotatedString,
    val inlineContents: Map<String, InlineTextContent>,
    val hasInlineMath: Boolean,
)

/**
 * 段落记忆化键（2026-11-01，滚动卡顿治理第 4 层）。
 *
 * 身份侧 =（产物世代, 节点序号折叠, 公式表, HTML 开关）：见 [RichNodeIndex] 的"不串"论证。
 * 样式侧把**一切影响产物的量**入键：生效 `TextStyle`、字色、三个结构色（行内代码/链接/`<mark>`）、
 * 背景明度（暗色守卫）、测量器（同实例才可复用其占位尺寸基准）。
 */
internal class InlineCacheKey(
    val generation: Int,
    val fold: Long,
    val formulas: List<String>,
    val htmlEnabled: Boolean,
    val textStyle: TextStyle,
    val contentColor: Color,
    val linkColor: Color,
    val markBackground: Color,
    val markForeground: Color,
    val backgroundLuminance: Float,
    val measurer: LatexInlineMeasurer,
) {

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is InlineCacheKey) return false
        return generation == other.generation &&
            fold == other.fold &&
            htmlEnabled == other.htmlEnabled &&
            textStyle == other.textStyle &&
            contentColor == other.contentColor &&
            linkColor == other.linkColor &&
            markBackground == other.markBackground &&
            markForeground == other.markForeground &&
            backgroundLuminance == other.backgroundLuminance &&
            measurer === other.measurer &&
            formulas == other.formulas
    }

    override fun hashCode(): Int {
        var h = generation
        h = 31 * h + fold.hashCode()
        h = 31 * h + formulas.hashCode()
        h = 31 * h + htmlEnabled.hashCode()
        h = 31 * h + textStyle.hashCode()
        h = 31 * h + contentColor.hashCode()
        h = 31 * h + linkColor.hashCode()
        h = 31 * h + markBackground.hashCode()
        h = 31 * h + markForeground.hashCode()
        h = 31 * h + backgroundLuminance.hashCode()
        h = 31 * h + System.identityHashCode(measurer)
        return h
    }
}

/**
 * 段落构建结果的**组合外** LRU（`core:model` 的 `SynchronizedLruCache` 原语，与 `MarkdownParseCache`/
 * `HighlightCache` 同款）。
 *
 * 为什么不是 `remember`：`remember` 只活在**当前组合**里——
 * ① 表格的两阶段测量用的是两套 slotId（两个 Composition），第二份拿不到第一份的 remember；
 * ② LazyColumn 回收离屏 item 后，滚回 = 新组合，remember 全空。
 * 二者恰好都是本症状的发生场景，故把产物提到组合之外。
 *
 * 容量 256：单条消息的段数量级为 1~30，256 覆盖「当前页 + 回滚余量」；value 不可变、可跨线程读。
 */
internal object RichInlineCache {

    private const val MAX_ENTRIES = 256

    private val store = SynchronizedLruCache<InlineCacheKey, RenderedParagraph>(MAX_ENTRIES)

    fun get(key: InlineCacheKey): RenderedParagraph? = store.get(key)

    fun put(key: InlineCacheKey, value: RenderedParagraph) = store.put(key, value)

    /** 测试专用：清空（单测互不污染）。 */
    fun clearForTest() = store.clear()

    /** 测试专用：当前条目数。 */
    val sizeForTest: Int get() = store.size
}
