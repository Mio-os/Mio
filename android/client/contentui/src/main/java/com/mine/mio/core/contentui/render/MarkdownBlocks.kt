package com.mine.mio.core.contentui.render

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mine.mio.core.contentui.document.DocumentBlock
import com.mine.mio.core.contentui.document.InlineStyleSpec
import com.mine.mio.core.designsystem.component.MioDivider
import com.mine.mio.core.designsystem.theme.style.mioCodeFontFamily
import com.mine.mio.core.designsystem.theme.styleColors
import dev.chrisbanes.haze.HazeState
import com.mine.mio.core.designsystem.theme.mioSpacing

private val MarkdownRuleThickness = 0.5.dp
private val MarkdownListRowPadV = 1.dp

// AST-first 块级渲染实现：直接分派 DocumentBlock 到原生 Compose 组件，零 Jsoup DOM 接触。
private val BlockQuoteBarWidth = 3.dp
private val BlockQuoteContentInset = 12.dp
private val ListBulletEndGap = 4.dp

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
        is DocumentBlock.ThematicBreak -> MioDivider(
            modifier = Modifier,
            color = rememberMarkdownContentColors().divider,
            thickness = MarkdownRuleThickness,
        )
        is DocumentBlock.MathBlock -> MathBlock(block.latex, modifier = Modifier.fillMaxWidth())
        is DocumentBlock.ImageBlock -> LocalContentComponents.current.Image(block.src, hazeState)
        is DocumentBlock.SvgBlock -> MarkdownSvgBlock(block)
        is DocumentBlock.Details -> if (htmlEnabled) {
            MarkdownDetailsBlock(block, hazeState)
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.m)) {
                if (block.summary.isNotEmpty()) InlineParagraphBlock(block.summary, htmlEnabled = false, hazeState = hazeState)
                ForEachKeyedBlock(block.children) { child ->
                    MarkdownDocumentBlock(child, hazeState, htmlEnabled = false)
                }
            }
        }
        is DocumentBlock.StyledContainer -> if (htmlEnabled) {
            HtmlBlockContainer(block, hazeState, htmlEnabled = true)
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.m)) {
                ForEachKeyedBlock(block.children) { child ->
                    MarkdownDocumentBlock(child, hazeState, htmlEnabled = false)
                }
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
    val colorScheme = MaterialTheme.styleColors.colorScheme
    val contentColors = rememberMarkdownContentColors()
    val codeFontFamily = MaterialTheme.mioCodeFontFamily
    val spanStyle = if (htmlEnabled && style != null && !style.isEmpty) {
        style.toComposeSpanStyle(colorScheme, contentColors.surfaceLuminance, codeFontFamily)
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
        1 -> MaterialTheme.mioSpacing.m; 2 -> MaterialTheme.mioSpacing.compact; 3 -> MaterialTheme.mioSpacing.s; else -> MaterialTheme.mioSpacing.sm
    }
    val align = if (htmlEnabled) block.textAlign?.toComposeTextAlign() else null
    val modifier = if (align != null) {
        Modifier.fillMaxWidth().padding(vertical = vertical)
    } else {
        Modifier.padding(vertical = vertical)
    }
    val bodyFonts = LocalBodyFonts.current
    val resolvedHeadingStyle = bodyFonts.applyToHeadingStyle(LocalTextStyle.current.merge(headingStyle))
    WithOptionalBlockStyle(block.style, htmlEnabled) {
        CompositionLocalProvider(LocalInsideMarkdownHeading provides true) {
            ProvideTextStyle(resolvedHeadingStyle) {
                InlineParagraphBlock(
                    nodes = block.inlines,
                    modifier = modifier,
                    textAlign = align,
                    htmlEnabled = htmlEnabled,
                )
            }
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
    val itemSpacing = if (block.tight) MaterialTheme.mioSpacing.xs else MaterialTheme.mioSpacing.m
    // 递归列表已由父项 Row(bullet + Column) 自然提供线性层级缩进，禁止再叠 level*N 的平方缩进；
    // 达到 MaxListIndentDepth 后将深层子列表扁平落在当前列内，防止极深嵌套把正文压成单字竖排。
    Column(
        modifier = Modifier.padding(vertical = MaterialTheme.mioSpacing.xxs),
        verticalArrangement = Arrangement.spacedBy(itemSpacing),
    ) {
        val seenItemKeys = if (block.items.size > 1) HashMap<String, Int>(block.items.size) else null
        block.items.forEachIndexed { idx, item ->
            val rawItemKey = item.blockId.ifEmpty { item.blocks.firstOrNull()?.blockId ?: "li#$idx" }
            val itemKey = if (seenItemKeys == null) {
                rawItemKey
            } else {
                val count = (seenItemKeys[rawItemKey] ?: 0) + 1
                seenItemKeys[rawItemKey] = count
                if (count == 1) rawItemKey else "$rawItemKey#$count"
            }
            androidx.compose.runtime.key(itemKey) {
                val bullet = if (block.ordered) "${item.ordinal ?: (block.startNumber + idx)}. " else "• "
                val nestedLists = if (level >= MaxListIndentDepth) item.blocks.filterIsInstance<DocumentBlock.ListBlock>() else emptyList()
                val rowBlocks = if (nestedLists.isEmpty()) item.blocks else item.blocks.filterNot { it is DocumentBlock.ListBlock }
                val bodyFonts = LocalBodyFonts.current
                Row(modifier = Modifier.padding(vertical = MarkdownListRowPadV)) {
                    Text(
                        text = bodyFonts.rememberText(bullet),
                        color = rememberMarkdownContentColors().listBullet,
                        style = bodyFonts.applyToStyle(LocalTextStyle.current),
                        modifier = Modifier.padding(end = ListBulletEndGap),
                    )
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(itemSpacing)) {
                        ForEachKeyedBlock(rowBlocks) { child ->
                            if (child is DocumentBlock.ListBlock) {
                                MarkdownListBlock(child, level = level + 1, hazeState = hazeState, htmlEnabled = htmlEnabled)
                            } else {
                                MarkdownDocumentBlock(child, hazeState, htmlEnabled)
                            }
                        }
                    }
                }
                ForEachKeyedBlock(nestedLists) { child ->
                    MarkdownListBlock(child as DocumentBlock.ListBlock, level = level + 1, hazeState = hazeState, htmlEnabled = htmlEnabled)
                }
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
    val contentColors = rememberMarkdownContentColors()
    ProvideTextStyle(LocalTextStyle.current.copy(fontStyle = FontStyle.Italic, color = contentColors.quoteText)) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .drawWithContent {
                    drawRect(
                        color = contentColors.quoteBar,
                        size = Size(BlockQuoteBarWidth.toPx(), size.height),
                    )
                    drawContent()
                }
                .padding(start = BlockQuoteContentInset),
            verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.m),
        ) {
            ForEachKeyedBlock(block.children) { child ->
                MarkdownDocumentBlock(child, hazeState, htmlEnabled)
            }
        }
    }
}

// 嵌套容器子块统一键控循环：同级按 blockId 锚定身份，并在异常重复时自动追加序号后缀防 Compose 重复键崩溃。
@Composable
internal fun ForEachKeyedBlock(
    blocks: List<DocumentBlock>,
    content: @Composable (DocumentBlock) -> Unit,
) {
    if (blocks.size <= 1) {
        blocks.forEach { child ->
            androidx.compose.runtime.key(child.blockId) { content(child) }
        }
        return
    }
    val seen = HashMap<String, Int>(blocks.size)
    blocks.forEach { child ->
        val base = child.blockId
        val count = (seen[base] ?: 0) + 1
        seen[base] = count
        val uniqueKey = if (count == 1) base else "$base#$count"
        androidx.compose.runtime.key(uniqueKey) { content(child) }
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
