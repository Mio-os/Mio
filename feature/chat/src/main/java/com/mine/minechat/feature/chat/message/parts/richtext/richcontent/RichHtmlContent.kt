package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.BaselineShift
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.mine.minechat.feature.chat.message.parts.richtext.parseCssColor
import com.mine.minechat.feature.chat.message.parts.richtext.readableTextColor

/**
 * ② 原生渲染的 Compose 面（台账 T9，方案 §3.5 / D13）：[RichHtmlBlock] 树 → 组合树。
 *
 * 刻意**薄**：树已携带全部结构/样式决定（翻译器 [RichHtmlRenderer] 纯函数可测），此处只做
 * 机械映射——块 → Column/Text/Divider、行内 runs → AnnotatedString（扁平样式 → SpanStyle）。
 * 视觉口径对齐正文管线：字体色走 [parseCssColor] + [readableTextColor] 暗色修正、
 * mark = secondaryContainer 高亮、code = 等宽 + surfaceVariant 底、链接色不做点击
 * （点击策略 = T10/T11）。
 *
 * CSS 子集（背景/圆角/内距/flex/对齐等 §3.5 表）= **T10**：本文件不读任何 style 属性。
 */
@Composable
internal fun RichHtmlContent(blocks: List<RichHtmlBlock>, modifier: Modifier = Modifier) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(RichHtmlGap)) {
        blocks.forEach { block ->
            RichHtmlBlockView(block)
        }
    }
}

@Composable
private fun RichHtmlBlockView(block: RichHtmlBlock) {
    when (block) {
        is RichHtmlBlock.Container -> Column(verticalArrangement = Arrangement.spacedBy(RichHtmlGap)) {
            block.children.forEach { RichHtmlBlockView(it) }
        }
        is RichHtmlBlock.Paragraph -> Text(richAnnotated(block.runs), style = MaterialTheme.typography.bodyMedium)
        is RichHtmlBlock.TextBlock -> Text(richAnnotated(block.runs), style = MaterialTheme.typography.bodyMedium)
        is RichHtmlBlock.Heading -> Text(
            text = richAnnotated(block.runs),
            style = headingStyle(block.level),
        )
        is RichHtmlBlock.ListBlock -> Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            block.items.forEachIndexed { index, runs ->
                Text(
                    text = richAnnotated(runs, prefix = if (block.ordered) "${index + 1}. " else "• "),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
        RichHtmlBlock.Divider -> HorizontalDivider(
            modifier = Modifier.padding(vertical = 2.dp),
            color = MaterialTheme.colorScheme.outlineVariant,
        )
        is RichHtmlBlock.Preformatted -> Surface(
            shape = RoundedCornerShape(6.dp),
            color = MaterialTheme.colorScheme.surfaceVariant,
        ) {
            Text(
                text = block.text,
                fontFamily = FontFamily.Monospace,
                fontSize = 13.sp,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            )
        }
        is RichHtmlBlock.Quote -> Row(Modifier.height(IntrinsicSize.Min)) {
            Box(
                Modifier
                    .width(3.dp)
                    .fillMaxHeight()
                    .background(MaterialTheme.colorScheme.outlineVariant),
            )
            Spacer(Modifier.width(10.dp))
            Column(verticalArrangement = Arrangement.spacedBy(RichHtmlGap)) {
                block.children.forEach { RichHtmlBlockView(it) }
            }
        }
        is RichHtmlBlock.Table -> Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            block.rows.forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    row.cells.forEach { cell ->
                        Text(
                            text = richAnnotated(cell),
                            style = if (row.header) {
                                MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold)
                            } else {
                                MaterialTheme.typography.bodySmall
                            },
                        )
                    }
                }
            }
        }
    }
}

/** runs → AnnotatedString（[prefix] 供列表序号/圆点，无样式）。 */
@Composable
private fun richAnnotated(runs: List<RichTextRun>, prefix: String = ""): AnnotatedString {
    val scheme = MaterialTheme.colorScheme
    val backgroundLuminance = scheme.surface.luminance()
    return buildAnnotatedString {
        if (prefix.isNotEmpty()) append(prefix)
        runs.forEach { run ->
            withStyle(spanStyleOf(run.style, scheme, backgroundLuminance)) { append(run.text) }
        }
    }
}

/** 扁平行内样式 → SpanStyle（暗色修正同正文管线）。 */
private fun spanStyleOf(
    style: RichHtmlStyle,
    scheme: androidx.compose.material3.ColorScheme,
    backgroundLuminance: Float,
): SpanStyle {
    val decoration = buildList {
        if (style.underline) add(TextDecoration.Underline)
        if (style.strike) add(TextDecoration.LineThrough)
        if (style.link != null) add(TextDecoration.Underline)
    }.fold(TextDecoration.None) { acc, d -> acc + d }
    val fontSize = when (style.size) {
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
        background = if (style.mark) scheme.secondaryContainer else Color.Unspecified,
        fontFamily = if (style.code) FontFamily.Monospace else null,
        fontWeight = if (style.bold) FontWeight.Bold else null,
        fontStyle = if (style.italic) FontStyle.Italic else null,
        textDecoration = decoration.takeIf { it != TextDecoration.None },
        fontSize = fontSize,
        baselineShift = baseline,
    )
}

/** 标题档：h1/h2 = titleMedium、h3/h4 = titleSmall、h5/h6 = bodyLarge 粗体。 */
@Composable
private fun headingStyle(level: Int) = when (level) {
    1, 2 -> MaterialTheme.typography.titleMedium
    3, 4 -> MaterialTheme.typography.titleSmall
    else -> MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Bold)
}

private val RichHtmlGap = 6.dp
