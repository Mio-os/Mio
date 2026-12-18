package com.mine.mio.core.contentui.render

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.layout.AlignmentLine
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.LastBaseline
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mine.mio.core.contentui.document.DocumentBlock
import com.mine.mio.core.contentui.document.InlineNode
import com.mine.mio.core.contentui.selection.isInlineSelectionActive
import com.mine.mio.core.designsystem.theme.CustomTextFonts
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.renderengine.latex.LatexInlineMeasurer
import com.mine.mio.core.renderengine.latex.LocalLatexMeasurer
import com.mine.mio.core.renderengine.latex.rememberLatexInlineMeasurer
import kotlin.math.roundToInt

private val ProseQuoteBarWidth = 3.dp
private val ProseQuoteContentInset = 12.dp
private val ProseQuoteChildGap = 12.dp
private val ProseListVerticalPad = 2.dp
private val ProseListItemVerticalPad = 1.dp
private val ProseListBulletEndGap = 4.dp
private val ProseDividerThickness = 0.5.dp

@Composable
fun canBatchSettledMarkdown(): Boolean =
    !isInlineSelectionActive() &&
        LocalContentViewport.current != null &&
        LocalTextWorkObserver.current == null

private sealed interface PreparedProseEntry {
    data class Text(
        val text: AnnotatedString,
        val style: TextStyle,
        val color: Color,
        val verticalPadding: Dp = 0.dp,
    ) : PreparedProseEntry

    data object Divider : PreparedProseEntry

    data class Quote(
        val children: List<AnnotatedString>,
        val style: TextStyle,
        val textColor: Color,
        val barColor: Color,
    ) : PreparedProseEntry

    data class FlatList(
        val tight: Boolean,
        val bullets: List<AnnotatedString>,
        val items: List<AnnotatedString>,
        val style: TextStyle,
        val textColor: Color,
        val bulletColor: Color,
    ) : PreparedProseEntry
}

@Composable
fun SettledProseRunContent(
    blocks: List<StableMarkdownBlock>,
    blockGap: Dp,
    htmlEnabled: Boolean,
    modifier: Modifier = Modifier,
    chunkSize: Int = SettledProseChunkSize,
) {
    if (blocks.isEmpty()) return
    if (blocks.size <= chunkSize) {
        SettledProseChunkLayout(
            blocks = blocks,
            blockGap = blockGap,
            htmlEnabled = htmlEnabled,
            modifier = modifier,
        )
        return
    }
    val chunks = remember(blocks, chunkSize) { chunkSettledProseBlocks(blocks, chunkSize) }
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(blockGap),
    ) {
        for (chunk in chunks) {
            key(chunk.first().stableKey, chunk.size) {
                SettledProseChunkLayout(
                    blocks = chunk,
                    blockGap = blockGap,
                    htmlEnabled = htmlEnabled,
                    modifier = Modifier,
                )
            }
        }
    }
}

