package com.mine.mio.feature.chat.message.parts.richtext

import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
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
import androidx.compose.ui.text.style.BaselineShift
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.takeOrElse
import com.mine.mio.core.designsystem.theme.CustomTextFonts
import com.mine.mio.core.model.cache.SynchronizedLruCache
import com.mine.mio.core.renderengine.latex.LatexInlineMeasurer
import com.mine.mio.core.renderengine.latex.LocalLatexMeasurer
import com.mine.mio.core.renderengine.latex.rememberLatexInlineMeasurer
import com.mine.mio.feature.chat.message.document.BaselineKind
import com.mine.mio.feature.chat.message.document.InlineNode
import com.mine.mio.feature.chat.message.document.InlineStyleSpec
import com.mine.mio.feature.chat.message.document.TextAlignKind
import com.mine.mio.feature.chat.message.inlineSelectionText
import com.mine.mio.feature.chat.message.LocalCanonicalSelectionDocument
import com.mine.mio.feature.chat.message.LocalCanonicalSelectionOwner
import com.mine.mio.feature.chat.message.inlineSelectionProjection
import com.mine.mio.feature.chat.message.rememberDocumentReadText
import com.mine.mio.feature.chat.message.document.inlineFormulaSelectionText
import com.mine.mio.feature.chat.message.traceLargeTextMeasure

// AST 语义行内节点渲染器（零 Jsoup DOM 依赖）：
// 直接消费不可变 List<InlineNode>，经组合外 LRU 缓存构建 AnnotatedString + InlineTextContent。
private data class DocInlineCacheKey(
    val inlines: List<InlineNode>,
    val textStyle: TextStyle,
    val contentColor: Color,
    val linkColor: Color,
    val markBg: Color,
    val markFg: Color,
    val bgLuminance: Float,
    val measurer: LatexInlineMeasurer,
    val bodyFonts: CustomTextFonts,
)

private val DocumentInlineCache = SynchronizedLruCache<DocInlineCacheKey, RenderedParagraph>(512)

internal fun TextAlignKind?.toComposeTextAlign(): TextAlign? = when (this) {
    TextAlignKind.START -> TextAlign.Start
    TextAlignKind.CENTER -> TextAlign.Center
    TextAlignKind.END -> TextAlign.End
    TextAlignKind.JUSTIFY -> TextAlign.Justify
    null -> null
}

internal fun InlineStyleSpec.toComposeSpanStyle(
    colorScheme: ColorScheme,
    backgroundLuminance: Float,
): SpanStyle {
    val bg = when {
        markHighlight -> colorScheme.secondaryContainer
        backgroundArgb != null -> Color(backgroundArgb)
        else -> null
    }
    val rawFg = colorArgb?.let { Color(it) }
    val effBgLum = bg?.luminance() ?: backgroundLuminance
    val fg = when {
        rawFg != null -> readableTextColor(rawFg, effBgLum)
        markHighlight -> colorScheme.onSecondaryContainer
        bg != null -> if (effBgLum > 0.5f) Color.Black else Color.White
        else -> null
    }
    val deco = buildList {
        if (underline) add(TextDecoration.Underline)
        if (lineThrough) add(TextDecoration.LineThrough)
    }.fold(TextDecoration.None) { acc, d -> acc + d }
    val shift = when (baselineShift) {
        BaselineKind.SUBSCRIPT -> BaselineShift.Subscript
        BaselineKind.SUPERSCRIPT -> BaselineShift.Superscript
        null -> null
    }
    return SpanStyle(
        color = fg ?: Color.Unspecified,
        background = bg ?: Color.Unspecified,
        fontWeight = if (fontWeightBold == true) FontWeight.Bold else null,
        fontStyle = if (fontStyleItalic == true) FontStyle.Italic else null,
        textDecoration = deco.takeIf { it != TextDecoration.None },
        fontSize = fontSizeEm?.em ?: TextUnit.Unspecified,
        baselineShift = shift,
        fontFamily = if (fontFamilyMonospace) FontFamily.Monospace else null,
    )
}

@Composable
internal fun DocumentInlineText(
    inlines: List<InlineNode>,
    modifier: Modifier = Modifier,
    textAlign: TextAlign? = null,
) {
    if (inlines.isEmpty()) return
    val context = rememberDocumentInlineContext()
    val textStyle = context.textStyle
    val rendered = context.paragraph(inlines)
    if (rendered.text.isEmpty()) return
    val measureTrace = if (rendered.text.length > 4096) Modifier.traceLargeTextMeasure() else Modifier
    val source = LocalCanonicalSelectionDocument.current
    val owner = LocalCanonicalSelectionOwner.current
    val projection = remember(source, inlines) { source?.inlineSelectionProjection(inlines) }
    val span = projection?.span
    val annotated = remember(rendered.text, owner, projection) { projection?.annotate(rendered.text, owner) ?: rendered.text }
    val selection = inlineSelectionText(annotated, canonicalMapped = annotated !== rendered.text)
    val drawText = selection?.text ?: rendered.text
    val drawStyle = (if (rendered.hasInlineMath) textStyle.copy(lineHeight = TextUnit.Unspecified) else textStyle)
        .let { if (textAlign == null) it else it.copy(textAlign = textAlign) }
    val read = rememberDocumentReadText(source, span, drawText, drawStyle)
    Text(
        text = drawText,
        style = drawStyle,
        softWrap = true,
        overflow = TextOverflow.Visible,
        inlineContent = rendered.inlineContents,
        modifier = modifier.then(measureTrace).then(selection?.modifier ?: Modifier).then(read?.modifier ?: Modifier),
        onTextLayout = { result -> selection?.onTextLayout?.invoke(result); read?.onTextLayout?.invoke(result) },
    )
}

