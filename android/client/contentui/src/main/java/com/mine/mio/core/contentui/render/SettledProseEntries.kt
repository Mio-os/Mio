package com.mine.mio.core.contentui.render

import androidx.compose.runtime.Immutable
import com.mine.mio.core.contentui.document.InlineNode

internal const val MaxListIndentDepth = 5
internal const val MaxQuoteIndentDepth = 5
internal const val MaxProseRunBlocks = SettledProseChunkSize
internal const val MaxProseRunLeafEntries = 24
internal const val MaxProseRunChars = 1_600

internal const val UseOuterBlockGapDp = -1f
internal const val ProseQuoteBarWidthDp = 3f
internal const val ProseQuoteContentInsetDp = 12f
internal const val ProseListIndentStepDp = 16f
internal const val ProseListVerticalPadDp = 2f
internal const val ProseListItemVerticalPadDp = 1f
internal const val ProseListBulletEndGapDp = 4f
internal const val ProseBlockGapDp = 12f
internal const val ProseTightListGapDp = 4f

internal val EmptyFloatArray = FloatArray(0)
internal val EmptyIntArray = IntArray(0)

/**
 * Atomic flattened leaf rendered by [SettledProseRunContent] inside a single Compose [Layout] node.
 * Captures arbitrary nested list/blockquote indentation (clamped at [MaxListIndentDepth] /
 * [MaxQuoteIndentDepth]), per-container [quoteBarIds] so distinct blockquotes never fuse bars,
 * and inline clickable link presence.
 */
@Immutable
internal sealed interface FlattenedProseEntry {
    val charCount: Int
    val gapBeforeDp: Float
    val extraTopPadDp: Float
    val extraBottomPadDp: Float
    val quoteDepth: Int
    val listDepth: Int
    val quoteBarLevelsDp: FloatArray
    val quoteBarIds: IntArray
    val quoteBarListDepths: IntArray
    val contentStartDp: Float
    val ancestorBullets: List<String>
    val hasLinks: Boolean
    val inlineSignatures: InlineSignatureIndex?
    val fullWidthBlock: Boolean
    val sourceBlockIndex: Int

    class Text(
        val inlines: List<InlineNode>,
        val bullet: String? = null,
        override val charCount: Int,
        override val gapBeforeDp: Float,
        override val extraTopPadDp: Float = 0f,
        override val extraBottomPadDp: Float = 0f,
        override val quoteDepth: Int = 0,
        override val listDepth: Int = 0,
        override val quoteBarLevelsDp: FloatArray = EmptyFloatArray,
        override val quoteBarIds: IntArray = EmptyIntArray,
        override val quoteBarListDepths: IntArray = EmptyIntArray,
        override val contentStartDp: Float = 0f,
        override val ancestorBullets: List<String> = emptyList(),
        override val hasLinks: Boolean = false,
        override val inlineSignatures: InlineSignatureIndex? = null,
        override val fullWidthBlock: Boolean = false,
        override val sourceBlockIndex: Int = 0,
    ) : FlattenedProseEntry {
        override fun equals(other: Any?): Boolean = this === other || (
            other is Text &&
                charCount == other.charCount &&
                gapBeforeDp == other.gapBeforeDp &&
                extraTopPadDp == other.extraTopPadDp &&
                extraBottomPadDp == other.extraBottomPadDp &&
                quoteDepth == other.quoteDepth &&
                listDepth == other.listDepth &&
                contentStartDp == other.contentStartDp &&
                ancestorBullets == other.ancestorBullets &&
                hasLinks == other.hasLinks &&
                fullWidthBlock == other.fullWidthBlock &&
                sourceBlockIndex == other.sourceBlockIndex &&
                bullet == other.bullet &&
                inlines == other.inlines &&
                quoteBarLevelsDp.contentEquals(other.quoteBarLevelsDp) &&
                quoteBarIds.contentEquals(other.quoteBarIds) &&
                quoteBarListDepths.contentEquals(other.quoteBarListDepths)
            )

        override fun hashCode(): Int {
            var h = inlines.hashCode()
            h = 31 * h + (bullet?.hashCode() ?: 0)
            h = 31 * h + charCount
            h = 31 * h + gapBeforeDp.toRawBits()
            h = 31 * h + quoteDepth
            h = 31 * h + listDepth
            h = 31 * h + quoteBarLevelsDp.contentHashCode()
            h = 31 * h + quoteBarIds.contentHashCode()
            h = 31 * h + quoteBarListDepths.contentHashCode()
            h = 31 * h + contentStartDp.toRawBits()
            h = 31 * h + ancestorBullets.hashCode()
            h = 31 * h + sourceBlockIndex
            return h
        }
    }

