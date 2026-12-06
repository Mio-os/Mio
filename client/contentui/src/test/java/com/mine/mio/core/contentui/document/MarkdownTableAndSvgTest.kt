package com.mine.mio.core.contentui.document

import com.mine.mio.core.contentui.cache.FinalMarkdownCodec
import com.mine.mio.core.contentui.cache.FinalMarkdownMaxEntry
import com.mine.mio.core.contentui.render.MarkdownArtifact
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class MarkdownTableAndSvgTest {

    private fun compile(markdown: String, htmlEnabled: Boolean = true): ChatDocument =
        ChatDocumentCompiler.compileCold(
            id = DocumentId("test/table-svg"),
            stamp = SourceStamp(1L, 1L, CompletionMode.TERMINAL),
            options = DisplayOptions(markdownEnabled = true, latexEnabled = true, htmlEnabled = htmlEnabled),
            s1Source = markdown,
        )

    @Test
    fun `table separator with missing column repairs to match 16-column header`() {
        val header = "| " + (1..16).joinToString(" | ") { "C$it" } + " |"
        val shortSep = "|" + (1..15).joinToString("|") { "---" } + "|"
        val row = "| " + (1..16).joinToString(" | ") { "V$it" } + " |"
        val doc = compile("$header\n$shortSep\n$row")
        val table = doc.blocks.single() as DocumentBlock.Table
        assertEquals(2, table.rows.size)
        assertEquals(16, table.rows[0].cells.size)
        assertEquals(16, table.rows[1].cells.size)
        assertEquals(16, table.alignments.size)
    }

    @Test
    fun `table separator with extra columns trims to header width`() {
        val doc = compile("| A | B |\n|---|---|---|---|\n| 1 | 2 |")
        val table = doc.blocks.single() as DocumentBlock.Table
        assertEquals(2, table.rows.size)
        assertEquals(2, table.rows[0].cells.size)
    }

    @Test
    fun `mismatched pipes inside fenced code stay untouched`() {
        val raw = "```markdown\n| A | B | C |\n|---|---|\n| 1 | 2 | 3 |\n```"
        val doc = compile(raw)
        val fence = doc.blocks.single() as DocumentBlock.CodeFence
        assertTrue(fence.code.contains("|---|---|"))
        assertFalse(fence.code.contains("|---|---|---|"))
    }

    @Test
    fun `inline svg without xmlns produces sanitized SvgBlock with xml syntax and codec roundtrip`() {
        val md = """
            Intro

            <svg width="160" height="140" viewBox="0 0 160 140" onclick="evil()">
              <defs><linearGradient id="g"><stop offset="0%"/></linearGradient></defs>
              <circle cx="80" cy="70" r="40" fill="red">
              <script>alert(1)</script>
            </svg>

            Outro
        """.trimIndent()
        val doc = compile(md, htmlEnabled = true)
        val svgs = doc.blocks.filterIsInstance<DocumentBlock.SvgBlock>()
        assertEquals(1, svgs.size)
        val svg = svgs.single()
        assertEquals(160f, svg.widthDp)
        assertEquals(140f, svg.heightDp)
        assertTrue(svg.svgXml.contains("xmlns=\"http://www.w3.org/2000/svg\""), svg.svgXml)
        assertTrue(svg.svgXml.contains("viewBox=\"0 0 160 140\""), svg.svgXml)
        assertTrue(svg.svgXml.contains("<linearGradient"), svg.svgXml)
        assertFalse(svg.svgXml.contains("onclick", ignoreCase = true), svg.svgXml)
        assertFalse(svg.svgXml.contains("<script", ignoreCase = true), svg.svgXml)

        val artifact = MarkdownArtifact(doc.formulas, doc.blocks, sourceLength = md.length)
        val bytes = requireNotNull(FinalMarkdownCodec.encode(artifact, FinalMarkdownMaxEntry))
        val restored = requireNotNull(FinalMarkdownCodec.decode(bytes))
        val expected = artifact.blocks.filterIsInstance<DocumentBlock.SvgBlock>()
            .map { it.copy(s1Span = SourceSpan.EMPTY, blockDependencyRevision = 0L) }
        val actual = restored.blocks.filterIsInstance<DocumentBlock.SvgBlock>()
        assertEquals(expected, actual)
    }

    @Test
    fun `inline svg with html disabled does not emit SvgBlock`() {
        val md = """<svg width="100" height="100"><circle cx="50" cy="50" r="20"/><text>Label</text></svg>"""
        val doc = compile(md, htmlEnabled = false)
        assertTrue(doc.blocks.none { it is DocumentBlock.SvgBlock })
    }
}
