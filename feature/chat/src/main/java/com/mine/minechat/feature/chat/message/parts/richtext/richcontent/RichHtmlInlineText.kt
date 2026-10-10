package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.BaselineShift
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.em
import com.mine.minechat.feature.chat.message.parts.richtext.parseCssColor
import com.mine.minechat.feature.chat.message.parts.richtext.readableTextColor

/**
 * ② 行内文本机械（[RichHtmlContent] 拆件，硬门 300 纪律）：runs → [AnnotatedString] +
 * 扁平行内样式 → [SpanStyle] + 标题档。视觉口径对齐正文管线：字色 [readableTextColor]
 * 暗色修正、mark = secondaryContainer 高亮、code = 等宽、fontSize em = CSS 乘法语义
 * （相对当前字号——挂 [TextStyle] 继承链上时容器 em 会先乘一轮）。
 */

/** runs → AnnotatedString（[prefix] 供列表序号/圆点，无样式）。 */
@Composable
internal fun richAnnotated(runs: List<RichTextRun>, prefix: String = ""): AnnotatedString {
    val scheme = MaterialTheme.colorScheme
    val backgroundLuminance = scheme.surface.luminance()
    return buildAnnotatedString {
        if (prefix.isNotEmpty()) append(prefix)
        runs.forEach { run ->
            withStyle(spanStyleOf(run.style, scheme, backgroundLuminance)) { append(run.text) }
        }
    }
}

/** 扁平行内样式 → SpanStyle（暗色修正同正文管线；em 相对当前字号 = CSS 乘法语义）。 */
private fun spanStyleOf(
    style: RichHtmlStyle,
    scheme: ColorScheme,
    backgroundLuminance: Float,
): SpanStyle {
    val decoration = buildList {
        if (style.underline) add(TextDecoration.Underline)
        if (style.strike) add(TextDecoration.LineThrough)
        if (style.link != null) add(TextDecoration.Underline)
    }.fold(TextDecoration.None) { acc, d -> acc + d }
    val tagFontSize = when (style.size) {
        RichHtmlSize.Small -> 0.85.em
        RichHtmlSize.Big -> 1.2.em
        RichHtmlSize.Sub, RichHtmlSize.Sup -> 0.7.em
        RichHtmlSize.Normal -> TextUnit.Unspecified
    }
    val baseline = when (style.size) {
        RichHtmlSize.Sub -> BaselineShift.Subscript
        RichHtmlSize.Sup -> BaselineShift.Superscript
        else -> null
    }
    return SpanStyle(
        color = style.color?.let { readableTextColor(parseCssColor(it), backgroundLuminance) }
            ?: if (style.mark) scheme.onSecondaryContainer else Color.Unspecified,
        background = style.background?.let { parseInlineBackground(it) }
            ?: if (style.mark) scheme.secondaryContainer else Color.Unspecified,
        fontFamily = if (style.code) FontFamily.Monospace else null,
        fontWeight = if (style.bold) FontWeight.Bold else null,
        fontStyle = if (style.italic) FontStyle.Italic else null,
        textDecoration = decoration.takeIf { it != TextDecoration.None },
        fontSize = style.fontSizeEm?.em ?: tagFontSize,
        baselineShift = baseline,
    )
}

/** 标题档：h1/h2 = titleMedium、h3/h4 = titleSmall、h5/h6 = bodyLarge 粗体。 */
@Composable
internal fun headingStyle(level: Int): TextStyle = when (level) {
    1, 2 -> MaterialTheme.typography.titleMedium
    3, 4 -> MaterialTheme.typography.titleSmall
    else -> MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Bold)
}
