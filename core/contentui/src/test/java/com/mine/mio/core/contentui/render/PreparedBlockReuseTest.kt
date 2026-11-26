package com.mine.mio.core.contentui.render

import com.mine.mio.core.contentui.document.ChatDocumentCompiler
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class PreparedBlockReuseTest {
    @Test fun changingTableAlignmentInvalidatesOldCellModelsEvenWhenRowsAreTheSame() {
        val table = parseToArtifactCached("| A | B |\n|---|---|\n| one | two |", false).blocks.single()
            as com.mine.mio.core.contentui.document.DocumentBlock.Table
        val rows = table.rows.map { row -> row.copy(cells = row.cells.map { it.copy(align = null) }) }
        val first = buildTableModel(table.copy(rows = rows, alignments = listOf(
            com.mine.mio.core.contentui.document.TextAlignKind.START,
            com.mine.mio.core.contentui.document.TextAlignKind.START)))!!
        val next = buildTableModel(table.copy(rows = rows, alignments = listOf(
            com.mine.mio.core.contentui.document.TextAlignKind.END,
            com.mine.mio.core.contentui.document.TextAlignKind.END)), first)!!
        assertNotSame(first.cells[0], next.cells[0])
        assertTrue(next.cells.all { it.align == androidx.compose.ui.text.style.TextAlign.Right })
    }

    @Test fun activeTableKeepsClosedCellModelsWhileOnlyItsLastRowChanges() {
        val compiler = ChatDocumentCompiler()
        val source = "| A | B |\n|---|---|\n" + (1..30).joinToString("\n") { "| row$it | value$it |" } + "\n| draft |"
        val first = compileStreamingArtifact(compiler, source, false, 1)
        val next = compileStreamingArtifact(compiler, "$source changed |", false, 2, reuse = first)
        val a = first.stableBlocks.single().tableModel!!
        val b = next.stableBlocks.single().tableModel!!
        for (index in 0 until a.cells.size - a.columnCount) assertSame(a.cells[index], b.cells[index])
    }
    @Test fun paragraphDraftSlotFollowsTheDocumentAcrossAppendsAndRemounts() {
        val compiler = ChatDocumentCompiler()
        val first = compileStreamingArtifact(compiler, "draft body", false, 1)
        val firstNodes = (first.blocks.single() as com.mine.mio.core.contentui.document.DocumentBlock.Paragraph).inlines
        val slot = first.stableBlocks.single().inlineSignatures!!.draft(firstNodes)
        val next = compileStreamingArtifact(compiler, "draft body appended", false, 2, reuse = first)
        val nextNodes = (next.blocks.single() as com.mine.mio.core.contentui.document.DocumentBlock.Paragraph).inlines
        assertNotNull(slot)
        assertSame(slot, next.stableBlocks.single().inlineSignatures!!.draft(nextNodes))
    }
    @Test fun oneHundredAppendsKeepCodeTableWrappersAndSources() {
        val compiler = ChatDocumentCompiler()
        val prefix = "```python\nprint(1)\n```\n\n| A | B |\n|---|---|\n| x | y |\n\nTail"
        var artifact = compileStreamingArtifact(compiler, prefix, false, 1)
        val code = artifact.stableBlocks[0]
        val table = artifact.stableBlocks[1]
        assertSame(code.codeSource, artifact.codeSources.single())
        repeat(100) { index ->
            artifact = compileStreamingArtifact(compiler, prefix + "x".repeat(index + 1), false, index + 2L, reuse = artifact)
            assertSame(code, artifact.stableBlocks[0])
            assertSame(table, artifact.stableBlocks[1])
            assertSame(code.codeSource, artifact.codeSources.single())
            assertSame(table.tableModel, artifact.stableBlocks[1].tableModel)
        }
    }

    @Test fun visibleTableRangeDoesNotGrowWithTheFullTable() {
        val tops = IntArray(501) { it * 40 }
        val range = visibleTableRows(tops, 8000f, 8640f)
        assertEquals(199..217, range)
        assertTrue(range.count() < 20)
    }

    @Test fun codeGroupsRetainExactTextIncludingTrailingEmptyLine() {
        val source = (1..361).joinToString("\n") { "line$it" } + "\n"
        val index = CodeLineIndex(source)
        val groups = (0 until index.lines step ViewerGroupLines).map { first ->
            source.substring(index.starts[first], index.end(minOf(index.lines, first + ViewerGroupLines)))
        }
        assertEquals(source, groups.joinToString("\n"))
        assertEquals(362, index.lines)
        assertEquals(50, MarkdownCodeSource("python", source).preview.lines().size)
    }
}
