package com.mine.mio.feature.chat.message.parts.richtext

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.feature.chat.message.document.DocumentBlock
import com.mine.mio.feature.chat.message.document.InlineStyleSpec
import com.mine.mio.feature.chat.message.LocalCanonicalSelectionDocument
import com.mine.mio.feature.chat.message.LocalCanonicalSelectionSpan
import com.mine.mio.feature.chat.message.blockSpan
import com.mine.mio.feature.chat.message.s2Span
import com.mine.mio.feature.chat.message.parts.richtext.richcontent.LocalRichContentContext
import com.mine.mio.feature.chat.message.parts.richtext.richcontent.LocalRichContentCoordinator
import com.mine.mio.feature.chat.message.parts.richtext.richcontent.RichActivationRequest
import com.mine.mio.feature.chat.message.parts.richtext.richcontent.RichBlockId
import com.mine.mio.feature.chat.message.parts.richtext.richcontent.RichContentBlockCard
import com.mine.mio.feature.chat.message.parts.richtext.richcontent.RichContentRoute
import com.mine.mio.feature.chat.message.parts.richtext.richcontent.RichRoute
import com.mine.mio.feature.chat.message.parts.richtext.richcontent.rememberRichContentActivator
import dev.chrisbanes.haze.HazeState

// AST 语义块级渲染器（零 Jsoup DOM 依赖）：
// 消费纯不可变 DocumentBlock，统一覆盖段落、标题、代码块（完整源码 + 50 行预览 + Mermaid/HTML 路由）、
// 列表、引用、表格、分割线、公式块、单图、details 折叠卡与 HTML 样式容器。
private val DocBlockQuoteBarWidth = 3.dp
private val DocBlockQuoteInset = 12.dp
private val DocListLevelInset = 12.dp

@Composable
internal fun DocumentBlockView(
    block: DocumentBlock,
    hazeState: HazeState?,
    listLevel: Int = 0,
) {
    when (block) {
        is DocumentBlock.Paragraph -> DocumentParagraphView(block)
        is DocumentBlock.Heading -> DocumentHeadingView(block)
        is DocumentBlock.CodeFence -> DocumentCodeFenceView(block, hazeState)
        is DocumentBlock.ListBlock -> DocumentListView(block, hazeState, listLevel)
        is DocumentBlock.Blockquote -> DocumentBlockquoteView(block, hazeState)
        is DocumentBlock.Table -> DocumentTableBlock(block)
        is DocumentBlock.ThematicBreak -> HorizontalDivider(
            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.4f),
            thickness = 0.5.dp,
        )
        is DocumentBlock.MathBlock -> {
            val span = LocalCanonicalSelectionDocument.current?.blockSpan(block) ?: LocalCanonicalSelectionSpan.current
            CompositionLocalProvider(LocalCanonicalSelectionSpan provides span) { MathBlock(latex = block.latex) }
        }
        is DocumentBlock.ImageBlock -> MarkdownImageBlock(src = block.src, hazeState = hazeState)
        is DocumentBlock.Details -> DocumentDetailsView(block, hazeState)
        is DocumentBlock.StyledContainer -> DocumentStyledContainerView(block, hazeState)
    }
}

@Composable
private fun WithOptionalBlockStyle(style: InlineStyleSpec?, content: @Composable () -> Unit) {
    if (style == null || style.isEmpty) {
        content()
        return
    }
    val span = style.toComposeSpanStyle(MaterialTheme.colorScheme, MaterialTheme.colorScheme.surface.luminance())
    ProvideTextStyle(LocalTextStyle.current.merge(span), content)
}

@Composable
private fun DocumentParagraphView(block: DocumentBlock.Paragraph) {
    val align = block.textAlign.toComposeTextAlign()
    val mod = if (align != null) Modifier.fillMaxWidth() else Modifier
    WithOptionalBlockStyle(block.style) {
        DocumentInlineText(inlines = block.inlines, textAlign = align, modifier = mod)
    }
}

@Composable
private fun DocumentHeadingView(block: DocumentBlock.Heading) {
    val headingStyle = when (block.level) {
        1 -> MaterialTheme.typography.headlineSmall
        2 -> MaterialTheme.typography.titleLarge
        3 -> MaterialTheme.typography.titleMedium
        4 -> MaterialTheme.typography.titleSmall
        else -> MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold)
    }
    val vertical = when (block.level) {
        1 -> 12.dp; 2 -> 10.dp; 3 -> 8.dp; else -> 6.dp
    }
    val align = block.textAlign.toComposeTextAlign()
    val mod = if (align != null) Modifier.fillMaxWidth().padding(vertical = vertical) else Modifier.padding(vertical = vertical)
    WithOptionalBlockStyle(block.style) {
        ProvideTextStyle(LocalTextStyle.current.merge(headingStyle)) {
            DocumentInlineText(inlines = block.inlines, textAlign = align, modifier = mod)
        }
    }
}

