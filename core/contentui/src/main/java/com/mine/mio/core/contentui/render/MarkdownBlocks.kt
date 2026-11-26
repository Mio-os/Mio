package com.mine.mio.core.contentui.render

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.contentui.document.DocumentBlock
import com.mine.mio.core.contentui.document.InlineStyleSpec
import dev.chrisbanes.haze.HazeState

// AST-first 块级渲染实现：直接分派 DocumentBlock 到原生 Compose 组件，零 Jsoup DOM 接触。
private val BlockQuoteBarWidth = 3.dp
private val BlockQuoteContentInset = 12.dp
private val ListBulletEndGap = 4.dp
private const val MaxListIndentDepth = 5

@Composable
fun MarkdownDocumentBlock(
    block: DocumentBlock,
    hazeState: HazeState?,
    htmlEnabled: Boolean = false,
) {
    when (block) {
        is DocumentBlock.Paragraph -> MarkdownParagraphBlock(block, hazeState, htmlEnabled)
        is DocumentBlock.Heading -> MarkdownHeadingBlock(block, htmlEnabled)
        is DocumentBlock.CodeFence -> LocalContentComponents.current.CodeFence(block, hazeState, null)
        is DocumentBlock.ListBlock -> MarkdownListBlock(block, level = 0, hazeState = hazeState, htmlEnabled = htmlEnabled)
        is DocumentBlock.Blockquote -> MarkdownBlockquoteBlock(block, hazeState, htmlEnabled)
        is DocumentBlock.Table -> MarkdownTable(block, htmlEnabled = htmlEnabled)
        is DocumentBlock.ThematicBreak -> HorizontalDivider(
            modifier = Modifier,
            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.4f),
            thickness = 0.5.dp,
        )
        is DocumentBlock.MathBlock -> MathBlock(block.latex, modifier = Modifier.fillMaxWidth())
        is DocumentBlock.ImageBlock -> LocalContentComponents.current.Image(block.src, hazeState)
        is DocumentBlock.SvgBlock -> MarkdownSvgBlock(block)
        is DocumentBlock.Details -> if (htmlEnabled) {
            MarkdownDetailsBlock(block, hazeState)
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (block.summary.isNotEmpty()) InlineParagraphBlock(block.summary, htmlEnabled = false, hazeState = hazeState)
                block.children.forEach { MarkdownDocumentBlock(it, hazeState, htmlEnabled = false) }
            }
        }
        is DocumentBlock.StyledContainer -> if (htmlEnabled) {
            HtmlBlockContainer(block, hazeState, htmlEnabled = true)
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                block.children.forEach { MarkdownDocumentBlock(it, hazeState, htmlEnabled = false) }
            }
        }
    }
}

@Composable
private fun WithOptionalBlockStyle(
    style: InlineStyleSpec?,
    htmlEnabled: Boolean,
    content: @Composable () -> Unit,
) {
    val colorScheme = MaterialTheme.colorScheme
    val spanStyle = if (htmlEnabled && style != null && !style.isEmpty) {
        style.toComposeSpanStyle(colorScheme, colorScheme.surface.luminance())
    } else null
    if (spanStyle != null) {
        ProvideTextStyle(LocalTextStyle.current.merge(spanStyle), content)
    } else {
        content()
    }
}

@Composable
private fun MarkdownParagraphBlock(
    block: DocumentBlock.Paragraph,
    hazeState: HazeState?,
    htmlEnabled: Boolean,
) {
    WithOptionalBlockStyle(block.style, htmlEnabled) {
        val align = if (htmlEnabled) block.textAlign?.toComposeTextAlign() else null
        val modifier = if (align != null) Modifier.fillMaxWidth() else Modifier
        InlineParagraphBlock(
            nodes = block.inlines,
            modifier = modifier,
            textAlign = align,
            htmlEnabled = htmlEnabled,
            hazeState = hazeState,
        )
    }
}