@Composable
internal fun rememberDocumentInlineContext(): DocumentInlineContext {
    val colorScheme = MaterialTheme.colorScheme
    val textStyle = LocalTextStyle.current
    val contentColor = LocalContentColor.current
    val latexMeasurer = LocalLatexMeasurer.current ?: rememberLatexInlineMeasurer()
    val bgLuminance = colorScheme.surface.luminance()
    val bodyFonts = LocalBodyFonts.current
    return remember(colorScheme, textStyle, contentColor, latexMeasurer, bodyFonts) {
        DocumentInlineContext(colorScheme, textStyle, contentColor, bgLuminance, latexMeasurer, bodyFonts)
    }
}

internal class DocumentInlineContext(
    private val colorScheme: ColorScheme,
    val textStyle: TextStyle,
    private val contentColor: Color,
    private val bgLuminance: Float,
    private val latexMeasurer: LatexInlineMeasurer,
    private val bodyFonts: CustomTextFonts,
) {
    fun paragraph(inlines: List<InlineNode>, textStyle: TextStyle = this.textStyle): RenderedParagraph {
        val key = DocInlineCacheKey(
            inlines = inlines,
            textStyle = textStyle,
            contentColor = contentColor,
            linkColor = colorScheme.primary,
            markBg = colorScheme.secondaryContainer,
            markFg = colorScheme.onSecondaryContainer,
            bgLuminance = bgLuminance,
            measurer = latexMeasurer,
            bodyFonts = bodyFonts,
        )
        return DocumentInlineCache.get(key) ?: buildDocumentParagraph(
            inlines = inlines,
            colorScheme = colorScheme,
            textStyle = textStyle,
            contentColor = contentColor,
            bgLuminance = bgLuminance,
            measurer = latexMeasurer,
            bodyFonts = bodyFonts,
        ).also { DocumentInlineCache.put(key, it) }
    }
}

private fun buildDocumentParagraph(
    inlines: List<InlineNode>,
    colorScheme: ColorScheme,
    textStyle: TextStyle,
    contentColor: Color,
    bgLuminance: Float,
    measurer: LatexInlineMeasurer,
    bodyFonts: CustomTextFonts,
): RenderedParagraph {
    val inlineContents = mutableMapOf<String, InlineTextContent>()
    val text = buildAnnotatedString {
        appendDocumentInlines(this, inlines, colorScheme, inlineContents, textStyle, contentColor, bgLuminance, measurer)
    }
    return RenderedParagraph(bodyFonts.applyTo(text), inlineContents, inlineContents.isNotEmpty())
}

private fun appendDocumentInlines(
    builder: AnnotatedString.Builder,
    nodes: List<InlineNode>,
    colorScheme: ColorScheme,
    inlineContents: MutableMap<String, InlineTextContent>,
    textStyle: TextStyle,
    contentColor: Color,
    bgLuminance: Float,
    measurer: LatexInlineMeasurer,
) {
    for (node in nodes) {
        when (node) {
            is InlineNode.Text -> builder.append(node.value)
            is InlineNode.LineBreak -> builder.append('\n')
            is InlineNode.Strong -> builder.withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) {
                appendDocumentInlines(builder, node.children, colorScheme, inlineContents, textStyle, contentColor, bgLuminance, measurer)
            }
            is InlineNode.Emphasis -> builder.withStyle(SpanStyle(fontStyle = FontStyle.Italic)) {
                appendDocumentInlines(builder, node.children, colorScheme, inlineContents, textStyle, contentColor, bgLuminance, measurer)
            }
            is InlineNode.Strikethrough -> builder.withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough)) {
                appendDocumentInlines(builder, node.children, colorScheme, inlineContents, textStyle, contentColor, bgLuminance, measurer)
            }
            is InlineNode.CodeSpan -> builder.withStyle(
                SpanStyle(fontFamily = FontFamily.Monospace, fontSize = 0.95.em, color = colorScheme.primary),
            ) {
                builder.append(node.code)
            }
            is InlineNode.Link -> {
                if (node.href.isNotEmpty()) {
                    builder.withLink(LinkAnnotation.Url(node.href)) {
                        builder.withStyle(SpanStyle(color = colorScheme.primary, textDecoration = TextDecoration.Underline)) {
                            appendDocumentInlines(builder, node.children, colorScheme, inlineContents, textStyle, contentColor, bgLuminance, measurer)
                        }
                    }
                } else {
                    appendDocumentInlines(builder, node.children, colorScheme, inlineContents, textStyle, contentColor, bgLuminance, measurer)
                }
            }
            is InlineNode.InlineImage -> if (node.alt.isNotBlank()) builder.append(node.alt)
            is InlineNode.InlineMath -> {
                val key = "math:${node.latex}"
                if (inlineContents.containsKey(key)) {
                    builder.appendInlineContent(key, inlineFormulaSelectionText(node.latex))
                } else {
                    val fontSize = textStyle.fontSize.takeOrElse { 16.sp }
                    val content = measurer.inlineContent(node.latex, fontSize, contentColor)
                    if (content != null) {
                        builder.appendInlineContent(key, inlineFormulaSelectionText(node.latex))
                        inlineContents[key] = content
                    } else {
                        builder.append(inlineFormulaSelectionText(node.latex))
                    }
                }
            }
            is InlineNode.StyledSpan -> {
                val span = node.style.toComposeSpanStyle(colorScheme, bgLuminance)
                builder.withStyle(span) {
                    appendDocumentInlines(builder, node.children, colorScheme, inlineContents, textStyle, contentColor, bgLuminance, measurer)
                }
            }
        }
    }
}
