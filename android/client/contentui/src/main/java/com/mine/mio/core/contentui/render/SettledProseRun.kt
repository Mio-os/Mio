package com.mine.mio.core.contentui.render

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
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
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.mine.mio.core.contentui.document.InlineNode
import com.mine.mio.core.contentui.selection.isInlineSelectionActive
import com.mine.mio.core.designsystem.theme.CustomTextFonts
import com.mine.mio.core.designsystem.theme.JetBrainsMono
import com.mine.mio.core.designsystem.theme.mioSpacing
import com.mine.mio.core.designsystem.theme.style.MioStyleSpacing
import com.mine.mio.core.designsystem.theme.style.mioCodeFontFamily
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.renderengine.latex.LatexInlineMeasurer
import com.mine.mio.core.renderengine.latex.LocalLatexMeasurer
import com.mine.mio.core.renderengine.latex.rememberLatexInlineMeasurer
import kotlin.math.roundToInt

private val ProseQuoteBarWidth = ProseQuoteBarWidthDp.dp
private val ProseListBulletEndGap = ProseListBulletEndGapDp.dp
private val ProseDividerThickness = 0.5.dp

@Composable
fun canBatchSettledMarkdown(): Boolean =
    !isInlineSelectionActive() &&
        LocalContentViewport.current != null &&
        LocalTextWorkObserver.current == null

internal sealed interface PreparedProseEntry {
    val gapBeforeDp: Float
    val extraTopPadDp: Float
    val extraBottomPadDp: Float
    val quoteBarLevelsDp: FloatArray
    val quoteBarIds: IntArray
    val quoteBarListDepths: IntArray
    val contentStartDp: Float
    val ancestorBullets: List<AnnotatedString>
    val normalBulletStyle: TextStyle
    val quoteBulletStyle: TextStyle
    val fullWidthBlock: Boolean

    class Text(
        val text: AnnotatedString,
        val style: TextStyle,
        val color: Color,
        val bullet: AnnotatedString? = null,
        val bulletStyle: TextStyle = style,
        val bulletColor: Color = color,
        val verticalPaddingDp: Float = 0f,
        override val gapBeforeDp: Float = 0f,
        override val extraTopPadDp: Float = 0f,
        override val extraBottomPadDp: Float = 0f,
        override val quoteBarLevelsDp: FloatArray,
        override val quoteBarIds: IntArray,
        override val quoteBarListDepths: IntArray = EmptyIntArray,
        override val contentStartDp: Float = 0f,
        override val ancestorBullets: List<AnnotatedString> = emptyList(),
        override val normalBulletStyle: TextStyle = bulletStyle,
        override val quoteBulletStyle: TextStyle = bulletStyle,
        override val fullWidthBlock: Boolean = false,
    ) : PreparedProseEntry

    class Divider(
        override val gapBeforeDp: Float = 0f,
        override val extraTopPadDp: Float = 0f,
        override val extraBottomPadDp: Float = 0f,
        override val quoteBarLevelsDp: FloatArray,
        override val quoteBarIds: IntArray,
        override val quoteBarListDepths: IntArray = EmptyIntArray,
        override val contentStartDp: Float = 0f,
        override val ancestorBullets: List<AnnotatedString> = emptyList(),
        override val normalBulletStyle: TextStyle = TextStyle.Default,
        override val quoteBulletStyle: TextStyle = normalBulletStyle,
    ) : PreparedProseEntry {
        override val fullWidthBlock: Boolean get() = true
    }
}

internal data class PreparedProseRun(
    val entries: List<PreparedProseEntry>,
    val semanticsText: AnnotatedString,
    val hasLinks: Boolean,
)

@Composable
fun SettledProseRunContent(
    segment: MarkdownRenderSegment.ProseRun,
    blockGap: Dp,
    htmlEnabled: Boolean,
    modifier: Modifier = Modifier,
) {
    val entries = remember(segment, htmlEnabled) {
        if (segment.entries.isNotEmpty()) segment.entries else flattenProseBlocks(segment.blocks, htmlEnabled)
    }
    if (entries.isEmpty()) return
    SettledProseEntriesLayout(
        entries = entries,
        blockGap = blockGap,
        htmlEnabled = htmlEnabled,
        modifier = modifier,
    )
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
        val entries = remember(blocks, htmlEnabled) { flattenProseBlocks(blocks, htmlEnabled) }
        if (entries.isEmpty()) return
        SettledProseEntriesLayout(
            entries = entries,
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
                val entries = remember(chunk, htmlEnabled) { flattenProseBlocks(chunk, htmlEnabled) }
                if (entries.isNotEmpty()) {
                    SettledProseEntriesLayout(
                        entries = entries,
                        blockGap = blockGap,
                        htmlEnabled = htmlEnabled,
                        modifier = Modifier,
                    )
                }
            }
        }
    }
}

