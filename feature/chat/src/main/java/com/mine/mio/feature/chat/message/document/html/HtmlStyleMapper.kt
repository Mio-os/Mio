package com.mine.mio.feature.chat.message.document.html

import androidx.compose.ui.graphics.toArgb
import com.mine.mio.feature.chat.message.document.BaselineKind
import com.mine.mio.feature.chat.message.document.InlineStyleSpec
import com.mine.mio.feature.chat.message.document.TextAlignKind
import com.mine.mio.feature.chat.message.parts.richtext.parseCssColor
import com.mine.mio.feature.chat.message.parts.richtext.parseInlineStyle
import org.jsoup.nodes.Element

// HTML 元素属性 → 纯数据 InlineStyleSpec / TextAlignKind 映射（不泄漏 Compose SpanStyle 或 Jsoup Element）。
internal fun extractStyleSpec(el: Element): InlineStyleSpec? {
    val raw = el.attr("style")
    if (raw.isBlank()) return null
    val parsed = parseInlineStyle(raw)
    val spec = InlineStyleSpec(
        colorArgb = parsed.color?.toArgb()?.toLong()?.and(0xFFFFFFFFL),
        backgroundArgb = parsed.backgroundColor?.toArgb()?.toLong()?.and(0xFFFFFFFFL),
        fontWeightBold = true.takeIf { parsed.bold },
        fontStyleItalic = true.takeIf { parsed.italic },
        underline = parsed.underline,
        lineThrough = parsed.lineThrough,
        fontSizeEm = parsed.fontSizeEm,
    )
    return spec.takeUnless { it.isEmpty }
}

internal fun extractTextAlign(el: Element): TextAlignKind? {
    val parsed = parseInlineStyle(el.attr("style"))
    return when {
        parsed.alignCenter -> TextAlignKind.CENTER
        parsed.alignRight -> TextAlignKind.END
        else -> null
    }
}

internal fun inlineHtmlStyleSpec(tag: String, el: Element): InlineStyleSpec? {
    val base = when (tag) {
        "u", "ins" -> InlineStyleSpec(underline = true)
        "small" -> InlineStyleSpec(fontSizeEm = 0.85f)
        "big" -> InlineStyleSpec(fontSizeEm = 1.15f)
        "sub" -> InlineStyleSpec(baselineShift = BaselineKind.SUBSCRIPT, fontSizeEm = 0.75f)
        "sup" -> InlineStyleSpec(baselineShift = BaselineKind.SUPERSCRIPT, fontSizeEm = 0.75f)
        "mark" -> InlineStyleSpec(markHighlight = true)
        "font" -> InlineStyleSpec(colorArgb = parseCssColor(el.attr("color"))?.toArgb()?.toLong()?.and(0xFFFFFFFFL))
        "span" -> InlineStyleSpec()
        else -> return null
    }
    val extra = extractStyleSpec(el) ?: return base
    return base.copy(
        colorArgb = extra.colorArgb ?: base.colorArgb,
        backgroundArgb = extra.backgroundArgb ?: base.backgroundArgb,
        fontWeightBold = extra.fontWeightBold ?: base.fontWeightBold,
        fontStyleItalic = extra.fontStyleItalic ?: base.fontStyleItalic,
        underline = base.underline || extra.underline,
        lineThrough = base.lineThrough || extra.lineThrough,
        fontSizeEm = extra.fontSizeEm ?: base.fontSizeEm,
    )
}