@Composable
private fun MarkdownHeadingBlock(
    block: DocumentBlock.Heading,
    htmlEnabled: Boolean,
) {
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
    val align = if (htmlEnabled) block.textAlign?.toComposeTextAlign() else null
    val modifier = if (align != null) {
        Modifier.fillMaxWidth().padding(vertical = vertical)
    } else {
        Modifier.padding(vertical = vertical)
    }
    WithOptionalBlockStyle(block.style, htmlEnabled) {
        ProvideTextStyle(LocalTextStyle.current.merge(headingStyle)) {
            InlineParagraphBlock(
                nodes = block.inlines,
                modifier = modifier,
                textAlign = align,
                htmlEnabled = htmlEnabled,
            )
        }
    }
}

@Composable
private fun MarkdownListBlock(
    block: DocumentBlock.ListBlock,
    level: Int = 0,
    hazeState: HazeState? = null,
    htmlEnabled: Boolean = false,
) {
    val itemSpacing = if (block.tight) 4.dp else 12.dp
    // 递归列表已由父项 Row(bullet + Column) 自然提供线性层级缩进，禁止再叠 level*N 的平方缩进；
    // 达到 MaxListIndentDepth 后将深层子列表扁平落在当前列内，防止极深嵌套把正文压成单字竖排。
    Column(
        modifier = Modifier.padding(top = 2.dp, bottom = 2.dp),
        verticalArrangement = Arrangement.spacedBy(itemSpacing),
    ) {
        block.items.forEachIndexed { idx, item ->
            val bullet = if (block.ordered) "${item.ordinal ?: (block.startNumber + idx)}. " else "• "
            val nestedLists = if (level >= MaxListIndentDepth) item.blocks.filterIsInstance<DocumentBlock.ListBlock>() else emptyList()
            val rowBlocks = if (nestedLists.isEmpty()) item.blocks else item.blocks.filterNot { it is DocumentBlock.ListBlock }
            Row(modifier = Modifier.padding(vertical = 1.dp)) {
                Text(
                    text = LocalBodyFonts.current.rememberText(bullet),
                    color = MaterialTheme.textColors.link,
                    style = LocalTextStyle.current,
                    modifier = Modifier.padding(end = ListBulletEndGap),
                )
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(itemSpacing)) {
                    rowBlocks.forEach { child ->
                        if (child is DocumentBlock.ListBlock) {
                            MarkdownListBlock(child, level = level + 1, hazeState = hazeState, htmlEnabled = htmlEnabled)
                        } else {
                            MarkdownDocumentBlock(child, hazeState, htmlEnabled)
                        }
                    }
                }
            }
            nestedLists.forEach { child ->
                MarkdownListBlock(child, level = level + 1, hazeState = hazeState, htmlEnabled = htmlEnabled)
            }
        }
    }
}

@Composable
private fun MarkdownBlockquoteBlock(
    block: DocumentBlock.Blockquote,
    hazeState: HazeState?,
    htmlEnabled: Boolean = false,
) {
    val colorScheme = MaterialTheme.colorScheme
    ProvideTextStyle(LocalTextStyle.current.copy(fontStyle = FontStyle.Italic, color = colorScheme.onSurfaceVariant)) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .drawWithContent {
                    drawRect(
                        color = colorScheme.onSurfaceVariant.copy(alpha = 0.3f),
                        size = Size(BlockQuoteBarWidth.toPx(), size.height),
                    )
                    drawContent()
                }
                .padding(start = BlockQuoteContentInset),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            block.children.forEach { MarkdownDocumentBlock(it, hazeState, htmlEnabled) }
        }
    }
}

@Composable
fun StableMarkdownBlockContent(
    block: StableMarkdownBlock,
    hazeState: HazeState?,
    htmlEnabled: Boolean,
) {
    androidx.compose.runtime.CompositionLocalProvider(LocalInlineSignatureIndex provides block.inlineSignatures) {
    when (val node = block.block) {
        is DocumentBlock.CodeFence -> LocalContentComponents.current.CodeFence(node, hazeState, block.codeSource)
        is DocumentBlock.Table -> MarkdownTable(node, precomputedModel = block.tableModel, htmlEnabled = htmlEnabled)
        else -> MarkdownDocumentBlock(node, hazeState, htmlEnabled)
    }
    }
}