@Composable
private fun DocumentCodeFenceView(
    block: DocumentBlock.CodeFence,
    hazeState: HazeState?,
) {
    val sourceSpan = LocalCanonicalSelectionDocument.current?.s2Span(block.codeS2Span)
    CompositionLocalProvider(LocalCanonicalSelectionSpan provides sourceSpan) {
        DocumentCodeFenceContent(block, hazeState)
    }
}

@Composable
private fun DocumentCodeFenceContent(block: DocumentBlock.CodeFence, hazeState: HazeState?) {
    val source = remember(block.language, block.code, block.rawCode) {
        val rawLang = block.language.ifBlank { "plaintext" }
        val resolvedLang = if (rawLang == "plaintext" && looksLikeHtmlDocument(block.code)) "html" else rawLang
        MarkdownCodeSource(language = resolvedLang, code = block.code, rawCode = block.rawCode)
    }
    val richContext = LocalRichContentContext.current
    val coordinator = LocalRichContentCoordinator.current
    val route = RichContentRoute.decide(source.language, richContext?.mermaidEnabled == true && coordinator != null)
    if (route is RichRoute.Rich && richContext != null) {
        RichContentBlockCard(
            blockId = RichBlockId(richContext.messageId, richContext.partIndex, block.codeOrdinal),
            language = route.language,
            code = source.code,
            modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
            hazeState = hazeState,
        )
    } else {
        val html = route == RichRoute.HtmlSource
        val activate = rememberRichContentActivator()
        MarkdownCodeBlock(
            source = source,
            modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
            hazeState = hazeState,
            copyText = if (html) source.rawCode else source.code,
            showHtmlActions = html,
            onOpenHtml = if (html && activate != null) {
                { activate(RichActivationRequest.Html(source.rawCode)) }
            } else null,
        )
    }
}

@Composable
private fun DocumentListView(
    block: DocumentBlock.ListBlock,
    hazeState: HazeState?,
    level: Int,
) {
    val itemSpacing = if (block.tight) 4.dp else 12.dp
    Column(
        modifier = Modifier.padding(start = (level * DocListLevelInset.value).dp, top = 2.dp, bottom = 2.dp),
        verticalArrangement = Arrangement.spacedBy(itemSpacing),
    ) {
        block.items.forEachIndexed { idx, item ->
            val bullet = if (block.ordered) "${item.ordinal ?: (block.startNumber + idx)}. " else "• "
            Row(modifier = Modifier.padding(vertical = 1.dp)) {
                val marker: @Composable () -> Unit = {
                    Text(
                        text = LocalBodyFonts.current.rememberText(bullet),
                        color = MaterialTheme.textColors.link,
                        style = LocalTextStyle.current,
                        modifier = Modifier.padding(end = 6.dp).then(if (item.isContinuation)
                            Modifier.clearAndSetSemantics {}.drawWithContent {} else Modifier),
                    )
                }
                if (item.isContinuation) DisableSelection { marker() } else marker()
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(itemSpacing)) {
                    item.blocks.forEach { child ->
                        DocumentBlockView(child, hazeState = hazeState, listLevel = level + 1)
                    }
                }
            }
        }
    }
}

@Composable
private fun DocumentBlockquoteView(block: DocumentBlock.Blockquote, hazeState: HazeState?) {
    val colorScheme = MaterialTheme.colorScheme
    ProvideTextStyle(LocalTextStyle.current.copy(fontStyle = FontStyle.Italic, color = colorScheme.onSurfaceVariant)) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .drawWithContent {
                    drawRect(
                        color = colorScheme.onSurfaceVariant.copy(alpha = 0.3f),
                        size = Size(DocBlockQuoteBarWidth.toPx(), size.height),
                    )
                    drawContent()
                }
                .padding(start = DocBlockQuoteInset),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            block.children.forEach { DocumentBlockView(it, hazeState = hazeState) }
        }
    }
}

@Composable
private fun DocumentStyledContainerView(block: DocumentBlock.StyledContainer, hazeState: HazeState?) {
    WithOptionalBlockStyle(block.style) {
        Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            block.children.forEach { child ->
                val aligned = if (block.textAlign != null && child is DocumentBlock.Paragraph && child.textAlign == null) {
                    child.copy(textAlign = block.textAlign)
                } else child
                DocumentBlockView(aligned, hazeState = hazeState)
            }
        }
    }
}