@Composable
private fun SettledProseChunkLayout(
    blocks: List<StableMarkdownBlock>,
    blockGap: Dp,
    htmlEnabled: Boolean,
    modifier: Modifier,
) {
    val colorScheme = MaterialTheme.colorScheme
    val typography = MaterialTheme.typography
    val baseStyle = LocalTextStyle.current
    val contentColor = LocalContentColor.current
    val resolvedColor = baseStyle.color.takeOrElse { contentColor }
    val linkColor = MaterialTheme.textColors.link
    val bodyFonts = LocalBodyFonts.current
    val latexMeasurer = LocalLatexMeasurer.current ?: rememberLatexInlineMeasurer()
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val fontResolver = LocalFontFamilyResolver.current
    val viewport = LocalContentViewport.current
    val cullObserver = LocalProseCullObserver.current

    val prepared = remember(
        blocks, colorScheme, typography, baseStyle, resolvedColor, linkColor, bodyFonts, htmlEnabled, latexMeasurer,
    ) {
        buildPreparedProseRun(
            blocks = blocks,
            colorScheme = colorScheme,
            typography = typography,
            baseStyle = baseStyle,
            resolvedColor = resolvedColor,
            linkColor = linkColor,
            bodyFonts = bodyFonts,
            htmlEnabled = htmlEnabled,
            latexMeasurer = latexMeasurer,
        )
    }

    val holder = remember { ProseRunLayoutHolder() }
    val dividerColor = colorScheme.primary.copy(alpha = 0.4f)
    Layout(
        modifier = modifier
            .semantics {
                this.text = prepared.semanticsText
                this[ProseRunGlyphBoundsLookupKey] = { query -> findProseOpGlyphBounds(holder.ops, query) }
            }
            .then(SettledProseDrawElement(holder, viewport, cullObserver)),
    ) { _, constraints ->
        val gapPx = blockGap.roundToPx()
        val maxW = if (constraints.hasBoundedWidth) constraints.maxWidth else Constraints.Infinity
        val ops = ArrayList<ProseDrawOp>(prepared.entries.size * 2)
        var y = 0
        var maxUsedW = 0
        var firstBase = Int.MIN_VALUE
        var lastBase = Int.MIN_VALUE

        fun measureText(text: AnnotatedString, style: TextStyle, availW: Int): TextLayoutResult =
            ParagraphLayoutCache.getOrMeasure(
                text = text,
                style = style,
                textAlign = null,
                constraints = Constraints(minWidth = 0, maxWidth = availW.coerceAtLeast(1)),
                density = density,
                layoutDirection = layoutDirection,
                fontFamilyResolver = fontResolver,
            )

        for (i in prepared.entries.indices) {
            if (i > 0) y += gapPx
            when (val entry = prepared.entries[i]) {
                is PreparedProseEntry.Text -> {
                    val vPad = entry.verticalPadding.roundToPx()
                    y += vPad
                    val laid = measureText(entry.text, entry.style, maxW)
                    ops.add(ProseDrawOp.Text(laid, entry.color, 0f, y.toFloat()))
                    if (firstBase == Int.MIN_VALUE) firstBase = y + laid.firstBaseline.roundToInt()
                    lastBase = y + laid.lastBaseline.roundToInt()
                    if (laid.size.width > maxUsedW) maxUsedW = laid.size.width
                    y += laid.size.height + vPad
                }
                PreparedProseEntry.Divider -> {
                    val strokePx = ProseDividerThickness.toPx().coerceAtLeast(1f)
                    ops.add(ProseDrawOp.Line(dividerColor, y + strokePx / 2f, strokePx))
                    // Match HorizontalDivider's fillMaxWidth() so bubbles never snap narrow on settle.
                    if (maxW != Constraints.Infinity) maxUsedW = maxW
                    y += strokePx.roundToInt().coerceAtLeast(1)
                }
                is PreparedProseEntry.Quote -> {
                    val barW = ProseQuoteBarWidth.toPx()
                    val insetPx = ProseQuoteContentInset.roundToPx()
                    val childGapPx = ProseQuoteChildGap.roundToPx()
                    val availW = if (maxW == Constraints.Infinity) maxW else (maxW - insetPx).coerceAtLeast(1)
                    val quoteStartY = y
                    for (cIdx in entry.children.indices) {
                        if (cIdx > 0) y += childGapPx
                        val laid = measureText(entry.children[cIdx], entry.style, availW)
                        ops.add(ProseDrawOp.Text(laid, entry.textColor, insetPx.toFloat(), y.toFloat()))
                        if (firstBase == Int.MIN_VALUE) firstBase = y + laid.firstBaseline.roundToInt()
                        lastBase = y + laid.lastBaseline.roundToInt()
                        val right = insetPx + laid.size.width
                        if (right > maxUsedW) maxUsedW = right
                        y += laid.size.height
                    }
                    // Match MarkdownBlockquoteBlock's Column(Modifier.fillMaxWidth()) width semantics.
                    if (maxW != Constraints.Infinity) maxUsedW = maxW
                    val quoteHeight = (y - quoteStartY).toFloat()
                    if (quoteHeight > 0f) {
                        ops.add(ProseDrawOp.Bar(entry.barColor, quoteStartY.toFloat(), barW, quoteHeight))
                    }
                }
                is PreparedProseEntry.FlatList -> {
                    val listPadPx = ProseListVerticalPad.roundToPx()
                    val itemVPadPx = ProseListItemVerticalPad.roundToPx()
                    val itemGapPx = if (entry.tight) 4.dp.roundToPx() else 12.dp.roundToPx()
                    val bulletGapPx = ProseListBulletEndGap.roundToPx()
                    y += listPadPx
                    for (itemIdx in entry.items.indices) {
                        if (itemIdx > 0) y += itemGapPx
                        y += itemVPadPx
                        val bulletLayout = measureText(entry.bullets[itemIdx], entry.style, maxW)
                        val contentX = bulletLayout.size.width + bulletGapPx
                        val availW = if (maxW == Constraints.Infinity) maxW else (maxW - contentX).coerceAtLeast(1)
                        val itemLayout = measureText(entry.items[itemIdx], entry.style, availW)
                        ops.add(ProseDrawOp.Text(bulletLayout, entry.bulletColor, 0f, y.toFloat()))
                        ops.add(ProseDrawOp.Text(itemLayout, entry.textColor, contentX.toFloat(), y.toFloat()))
                        if (firstBase == Int.MIN_VALUE) firstBase = y + itemLayout.firstBaseline.roundToInt()
                        lastBase = y + itemLayout.lastBaseline.roundToInt()
                        val right = contentX + itemLayout.size.width
                        if (right > maxUsedW) maxUsedW = right
                        y += maxOf(bulletLayout.size.height, itemLayout.size.height) + itemVPadPx
                    }
                    // Match MarkdownListBlock's Row + Column(Modifier.weight(1f)) full-width expansion.
                    if (maxW != Constraints.Infinity) maxUsedW = maxW
                    y += listPadPx
                }
            }
        }

        val finalW = maxUsedW.coerceIn(constraints.minWidth, constraints.maxWidth)
        val finalH = y.coerceIn(constraints.minHeight, constraints.maxHeight)
        if (!isLookingAhead) {
            holder.updateOps(ops, finalH.toFloat())
        }
        val alignLines: Map<AlignmentLine, Int> = if (firstBase != Int.MIN_VALUE) {
            mapOf(FirstBaseline to firstBase, LastBaseline to lastBase)
        } else emptyMap()
        layout(width = finalW, height = finalH, alignmentLines = alignLines) {}
    }
}