private class ActiveQuoteBar(
    val xPx: Float,
    val topY: Float,
    var bottomY: Float,
)

@Composable
private fun SettledProseEntriesLayout(
    entries: List<FlattenedProseEntry>,
    blockGap: Dp,
    htmlEnabled: Boolean,
    modifier: Modifier,
) {
    val colorScheme = MaterialTheme.styleColors.colorScheme
    val typography = MaterialTheme.typography
    val spacing = MaterialTheme.mioSpacing
    val baseStyle = LocalTextStyle.current
    val contentColor = LocalContentColor.current
    val resolvedColor = baseStyle.color.takeOrElse { contentColor }
    val contentColors = rememberMarkdownContentColors()
    val bodyFonts = LocalBodyFonts.current
    val codeFontFamily = MaterialTheme.mioCodeFontFamily
    val latexMeasurer = LocalLatexMeasurer.current ?: rememberLatexInlineMeasurer()
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val fontResolver = LocalFontFamilyResolver.current
    val viewport = LocalContentViewport.current
    val cullObserver = LocalProseCullObserver.current
    val opsObserver = LocalProseOpsObserver.current
    val uriHandler = LocalUriHandler.current

    val prepared = remember(
        entries, colorScheme, typography, spacing, baseStyle, resolvedColor, contentColors, bodyFonts, codeFontFamily, htmlEnabled, latexMeasurer,
    ) {
        buildPreparedProseRun(
            entries = entries,
            colorScheme = colorScheme,
            typography = typography,
            baseStyle = baseStyle,
            resolvedColor = resolvedColor,
            linkColor = contentColors.listBullet,
            bodyFonts = bodyFonts,
            htmlEnabled = htmlEnabled,
            latexMeasurer = latexMeasurer,
            contentColors = contentColors,
            mioSpacing = spacing,
            codeFontFamily = codeFontFamily,
        )
    }
    val linkActions = remember(prepared.semanticsText, uriHandler) {
        if (prepared.hasLinks) {
            buildProseLinkAccessibilityActions(prepared.semanticsText, uriHandler::openUri)
        } else {
            emptyList()
        }
    }

    val holder = remember { ProseRunLayoutHolder() }
    val dividerColor = contentColors.divider
    val quoteBarColor = contentColors.quoteBar

    Layout(
        modifier = modifier
            .proseRunLinkTap(holder, prepared.hasLinks, uriHandler::openUri)
            .semantics {
                this.text = prepared.semanticsText
                if (linkActions.isNotEmpty()) {
                    this.customActions = linkActions
                }
                this[ProseRunGlyphBoundsLookupKey] = { query -> findProseOpGlyphBounds(holder.ops, query) }
            }
            .then(SettledProseDrawElement(holder, viewport, cullObserver)),
    ) { _, constraints ->
        val outerGapPx = blockGap.roundToPx()
        val maxW = if (constraints.hasBoundedWidth) constraints.maxWidth else Constraints.Infinity
        val isRtl = layoutDirection == LayoutDirection.Rtl
        val bulletGapPx = ProseListBulletEndGap.roundToPx()
        val barWidthPx = ProseQuoteBarWidth.toPx()
        val ops = ArrayList<ProseDrawOp>(prepared.entries.size * 2 + 4)
        val activeBars = HashMap<Int, ActiveQuoteBar>(4)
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

        fun flushClosedBars(currentBarIds: IntArray) {
            if (activeBars.isEmpty()) return
            val it = activeBars.entries.iterator()
            while (it.hasNext()) {
                val (barId, bar) = it.next()
                var stillOpen = false
                for (id in currentBarIds) {
                    if (id == barId) {
                        stillOpen = true
                        break
                    }
                }
                if (!stillOpen) {
                    val h = bar.bottomY - bar.topY
                    if (h > 0f) ops.add(ProseDrawOp.Bar(quoteBarColor, bar.topY, barWidthPx, h, bar.xPx))
                    it.remove()
                }
            }
        }

        for (i in prepared.entries.indices) {
            val entry = prepared.entries[i]
            if (i > 0) {
                if (entry.gapBeforeDp == UseOuterBlockGapDp) {
                    flushClosedBars(EmptyIntArray)
                    y += outerGapPx
                } else {
                    y += entry.gapBeforeDp.dp.roundToPx()
                }
            }
            val topPadPx = entry.extraTopPadDp.dp.roundToPx()
            val bottomPadPx = entry.extraBottomPadDp.dp.roundToPx()
            y += topPadPx
            val entryTopY = y.toFloat()
            val firstQuoteListDepth = entry.quoteBarListDepths.firstOrNull() ?: Int.MAX_VALUE
            val ancestorPrefixPx = if (entry.ancestorBullets.isEmpty()) {
                null
            } else {
                IntArray(entry.ancestorBullets.size + 1).also { prefix ->
                    var acc = 0
                    for (aIdx in entry.ancestorBullets.indices) {
                        val bStyle = if (aIdx >= firstQuoteListDepth) entry.quoteBulletStyle else entry.normalBulletStyle
                        acc += measureText(entry.ancestorBullets[aIdx], bStyle, maxW).size.width + bulletGapPx
                        prefix[aIdx + 1] = acc
                    }
                }
            }
            val ancestorIndentPx = ancestorPrefixPx?.last() ?: 0
            val startPx = entry.contentStartDp.dp.roundToPx() + ancestorIndentPx

            when (entry) {
                is PreparedProseEntry.Divider -> {
                    val strokePx = ProseDividerThickness.toPx().coerceAtLeast(1f)
                    ops.add(ProseDrawOp.Line(dividerColor, y + strokePx / 2f, strokePx))
                    if (maxW != Constraints.Infinity) maxUsedW = maxW
                    y += strokePx.roundToInt().coerceAtLeast(1)
                }
                is PreparedProseEntry.Text -> {
                    val vPad = entry.verticalPaddingDp.dp.roundToPx()
                    y += vPad
                    val bullet = entry.bullet
                    if (bullet != null) {
                        val bulletLayout = measureText(bullet, entry.bulletStyle, maxW)
                        val bulletW = bulletLayout.size.width
                        val textInsetPx = startPx + bulletW + bulletGapPx
                        val availW = if (maxW == Constraints.Infinity) maxW else (maxW - textInsetPx).coerceAtLeast(1)
                        val itemLayout = measureText(entry.text, entry.style, availW)
                        val bulletX = if (isRtl && maxW != Constraints.Infinity) {
                            (maxW - startPx - bulletW).coerceAtLeast(0).toFloat()
                        } else {
                            startPx.toFloat()
                        }
                        val textX = if (isRtl && maxW != Constraints.Infinity) {
                            (maxW - textInsetPx - itemLayout.size.width).coerceAtLeast(0).toFloat()
                        } else {
                            textInsetPx.toFloat()
                        }
                        ops.add(ProseDrawOp.Text(bulletLayout, entry.bulletColor, bulletX, y.toFloat()))
                        ops.add(ProseDrawOp.Text(itemLayout, entry.color, textX, y.toFloat()))
                        if (firstBase == Int.MIN_VALUE) firstBase = y + itemLayout.firstBaseline.roundToInt()
                        lastBase = y + itemLayout.lastBaseline.roundToInt()
                        val usedRight = textInsetPx + itemLayout.size.width
                        if (usedRight > maxUsedW) maxUsedW = usedRight
                        y += maxOf(bulletLayout.size.height, itemLayout.size.height) + vPad
                    } else {
                        val availW = if (maxW == Constraints.Infinity) maxW else (maxW - startPx).coerceAtLeast(1)
                        val laid = measureText(entry.text, entry.style, availW)
                        val textX = if (isRtl && maxW != Constraints.Infinity) {
                            (maxW - startPx - laid.size.width).coerceAtLeast(0).toFloat()
                        } else {
                            startPx.toFloat()
                        }
                        ops.add(ProseDrawOp.Text(laid, entry.color, textX, y.toFloat()))
                        if (firstBase == Int.MIN_VALUE) firstBase = y + laid.firstBaseline.roundToInt()
                        lastBase = y + laid.lastBaseline.roundToInt()
                        val usedRight = startPx + laid.size.width
                        if (usedRight > maxUsedW) maxUsedW = usedRight
                        y += laid.size.height + vPad
                    }
                    if (entry.fullWidthBlock && maxW != Constraints.Infinity) maxUsedW = maxW
                }
            }

            val entryBottomY = y.toFloat()
            y += bottomPadPx

            flushClosedBars(entry.quoteBarIds)
            for (bIdx in entry.quoteBarIds.indices) {
                val barId = entry.quoteBarIds[bIdx]
                val barDp = entry.quoteBarLevelsDp[bIdx]
                val existing = activeBars[barId]
                if (existing != null) {
                    existing.bottomY = entryBottomY
                } else {
                    val barListDepth = entry.quoteBarListDepths.getOrNull(bIdx) ?: entry.ancestorBullets.size
                    val barAncestorPx = ancestorPrefixPx?.get(barListDepth.coerceIn(0, ancestorPrefixPx.lastIndex)) ?: 0
                    val barPx = barDp.dp.toPx() + barAncestorPx
                    val xPx = if (isRtl && maxW != Constraints.Infinity) {
                        (maxW - barPx - barWidthPx).coerceAtLeast(0f)
                    } else {
                        barPx
                    }
                    activeBars[barId] = ActiveQuoteBar(xPx = xPx, topY = entryTopY, bottomY = entryBottomY)
                }
            }
        }
        flushClosedBars(EmptyIntArray)

        if (isRtl && maxW != Constraints.Infinity) {
            maxUsedW = maxW
        }
        val finalW = maxUsedW.coerceIn(constraints.minWidth, constraints.maxWidth)
        val finalH = y.coerceIn(constraints.minHeight, constraints.maxHeight)
        if (!isLookingAhead) {
            holder.updateOps(ops, finalH.toFloat())
            opsObserver?.invoke(ops, finalW)
        }
        val alignLines: Map<AlignmentLine, Int> = if (firstBase != Int.MIN_VALUE) {
            mapOf(FirstBaseline to firstBase, LastBaseline to lastBase)
        } else emptyMap()
        layout(width = finalW, height = finalH, alignmentLines = alignLines) {}
    }
}

