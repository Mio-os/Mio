package com.mine.mio.core.contentui.render

import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.em
import com.mine.mio.core.designsystem.theme.CustomTextFonts
import com.mine.mio.core.renderengine.latex.LatexInlineMeasurer
import com.mine.mio.core.renderengine.latex.LocalLatexMeasurer
import com.mine.mio.core.renderengine.latex.rememberLatexInlineMeasurer
import com.mine.mio.core.contentui.diagnostics.BodyBuildProbe
import com.mine.mio.core.contentui.document.InlineNode
import com.mine.mio.core.contentui.selection.inlineSelectionText
import com.mine.mio.core.contentui.diagnostics.traceLargeTextMeasure

// 段落文本构建 + 组装（InlineParagraphText）：直接消费 AST InlineNode，零 Jsoup DOM。
// 组合外记忆化：键含跨世代语义内容签名/HTML 开关/样式/配色/测量器，判等即零重建；BodyBuildProbe 计的是真实重建次数。
@Composable
internal fun InlineParagraphText(
    nodes: List<InlineNode>,
    textAlign: TextAlign?,
    htmlEnabled: Boolean,
    modifier: Modifier = Modifier,
) {
    val colorScheme = MaterialTheme.colorScheme
    val textStyle = LocalTextStyle.current
    val contentColor = LocalContentColor.current
    val latexMeasurer = LocalLatexMeasurer.current ?: rememberLatexInlineMeasurer()
    val backgroundLuminance = colorScheme.surface.luminance()
    val bodyFonts = LocalBodyFonts.current

    val cacheKey = InlineCacheKey(
        contentSignature = inlineContentSignature(nodes),
        htmlEnabled = htmlEnabled,
        textStyle = textStyle,
        contentColor = contentColor,
        linkColor = colorScheme.primary,
        markBackground = colorScheme.secondaryContainer,
        markForeground = colorScheme.onSecondaryContainer,
        backgroundLuminance = backgroundLuminance,
        measurer = latexMeasurer,
        bodyFonts = bodyFonts,
    )
    val rendered = RichInlineCache.get(cacheKey) ?: buildRenderedParagraph(
        nodes = nodes,
        colorScheme = colorScheme,
        textStyle = textStyle,
        htmlEnabled = htmlEnabled,
        backgroundLuminance = backgroundLuminance,
        latexMeasurer = latexMeasurer,
        contentColor = contentColor,
        bodyFonts = bodyFonts,
    ).also { RichInlineCache.put(cacheKey, it) }

    if (rendered.text.isNotEmpty()) {
        val measureTrace = if (rendered.text.length > 4096) Modifier.traceLargeTextMeasure() else Modifier
        val selection = inlineSelectionText(rendered.text)
        Text(
            text = selection?.text ?: rendered.text,
            style = if (rendered.hasInlineMath) textStyle.copy(lineHeight = TextUnit.Unspecified) else textStyle,
            softWrap = true,
            overflow = TextOverflow.Visible,
            inlineContent = rendered.inlineContents,
            textAlign = textAlign,
            modifier = modifier.then(measureTrace).then(selection?.modifier ?: Modifier),
            onTextLayout = selection?.onTextLayout ?: {},
        )
    }
}

private fun buildRenderedParagraph(
    nodes: List<InlineNode>,
    colorScheme: ColorScheme,
    textStyle: TextStyle,
    htmlEnabled: Boolean,
    backgroundLuminance: Float,
    latexMeasurer: LatexInlineMeasurer,
    contentColor: Color,
    bodyFonts: CustomTextFonts,
): RenderedParagraph {
    val buildStart = System.nanoTime()
    val inlineContents = mutableMapOf<String, InlineTextContent>()
    val text = buildAnnotatedString {
        nodes.forEach {
            appendInlineNode(this, it, colorScheme, inlineContents, textStyle, htmlEnabled, backgroundLuminance, latexMeasurer, contentColor)
        }
    }
    BodyBuildProbe.record(
        nanos = System.nanoTime() - buildStart,
        nodes = nodes.size,
        spans = text.spanStyles.size + text.paragraphStyles.size,
        inlineFormulas = inlineContents.size,
    )
    return RenderedParagraph(bodyFonts.applyTo(text), inlineContents, inlineContents.isNotEmpty())
}

private fun appendInlineNode(
    builder: AnnotatedString.Builder,
    node: InlineNode,
    colorScheme: ColorScheme,
    inlineContents: MutableMap<String, InlineTextContent>,
    textStyle: TextStyle,
    htmlEnabled: Boolean,
    backgroundLuminance: Float,
    latexMeasurer: LatexInlineMeasurer,
    contentColor: Color,
) {
    fun appendAll(children: List<InlineNode>) {
        for (child in children) {
            appendInlineNode(builder, child, colorScheme, inlineContents, textStyle, htmlEnabled, backgroundLuminance, latexMeasurer, contentColor)
        }
    }

    when (node) {
        is InlineNode.Text -> builder.append(node.value)
        is InlineNode.LineBreak -> builder.append('\n')
        is InlineNode.Strong -> builder.withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { appendAll(node.children) }
        is InlineNode.Emphasis -> builder.withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { appendAll(node.children) }
        is InlineNode.Strikethrough -> builder.withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough)) { appendAll(node.children) }
        is InlineNode.CodeSpan -> builder.withStyle(
            SpanStyle(
                fontFamily = FontFamily.Monospace,
                fontSize = 0.95.em,
                color = colorScheme.primary,
            ),
        ) { builder.append(node.code) }
        is InlineNode.Link -> {
            if (node.href.isNotEmpty()) {
                builder.withLink(LinkAnnotation.Url(node.href)) {
                    builder.withStyle(
                        SpanStyle(color = colorScheme.primary, textDecoration = TextDecoration.Underline),
                    ) { appendAll(node.children) }
                }
            } else {
                appendAll(node.children)
            }
        }
        is InlineNode.InlineMath -> builder.appendMathInline(node.latex, inlineContents, latexMeasurer, textStyle, contentColor)
        // 嵌套 img（如链接内徽章图）到不了块级拆分：保 alt 文本兜底，绝不静默吞节点
        is InlineNode.InlineImage -> if (node.alt.isNotBlank()) builder.append(node.alt)
        is InlineNode.StyledSpan -> {
            if (htmlEnabled && !node.style.isEmpty) {
                builder.withStyle(node.style.toComposeSpanStyle(colorScheme, backgroundLuminance)) {
                    appendAll(node.children)
                }
            } else {
                appendAll(node.children)
            }
        }
    }
}