private data class PreparedProseRun(
    val entries: List<PreparedProseEntry>,
    val semanticsText: AnnotatedString,
)

private fun buildPreparedProseRun(
    blocks: List<StableMarkdownBlock>,
    colorScheme: ColorScheme,
    typography: androidx.compose.material3.Typography,
    baseStyle: TextStyle,
    resolvedColor: Color,
    linkColor: Color,
    bodyFonts: CustomTextFonts,
    htmlEnabled: Boolean,
    latexMeasurer: LatexInlineMeasurer,
): PreparedProseRun {
    val entries = ArrayList<PreparedProseEntry>(blocks.size)
    val semantics = buildAnnotatedString {
        var hasText = false
        fun appendSemantics(text: AnnotatedString) {
            if (text.isEmpty()) return
            if (hasText) append('\n')
            append(text.text)
            hasText = true
        }

        fun resolveInline(
            nodes: List<InlineNode>,
            style: TextStyle,
            color: Color,
            signatures: InlineSignatureIndex?,
        ): AnnotatedString {
            val single = nodes.singleOrNull() as? InlineNode.Text
            if (single != null) {
                return bodyFonts.applyTo(AnnotatedString(single.value), cacheable = true)
            }
            val env = ParagraphEnvironment(colorScheme, style, color, latexMeasurer, bodyFonts, htmlEnabled)
            val sig = signatures?.get(nodes)
            val key = if (sig != null) env.key(nodes, sig) else env.key(nodes)
            val rendered = RichInlineCache.get(key) ?: env.build(nodes).also { RichInlineCache.put(key, it) }
            return bodyFonts.applyTo(rendered.text, cacheable = true)
        }

        for (stable in blocks) {
            when (val block = stable.block) {
                is DocumentBlock.ThematicBreak -> entries.add(PreparedProseEntry.Divider)
                is DocumentBlock.Paragraph -> {
                    val styled = resolveInline(block.inlines, baseStyle, resolvedColor, stable.inlineSignatures)
                    entries.add(PreparedProseEntry.Text(styled, baseStyle, resolvedColor))
                    appendSemantics(styled)
                }
                is DocumentBlock.Heading -> {
                    val headingStyle = baseStyle.merge(
                        when (block.level) {
                            1 -> typography.headlineSmall
                            2 -> typography.titleLarge
                            3 -> typography.titleMedium
                            4 -> typography.titleSmall
                            else -> typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold)
                        },
                    )
                    val vPad = when (block.level) {
                        1 -> 12.dp; 2 -> 10.dp; 3 -> 8.dp; else -> 6.dp
                    }
                    val styled = resolveInline(block.inlines, headingStyle, resolvedColor, stable.inlineSignatures)
                    entries.add(PreparedProseEntry.Text(styled, headingStyle, resolvedColor, verticalPadding = vPad))
                    appendSemantics(styled)
                }
                is DocumentBlock.Blockquote -> {
                    val quoteColor = colorScheme.onSurfaceVariant
                    val quoteStyle = baseStyle.copy(fontStyle = FontStyle.Italic, color = quoteColor)
                    val quoteChildren = block.children.map { child ->
                        val p = child as DocumentBlock.Paragraph
                        resolveInline(p.inlines, quoteStyle, quoteColor, stable.inlineSignatures).also(::appendSemantics)
                    }
                    entries.add(
                        PreparedProseEntry.Quote(
                            children = quoteChildren,
                            style = quoteStyle,
                            textColor = quoteColor,
                            barColor = quoteColor.copy(alpha = 0.3f),
                        ),
                    )
                }
                is DocumentBlock.ListBlock -> {
                    val bullets = ArrayList<AnnotatedString>(block.items.size)
                    val items = ArrayList<AnnotatedString>(block.items.size)
                    block.items.forEachIndexed { idx, item ->
                        val bulletStr = if (block.ordered) "${item.ordinal ?: (block.startNumber + idx)}. " else "• "
                        val bulletText = bodyFonts.applyTo(AnnotatedString(bulletStr), cacheable = true)
                        val p = item.blocks[0] as DocumentBlock.Paragraph
                        val itemText = resolveInline(p.inlines, baseStyle, resolvedColor, stable.inlineSignatures)
                        bullets.add(bulletText)
                        items.add(itemText)
                        appendSemantics(AnnotatedString(bulletStr + itemText.text))
                    }
                    entries.add(
                        PreparedProseEntry.FlatList(
                            tight = block.tight,
                            bullets = bullets,
                            items = items,
                            style = baseStyle,
                            textColor = resolvedColor,
                            bulletColor = linkColor,
                        ),
                    )
                }
                else -> Unit
            }
        }
    }
    return PreparedProseRun(entries = entries, semanticsText = semantics)
}
