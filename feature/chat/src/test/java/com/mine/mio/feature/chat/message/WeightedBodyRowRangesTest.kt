package com.mine.mio.feature.chat.message

import com.mine.mio.core.contentui.document.DocumentBlock
import com.mine.mio.core.contentui.document.InlineNode
import com.mine.mio.core.contentui.document.ListItemModel
import com.mine.mio.core.contentui.document.SourceSpan
import com.mine.mio.core.contentui.document.TableCellModel
import com.mine.mio.core.contentui.document.TableRowModel
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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

    @Test
    fun mathBlocksGetSoloRowsInsteadOfBatchingTogether() {
        val blocks = listOf(
            para("0"),
            DocumentBlock.MathBlock("m1", "x^2 + 1", 0),
            DocumentBlock.MathBlock("m2", "\\int_0^1 f(x)dx", 1),
            para("3"),
            para("4"),
        )
        assertEquals(listOf(0..0, 1..1, 2..2, 3..4), bodyRowRanges(blocks.indices, groupSize = 4, blocks = blocks))
    }

    @Test
    fun multiToolShortTextMessageSplitsLazilyByVisibleBlocks() {
        val parts = buildList<ChatMessagePart> {
            repeat(6) { round ->
                add(ChatMessagePart.Thinking("think-$round"))
                add(ChatMessagePart.Tool("tool_$round", "ok", "{}"))
                add(ChatMessagePart.Text("短结果 $round"))
            }
        }
        val msg = ChatMessage(id = "multi-tool", role = ChatRole.Assistant, parts = parts)
        val plans = HistoryBodyRows().update(
            messages = listOf(msg),
            savedAnchor = null,
            restoredPart = null,
            liveId = null,
            latex = true,
            enabled = true,
            prepared = emptyMap(),
            coldTail = false,
        )
        val plan = plans[msg.id]
        assertTrue("Multi-tool message with >=6 visible blocks must produce lazy part plan", plan != null && plan.parts.size == 12)
        val rows = messageReadRows(listOf(msg), null, emptyList(), plans)
        // Head + 12 visible parts + Tail = 14 lazy rows
        assertEquals(14, rows.size)
        assertEquals(ReadSlice.Head, rows.first().slice?.section)
        assertEquals(ReadSlice.Tail, rows.last().slice?.section)
    }
}
