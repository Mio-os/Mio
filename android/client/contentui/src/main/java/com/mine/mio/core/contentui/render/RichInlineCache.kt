package com.mine.mio.core.contentui.render

import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import com.mine.mio.core.designsystem.theme.CustomTextFonts
import com.mine.mio.core.designsystem.theme.JetBrainsMono
import com.mine.mio.core.model.cache.WeightedLruCache

// 段落记忆化产物：构建完成即只读（AnnotatedString 与行内占位表同代）。
internal class RenderedParagraph(
    val text: AnnotatedString,
    val inlineContents: Map<String, InlineTextContent>,
    val hasInlineMath: Boolean,
)

// 段落记忆化键：身份侧 =（跨世代内容签名 + HTML 开关）；
// 样式侧把一切影响产物的量入键：TextStyle、字色、结构色（行内代码/链接/mark）、背景明度、公式环境值键。
internal class InlineCacheKey(
    val contentSignature: String,
    val htmlEnabled: Boolean,
    val textStyle: TextStyle,
    val contentColor: Color,
    val linkColor: Color,
    val inlineCodeColor: Color,
    val inlineCodeBackground: Color,
    val markBackground: Color,
    val markForeground: Color,
    val backgroundLuminance: Float,
    val mathCacheKey: Any?,
    val bodyFonts: CustomTextFonts,
    val codeFontFamily: FontFamily = JetBrainsMono,
) {

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is InlineCacheKey) return false
        return htmlEnabled == other.htmlEnabled &&
            textStyle == other.textStyle &&
            contentColor == other.contentColor &&
            linkColor == other.linkColor &&
            inlineCodeColor == other.inlineCodeColor &&
            inlineCodeBackground == other.inlineCodeBackground &&
            markBackground == other.markBackground &&
            markForeground == other.markForeground &&
            backgroundLuminance == other.backgroundLuminance &&
            mathCacheKey == other.mathCacheKey &&
            bodyFonts === other.bodyFonts &&
            codeFontFamily == other.codeFontFamily &&
            contentSignature == other.contentSignature
    }

    override fun hashCode(): Int {
        var h = contentSignature.hashCode()
        h = 31 * h + htmlEnabled.hashCode()
        h = 31 * h + textStyle.hashCode()
        h = 31 * h + contentColor.hashCode()
        h = 31 * h + linkColor.hashCode()
        h = 31 * h + inlineCodeColor.hashCode()
        h = 31 * h + inlineCodeBackground.hashCode()
        h = 31 * h + markBackground.hashCode()
        h = 31 * h + markForeground.hashCode()
        h = 31 * h + backgroundLuminance.hashCode()
        h = 31 * h + (mathCacheKey?.hashCode() ?: 0)
        h = 31 * h + System.identityHashCode(bodyFonts)
        h = 31 * h + codeFontFamily.hashCode()
        return h
    }
}

// 成品段落共用数量/重量双限仓与同键准备任务；活动段只由文档当前槽持有。
// 独立于组合槽生存，表格测量和列表回收重挂都可复用。
internal object RichInlineCache {

    private const val MAX_ENTRIES = 4_096

    private val store = WeightedLruCache<InlineCacheKey, RenderedParagraph>(MAX_ENTRIES, 16L * 1024 * 1024) { key, value ->
        2L * (key.contentSignature.length + value.text.length) + value.text.spanStyles.size * 48L + value.inlineContents.size * 256L
    }
    private val preparation = com.mine.mio.core.contentui.SharedPreparation(store)
    suspend fun prepare(key: InlineCacheKey, build: () -> RenderedParagraph): RenderedParagraph = preparation.get(key) { build() }

    fun get(key: InlineCacheKey): RenderedParagraph? = store.get(key)

    fun put(key: InlineCacheKey, value: RenderedParagraph) = store.put(key, value)

    internal fun trimToFraction(fraction: Float) = store.trimToFraction(fraction)

    internal fun clear() = store.clear()
}
