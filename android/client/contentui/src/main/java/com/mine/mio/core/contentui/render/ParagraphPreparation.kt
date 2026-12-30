package com.mine.mio.core.contentui.render

import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import com.mine.mio.core.contentui.SharedPreparation
import com.mine.mio.core.contentui.document.InlineNode
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.renderengine.latex.LatexInlineMeasurer
import com.mine.mio.core.renderengine.latex.LocalLatexMeasurer
import com.mine.mio.core.renderengine.latex.rememberLatexInlineMeasurer
import com.mine.mio.core.designsystem.theme.CustomTextFonts
import com.mine.mio.core.designsystem.theme.JetBrainsMono
import com.mine.mio.core.designsystem.theme.style.mioCodeFontFamily

internal class ParagraphDraftSlot {
    @Volatile var prepared: Pair<InlineCacheKey, RenderedParagraph>? = null
}

internal suspend fun prepareParagraph(key: InlineCacheKey, slot: ParagraphDraftSlot, cacheable: Boolean,
    build: () -> RenderedParagraph): RenderedParagraph {
    slot.prepared?.takeIf { it.first == key }?.let {
        if (cacheable) RichInlineCache.put(key, it.second)
        return it.second
    }
    val result = if (cacheable) RichInlineCache.prepare(key, build) else RichInlineCache.get(key) ?: build()
    slot.prepared = key to result
    return result
}

internal data class ParagraphEnvironment(
    val colors: ColorScheme, val style: TextStyle, val color: Color,
    val math: LatexInlineMeasurer?, val fonts: CustomTextFonts, val html: Boolean,
    val contentColors: MarkdownContentColors = defaultMarkdownContentColors(colors),
    val codeFontFamily: FontFamily = JetBrainsMono,
) {
    fun key(nodes: List<InlineNode>, signature: String = inlineContentSignature(nodes)) = InlineCacheKey(
        signature, html, style, color,
        contentColors.link, contentColors.inlineCode, contentColors.inlineCodeBackground,
        colors.secondaryContainer, colors.onSecondaryContainer, contentColors.surfaceLuminance,
        math?.cacheKey?.takeIf { hasInlineMath(nodes) }, fonts, codeFontFamily,
    )
    fun build(nodes: List<InlineNode>): RenderedParagraph = buildRenderedParagraph(
        nodes, colors, style, html, contentColors.surfaceLuminance, math, color, contentColors, codeFontFamily,
    )
}

internal fun hasInlineMath(nodes: List<InlineNode>): Boolean = nodes.any { node -> when (node) {
    is InlineNode.InlineMath -> true
    is InlineNode.Strong -> hasInlineMath(node.children)
    is InlineNode.Emphasis -> hasInlineMath(node.children)
    is InlineNode.Strikethrough -> hasInlineMath(node.children)
    is InlineNode.Link -> hasInlineMath(node.children)
    is InlineNode.StyledSpan -> hasInlineMath(node.children)
    else -> false
} }

@Composable
internal fun paragraphEnvironment(html: Boolean): ParagraphEnvironment {
    val bodyFonts = LocalBodyFonts.current
    return ParagraphEnvironment(
        MaterialTheme.styleColors.colorScheme,
        bodyFonts.applyToStyle(LocalTextStyle.current),
        LocalContentColor.current,
        LocalLatexMeasurer.current ?: rememberLatexInlineMeasurer(),
        bodyFonts,
        html,
        rememberMarkdownContentColors(),
        MaterialTheme.mioCodeFontFamily,
    )
}

internal fun paragraphPlaceholders(text: AnnotatedString, contents: Map<String, InlineTextContent>) =
    text.getStringAnnotations(0, text.length).mapNotNull { range ->
        contents[range.item]?.let { AnnotatedString.Range(it.placeholder, range.start, range.end) }
    }
