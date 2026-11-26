package com.mine.mio.core.contentui.document

import com.mine.mio.core.contentui.document.html.HtmlSourceMap
import org.intellij.markdown.MarkdownElementTypes
import org.intellij.markdown.ast.ASTNode
import org.intellij.markdown.flavours.commonmark.CommonMarkFlavourDescriptor
import org.intellij.markdown.flavours.gfm.GFMElementTypes
import org.intellij.markdown.flavours.gfm.GFMFlavourDescriptor
import org.intellij.markdown.flavours.gfm.GFMTokenTypes
import org.intellij.markdown.html.HtmlGenerator
import org.intellij.markdown.parser.MarkdownParser
import org.intellij.markdown.parser.sequentialparsers.impl.MathParser
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class MarkdownParserUpgradeTest {
    private val crashes = listOf("- <tag>\n ", "><!--\n>", "> <!--abcdefghijkl\n> ")

    @Test
    fun htmlEofCrashesHaveOneBoundedRootInBothFlavours() {
        listOf(flavour, CommonMarkFlavourDescriptor()).forEach { descriptor ->
            val parser = MarkdownParser(descriptor)
            crashes.forEach { source ->
                val root = parser.buildMarkdownTreeFromString(source)
                assertEquals(MarkdownElementTypes.MARKDOWN_FILE, root.type)
                assertEquals(0, root.startOffset)
                assertEquals(source.length, root.endOffset)
                assertBounded(root)
                HtmlGenerator(source, root, descriptor).generateHtml()
            }
        }
    }

    @Test
    fun htmlEofBoundariesRemainSafeDuringCharacterByCharacterArrival() {
        val samples = crashes + listOf(
            "- <div>\n\n    still html\n\n</div>\n ",
            "> <!-- comment\n> continued\n> -->\n\nbody",
            "1. <script>\n   value\n   </script>\n ",
        )
        samples.forEach { source ->
            for (length in 0..source.length) {
                val prefix = source.take(length)
                assertBounded(parser.buildMarkdownTreeFromString(prefix))
            }
        }
    }

    @Test
    fun productionCompilerSurvivesMalformedHtmlThenContinuesIntoBody() {
        crashes.forEachIndexed { index, source ->
            val compiler = ChatDocumentCompiler()
            val id = DocumentId("parser-upgrade/$index")
            for (length in 0..source.length) {
                compiler.compile(id, SourceStamp(1, length.toLong(), CompletionMode.STREAMING_REPAIR),
                    DisplayOptions(), source.take(length))
            }
            val finalSource = "$source\n-->\n\n**final body**"
            val terminal = compiler.compile(id, SourceStamp(1, 100, CompletionMode.TERMINAL),
                DisplayOptions(), finalSource)
            assertEquals(finalSource, terminal.s1Source)
            assertTrue(documentSelectionText(terminal).contains("final body"))
        }
    }

    @Test
    fun cjkEmphasisKeepsTheExistingBoundaryPolicy() {
        listOf("这是**「加粗」**文本", "这是**（加粗）**文本", "前**“加粗”**后", "汉字**!强调!**汉字")
            .forEach { source -> assertTrue(html(source).contains("<strong>"), source) }
        assertFalse(html("hello**(bold)**world").contains("<strong>"))
        assertEquals("<body><p><code>中文**（bold）**</code></p></body>", html("`中文**（bold）**`"))
    }

    @Test
    fun tablesInterruptParagraphsWithoutAddingEmptyQuotedCells() {
        val table = "| H | V |\n| --- | --- |\n| one | two |"
        listOf("Intro\n$table", ("Intro\n$table").lines().joinToString("\n") { "> $it" })
            .forEach { source ->
                val root = parser.buildMarkdownTreeFromString(source)
                val tableNode = descendants(root).single { it.type == GFMElementTypes.TABLE }
                assertEquals(4, descendants(tableNode).count { it.type == GFMTokenTypes.CELL })
                assertFalse(html(source).contains("<td></td>"))
            }
    }

    @Test
    fun mathStillHasOnlyTheProductionPreprocessorAsItsOwner() {
        assertFalse(GFMFlavourDescriptor().sequentialParserManager.getParserSequence().any { it is MathParser })
        listOf("Inline \$x\$ end", "\$\$x+y\$\$", "价格 \$5 到 \$10").forEach { source ->
            val root = parser.buildMarkdownTreeFromString(source)
            assertFalse(descendants(root).any { it.type in setOf(GFMElementTypes.INLINE_MATH, GFMElementTypes.BLOCK_MATH) })
            assertTrue(HtmlGenerator(source, root, flavour).generateHtml().contains(source))
        }
    }

    @Test
    fun upstreamDiffLineWrappersKeepCodeTextOriginsAndDefaultOutput() {
        val source = "```diff\n+added\n-removed\n same\n```"
        val root = parser.buildMarkdownTreeFromString(source)
        val generator = HtmlGenerator(source, root, flavour)
        val map = HtmlSourceMap(source)
        val output = generator.generateHtml(map)
        assertEquals(HtmlGenerator(source, root, flavour).generateHtml(), output)
        assertTrue(output.contains("line-added"))
        assertTrue(output.contains("line-deleted"))
        listOf("+added", "-removed", " same").forEach { text ->
            val start = output.indexOf(text)
            assertTrue(start >= 0)
            assertEquals(SourceSpan(source.indexOf(text), source.indexOf(text) + text.length),
                map.span(SourceSpan(start, start + text.length)))
        }
    }

    private fun html(source: String): String =
        HtmlGenerator(source, parser.buildMarkdownTreeFromString(source), flavour).generateHtml()

    private fun descendants(node: ASTNode): List<ASTNode> = listOf(node) + node.children.flatMap(::descendants)

    private fun assertBounded(node: ASTNode) {
        node.children.forEach { child ->
            assertTrue(child.startOffset >= node.startOffset && child.endOffset <= node.endOffset,
                "${node.type}: ${node.startOffset}..${node.endOffset}; ${child.type}: ${child.startOffset}..${child.endOffset}")
            assertTrue(child.endOffset >= child.startOffset)
            assertBounded(child)
        }
    }
}