    class Heading(
        val level: Int,
        val inlines: List<InlineNode>,
        val bullet: String? = null,
        override val charCount: Int,
        override val gapBeforeDp: Float,
        override val extraTopPadDp: Float = 0f,
        override val extraBottomPadDp: Float = 0f,
        override val quoteDepth: Int = 0,
        override val listDepth: Int = 0,
        override val quoteBarLevelsDp: FloatArray = EmptyFloatArray,
        override val quoteBarIds: IntArray = EmptyIntArray,
        override val quoteBarListDepths: IntArray = EmptyIntArray,
        override val contentStartDp: Float = 0f,
        override val ancestorBullets: List<String> = emptyList(),
        override val hasLinks: Boolean = false,
        override val inlineSignatures: InlineSignatureIndex? = null,
        override val fullWidthBlock: Boolean = false,
        override val sourceBlockIndex: Int = 0,
    ) : FlattenedProseEntry {
        override fun equals(other: Any?): Boolean = this === other || (
            other is Heading &&
                level == other.level &&
                charCount == other.charCount &&
                gapBeforeDp == other.gapBeforeDp &&
                extraTopPadDp == other.extraTopPadDp &&
                extraBottomPadDp == other.extraBottomPadDp &&
                quoteDepth == other.quoteDepth &&
                listDepth == other.listDepth &&
                contentStartDp == other.contentStartDp &&
                ancestorBullets == other.ancestorBullets &&
                hasLinks == other.hasLinks &&
                fullWidthBlock == other.fullWidthBlock &&
                sourceBlockIndex == other.sourceBlockIndex &&
                bullet == other.bullet &&
                inlines == other.inlines &&
                quoteBarLevelsDp.contentEquals(other.quoteBarLevelsDp) &&
                quoteBarIds.contentEquals(other.quoteBarIds) &&
                quoteBarListDepths.contentEquals(other.quoteBarListDepths)
            )

        override fun hashCode(): Int {
            var h = level
            h = 31 * h + inlines.hashCode()
            h = 31 * h + (bullet?.hashCode() ?: 0)
            h = 31 * h + charCount
            h = 31 * h + gapBeforeDp.toRawBits()
            h = 31 * h + quoteBarLevelsDp.contentHashCode()
            h = 31 * h + quoteBarIds.contentHashCode()
            h = 31 * h + quoteBarListDepths.contentHashCode()
            h = 31 * h + ancestorBullets.hashCode()
            h = 31 * h + sourceBlockIndex
            return h
        }
    }

    class Divider(
        override val gapBeforeDp: Float,
        override val extraTopPadDp: Float = 0f,
        override val extraBottomPadDp: Float = 0f,
        override val quoteDepth: Int = 0,
        override val listDepth: Int = 0,
        override val quoteBarLevelsDp: FloatArray = EmptyFloatArray,
        override val quoteBarIds: IntArray = EmptyIntArray,
        override val quoteBarListDepths: IntArray = EmptyIntArray,
        override val contentStartDp: Float = 0f,
        override val ancestorBullets: List<String> = emptyList(),
        override val sourceBlockIndex: Int = 0,
    ) : FlattenedProseEntry {
        override val charCount: Int get() = 0
        override val hasLinks: Boolean get() = false
        override val inlineSignatures: InlineSignatureIndex? get() = null
        override val fullWidthBlock: Boolean get() = true

        override fun equals(other: Any?): Boolean = this === other || (
            other is Divider &&
                gapBeforeDp == other.gapBeforeDp &&
                extraTopPadDp == other.extraTopPadDp &&
                extraBottomPadDp == other.extraBottomPadDp &&
                quoteDepth == other.quoteDepth &&
                listDepth == other.listDepth &&
                contentStartDp == other.contentStartDp &&
                ancestorBullets == other.ancestorBullets &&
                sourceBlockIndex == other.sourceBlockIndex &&
                quoteBarLevelsDp.contentEquals(other.quoteBarLevelsDp) &&
                quoteBarIds.contentEquals(other.quoteBarIds) &&
                quoteBarListDepths.contentEquals(other.quoteBarListDepths)
            )

        override fun hashCode(): Int {
            var h = gapBeforeDp.toRawBits()
            h = 31 * h + quoteBarLevelsDp.contentHashCode()
            h = 31 * h + quoteBarIds.contentHashCode()
            h = 31 * h + quoteBarListDepths.contentHashCode()
            h = 31 * h + ancestorBullets.hashCode()
            h = 31 * h + sourceBlockIndex
            return h
        }
    }