internal fun buildPreparedProseRun(
    entries: List<FlattenedProseEntry>,
    colorScheme: ColorScheme,
    typography: Typography,
    baseStyle: TextStyle,
    resolvedColor: Color,
    linkColor: Color,
    bodyFonts: CustomTextFonts,
    htmlEnabled: Boolean,
    latexMeasurer: LatexInlineMeasurer?,
    buildSemantics: Boolean = true,
    contentColors: MarkdownContentColors = defaultMarkdownContentColors(colorScheme, linkColor),
    mioSpacing: MioStyleSpacing? = null,
    codeFontFamily: FontFamily = JetBrainsMono,
): PreparedProseRun {
    val preparedEntries = ArrayList<PreparedProseEntry>(entries.size)
    val bodyBaseStyle = bodyFonts.applyToStyle(baseStyle)
    val quoteColor = contentColors.quoteText
    val quoteBaseStyle = bodyBaseStyle.copy(fontStyle = FontStyle.Italic, color = quoteColor)
    var anyLinks = false

    val semantics = buildAnnotatedString {
        var hasText = false

        fun appendSemantics(prefix: String?, text: AnnotatedString) {
            if (!buildSemantics) return
            if (text.isEmpty() && prefix.isNullOrEmpty()) return
            if (hasText) append('\n')
            if (!prefix.isNullOrEmpty()) append(prefix)
            // Preserve LinkAnnotation and SpanStyle spans in SemanticsProperties.Text (never strip via text.text!).
            append(text)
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
            val env = ParagraphEnvironment(
                colorScheme, style, color, latexMeasurer, bodyFonts, htmlEnabled, contentColors, codeFontFamily,
            )
            val sig = signatures?.get(nodes)
            val key = if (sig != null) env.key(nodes, sig) else env.key(nodes)
            val rendered = RichInlineCache.get(key) ?: env.build(nodes).also { RichInlineCache.put(key, it) }
            return bodyFonts.applyTo(rendered.text, cacheable = true)
        }

        for (entry in entries) {
            if (entry.hasLinks) anyLinks = true
            val inQuote = entry.quoteDepth > 0
            val textColor = if (inQuote) quoteColor else resolvedColor
            val effectiveBase = if (inQuote) quoteBaseStyle else bodyBaseStyle
            val ancestorAnnotated = if (entry.ancestorBullets.isEmpty()) {
                emptyList()
            } else {
                entry.ancestorBullets.map { bodyFonts.applyTo(AnnotatedString(it), cacheable = true) }
            }

            when (entry) {
                is FlattenedProseEntry.Divider -> {
                    preparedEntries.add(
                        PreparedProseEntry.Divider(
                            gapBeforeDp = entry.gapBeforeDp,
                            extraTopPadDp = entry.extraTopPadDp,
                            extraBottomPadDp = entry.extraBottomPadDp,
                            quoteBarLevelsDp = entry.quoteBarLevelsDp,
                            quoteBarIds = entry.quoteBarIds,
                            quoteBarListDepths = entry.quoteBarListDepths,
                            contentStartDp = entry.contentStartDp,
                            ancestorBullets = ancestorAnnotated,
                            normalBulletStyle = baseStyle,
                            quoteBulletStyle = quoteBaseStyle,
                        ),
                    )
                }
                is FlattenedProseEntry.Text -> {
                    val styled = resolveInline(entry.inlines, effectiveBase, textColor, entry.inlineSignatures)
                    val bulletAnnotated = entry.bullet?.let { bodyFonts.applyTo(AnnotatedString(it), cacheable = true) }
                    preparedEntries.add(
                        PreparedProseEntry.Text(
                            text = styled,
                            style = effectiveBase,
                            color = textColor,
                            bullet = bulletAnnotated,
                            bulletStyle = effectiveBase,
                            bulletColor = linkColor,
                            gapBeforeDp = entry.gapBeforeDp,
                            extraTopPadDp = entry.extraTopPadDp,
                            extraBottomPadDp = entry.extraBottomPadDp,
                            quoteBarLevelsDp = entry.quoteBarLevelsDp,
                            quoteBarIds = entry.quoteBarIds,
                            quoteBarListDepths = entry.quoteBarListDepths,
                            contentStartDp = entry.contentStartDp,
                            ancestorBullets = ancestorAnnotated,
                            normalBulletStyle = baseStyle,
                            quoteBulletStyle = quoteBaseStyle,
                            fullWidthBlock = entry.fullWidthBlock,
                        ),
                    )
                    appendSemantics(entry.bullet, styled)
                }
                is FlattenedProseEntry.Heading -> {
                    val rawHeading = baseStyle.merge(
                        when (entry.level) {
                            1 -> typography.headlineSmall
                            2 -> typography.titleLarge
                            3 -> typography.titleMedium
                            4 -> typography.titleSmall
                            else -> typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold)
                        },
                    )
                    val headingStyle = bodyFonts.applyToHeadingStyle(
                        if (inQuote) rawHeading.copy(fontStyle = FontStyle.Italic, color = quoteColor) else rawHeading,
                    )
                    val vPadDp = when (entry.level) {
                        1 -> mioSpacing?.m?.value ?: 12f
                        2 -> mioSpacing?.compact?.value ?: 10f
                        3 -> mioSpacing?.s?.value ?: 8f
                        else -> mioSpacing?.sm?.value ?: 6f
                    }
                    val styled = resolveInline(entry.inlines, headingStyle, textColor, entry.inlineSignatures)
                    val bulletAnnotated = entry.bullet?.let { bodyFonts.applyTo(AnnotatedString(it), cacheable = true) }
                    preparedEntries.add(
                        PreparedProseEntry.Text(
                            text = styled,
                            style = headingStyle,
                            color = textColor,
                            bullet = bulletAnnotated,
                            bulletStyle = effectiveBase,
                            bulletColor = linkColor,
                            verticalPaddingDp = vPadDp,
                            gapBeforeDp = entry.gapBeforeDp,
                            extraTopPadDp = entry.extraTopPadDp,
                            extraBottomPadDp = entry.extraBottomPadDp,
                            quoteBarLevelsDp = entry.quoteBarLevelsDp,
                            quoteBarIds = entry.quoteBarIds,
                            quoteBarListDepths = entry.quoteBarListDepths,
                            contentStartDp = entry.contentStartDp,
                            ancestorBullets = ancestorAnnotated,
                            normalBulletStyle = baseStyle,
                            quoteBulletStyle = quoteBaseStyle,
                            fullWidthBlock = entry.fullWidthBlock,
                        ),
                    )
                    appendSemantics(entry.bullet, styled)
                }
            }
        }
    }
    val resolvedLinks = anyLinks || (buildSemantics && semantics.hasLinkAnnotations(0, semantics.length))
    return PreparedProseRun(entries = preparedEntries, semanticsText = semantics, hasLinks = resolvedLinks)
}
