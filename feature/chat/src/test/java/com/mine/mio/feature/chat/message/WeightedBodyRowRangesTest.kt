package com.mine.mio.feature.chat.message

import com.mine.mio.core.contentui.document.DocumentBlock
import com.mine.mio.core.contentui.document.InlineNode
import com.mine.mio.core.contentui.document.ListItemModel
import com.mine.mio.core.contentui.document.SourceSpan
import com.mine.mio.core.contentui.document.TableCellModel
import com.mine.mio.core.contentui.document.TableRowModel
import org.junit.Assert.assertEquals
import org.junit.Test

class WeightedBodyRowRangesTest {

    private fun para(id: String) = DocumentBlock.Paragraph(id, listOf(InlineNode.Text(id)))

    private fun table(id: String) = DocumentBlock.Table(
        blockId = id,
        alignments = emptyList(),
        rows = listOf(TableRowModel(listOf(TableCellModel(listOf(InlineNode.Text("c")))))),
    )

    private fun nestedContainerList(id: String) = DocumentBlock.ListBlock(
        blockId = id,
        ordered = false,
        startNumber = 1,
        items = listOf(
            ListItemModel(
                blockId = "$id-item-0",
                ordinal = null,
                blocks = listOf(
                    para("p"),
                    DocumentBlock.CodeFence("cf", "kotlin", "val x = 1"),
                ),
                s1Span = SourceSpan.EMPTY,
            ),
        ),
    )

    @Test
    fun heavyTopBlocksGetSoloRowsWhileLightBlocksStayBatched() {
        val blocks = listOf(
            para("0"),
            para("1"),
            table("2"),
            para("3"),
            para("4"),
            para("5"),
            para("6"),
            para("7"),
            nestedContainerList("8"),
            para("9"),
        )
        val ranges = bodyRowRanges(blocks.indices, groupSize = 4, blocks = blocks)
        assertEquals(
            listOf(0..1, 2..2, 3..6, 7..7, 8..8, 9..9),
            ranges,
        )
    }

    @Test
    fun legacyBehaviorUnchangedWithoutBlocksOrWhenGroupSizeIsOne() {
        assertEquals(listOf(0..3, 4..5), bodyRowRanges(0..5, groupSize = 4, blocks = null))
        assertEquals(listOf(0..0, 1..1, 2..2), bodyRowRanges(0..2, groupSize = 1, blocks = listOf(para("0"), table("1"), para("2"))))
    }
}