    fun copySpacing(
        nextGapBeforeDp: Float = gapBeforeDp,
        nextExtraTopPadDp: Float = extraTopPadDp,
        nextExtraBottomPadDp: Float = extraBottomPadDp,
    ): FlattenedProseEntry = when (this) {
        is Text -> Text(
            inlines, bullet, charCount, nextGapBeforeDp, nextExtraTopPadDp, nextExtraBottomPadDp,
            quoteDepth, listDepth, quoteBarLevelsDp, quoteBarIds, quoteBarListDepths, contentStartDp, ancestorBullets,
            hasLinks, inlineSignatures, fullWidthBlock, sourceBlockIndex,
        )
        is Heading -> Heading(
            level, inlines, bullet, charCount, nextGapBeforeDp, nextExtraTopPadDp, nextExtraBottomPadDp,
            quoteDepth, listDepth, quoteBarLevelsDp, quoteBarIds, quoteBarListDepths, contentStartDp, ancestorBullets,
            hasLinks, inlineSignatures, fullWidthBlock, sourceBlockIndex,
        )
        is Divider -> Divider(
            nextGapBeforeDp, nextExtraTopPadDp, nextExtraBottomPadDp,
            quoteDepth, listDepth, quoteBarLevelsDp, quoteBarIds, quoteBarListDepths, contentStartDp, ancestorBullets, sourceBlockIndex,
        )
    }
}

/**
 * Partition output for settled Markdown block rendering:
 * - [Single]: complex/interactive block rendered by its native composable.
 * - [ProseRun]: deeply immutable bounded batch of flattened prose blocks rendered in one [Layout] node.
 */
@Immutable
sealed interface MarkdownRenderSegment {
    @Immutable
    data class Single(val index: Int, val block: StableMarkdownBlock) : MarkdownRenderSegment

    @Immutable
    class ProseRun internal constructor(
        val startIndex: Int,
        val blocks: List<StableMarkdownBlock>,
        val chunkIndex: Int = 0,
        internal val entries: List<FlattenedProseEntry> = emptyList(),
    ) : MarkdownRenderSegment {
        constructor(
            startIndex: Int,
            blocks: List<StableMarkdownBlock>,
            chunkIndex: Int = 0,
        ) : this(startIndex, blocks, chunkIndex, emptyList())

        internal fun copyWith(
            startIndex: Int = this.startIndex,
            blocks: List<StableMarkdownBlock> = this.blocks,
            chunkIndex: Int = this.chunkIndex,
            entries: List<FlattenedProseEntry> = this.entries,
        ): ProseRun = ProseRun(startIndex, blocks, chunkIndex, entries)

        override fun equals(other: Any?): Boolean = this === other || (
            other is ProseRun &&
                startIndex == other.startIndex &&
                chunkIndex == other.chunkIndex &&
                blocks == other.blocks &&
                entries == other.entries
            )

        override fun hashCode(): Int {
            var h = startIndex
            h = 31 * h + chunkIndex
            h = 31 * h + blocks.hashCode()
            h = 31 * h + entries.hashCode()
            return h
        }
    }
}

fun MarkdownRenderSegment.stableSegmentKey(): String = when (this) {
    is MarkdownRenderSegment.Single -> block.stableKey
    is MarkdownRenderSegment.ProseRun -> {
        val base = "prose:${blocks.first().stableKey}:${blocks.size}"
        if (chunkIndex == 0) base else "$base#$chunkIndex"
    }
}

internal fun MarkdownRenderSegment.segmentSignature(): String = when (this) {
    is MarkdownRenderSegment.Single -> block.signature
    is MarkdownRenderSegment.ProseRun -> buildString(blocks.size * 24 + 24) {
        append("pr:").append(chunkIndex).append(':').append(entries.size).append(':')
        for (b in blocks) append(b.signature).append('|')
    }
}

internal fun sliceSegmentsByVisibleBlockCount(
    segments: List<MarkdownRenderSegment>,
    visibleCount: Int,
): List<MarkdownRenderSegment> {
    if (visibleCount <= 0 || segments.isEmpty()) return emptyList()
    val lastVisible = visibleCount - 1
    val lastSeg = segments.last()
    val maxIdx = when (lastSeg) {
        is MarkdownRenderSegment.Single -> lastSeg.index
        is MarkdownRenderSegment.ProseRun -> lastSeg.startIndex + lastSeg.blocks.lastIndex
    }
    if (maxIdx <= lastVisible) return segments

    val out = ArrayList<MarkdownRenderSegment>(segments.size)
    for (seg in segments) {
        when (seg) {
            is MarkdownRenderSegment.Single -> if (seg.index <= lastVisible) out.add(seg)
            is MarkdownRenderSegment.ProseRun -> {
                if (seg.startIndex > lastVisible) continue
                val endIndex = seg.startIndex + seg.blocks.lastIndex
                if (endIndex <= lastVisible) {
                    out.add(seg)
                } else {
                    val keptBlocks = seg.blocks.take(lastVisible - seg.startIndex + 1)
                    val keptEntries = seg.entries.filter { it.sourceBlockIndex <= lastVisible }
                    if (keptBlocks.isNotEmpty()) {
                        out.add(seg.copyWith(blocks = keptBlocks, entries = keptEntries))
                    }
                }
            }
        }
    }
    return out
}
