package com.mine.mio.core.contentui.document

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import kotlin.random.Random

class ActiveTailPreparationTest {
    private val id = DocumentId("append/stress")
    private val options = DisplayOptions(true, true, true)

    @Test fun everyFragmentMatchesCanonicalTextAndSourceCoordinates() {
        val fixtures = listOf(
            "plain正文abc123，".repeat(300),
            "```python\n" + (1..361).joinToString("\n") { "print('line $it') # comment" } + "\n```\n\nDone",
            "| A | B |\n| --- | ---: |\n" + (1..80).joinToString("\n") { "| **row $it** | $it |" },
            (1..80).joinToString("\n") { "- item **$it**" },
            (1..80).joinToString("\n") { "$it. item *$it*" },
            "<div>\n" + (1..40).joinToString("\n") { "<p>row $it</p>" } + "\n</div>",
            "abc\r\ndef\r\n\r\n| A | B |\r\n|---|---|\r\n| x | y |",
            "plain正文".repeat(30) + " **late bold** [ref]\n\n[ref]: https://example.org",
            "ordinary text. ".repeat(20) + "www.example.org https://example.org a@example.org #text &amp;",
            "original answer 65\n\nnew foreground text 65\n\nthird paragraph after a retained AST node",
            "<div style=\"color:red\"><p>first <b>bold</b></p>" + "<p>more &amp; text</p>".repeat(30) + "</div>",
        )
        for (fixture in fixtures) for (chunk in listOf(1, 19, 128)) {
            val compiler = ChatDocumentCompiler()
            var end = 0
            var revision = 0L
            val random = Random(chunk)
            while (end < fixture.length) {
                end = minOf(fixture.length, end + if (chunk == 1) random.nextInt(1, 21) else chunk)
                val source = fixture.substring(0, end)
                val stamp = SourceStamp(1, ++revision, if (end == fixture.length) CompletionMode.TERMINAL else CompletionMode.STREAMING_REPAIR)
                val actual = compiler.compile(id, stamp, options, source)
                val expected = ChatDocumentCompiler.compileCold(id, stamp, options, source)
                val label = "chunk=$chunk offset=$end source=${source.takeLast(80)}"
                assertEquals(documentSelectionText(expected), documentSelectionText(actual), label)
                assertEquals(expected.formulas, actual.formulas, label)
                assertEquals(expected.blocks.map { it::class }, actual.blocks.map { it::class }, label)
                assertEquals(expected.sourceMap.s1ToS2.edits, actual.sourceMap.s1ToS2.edits, label)
                assertEquals(expected.sourceMap.s2ToS3.edits, actual.sourceMap.s2ToS3.edits, label)
                assertEquals(expected.sourceMap.s2ToS3.toLength, actual.sourceMap.s2ToS3.toLength, label)
            }
        }
    }

    @Test fun commonActiveStructuresPrepareOnlyNewRowsOrCharacters() {
        val fixtures = listOf(
            "正文abc123，".repeat(1600),
            "```python\n" + (1..361).joinToString("\n") { "print($it)" },
            "| A | B |\n| --- | --- |\n" + (1..500).joinToString("\n") { "| row $it | $it |" },
            (1..500).joinToString("\n") { "- row $it" },
            "<div>\n" + (1..500).joinToString("\n") { "<p>row $it</p>" },
        )
        for (source in fixtures) {
            val compiler = ChatDocumentCompiler()
            var prepared = 0L
            var revision = 0L
            for (end in 128..source.length step 128) {
                compiler.compile(id, SourceStamp(1, ++revision, CompletionMode.STREAMING_REPAIR), options, source.substring(0, end))
                prepared += compiler.lastCompileStats.parsedChars
            }
            println("append-work source=${source.length} revisions=$revision prepared=$prepared")
            assertTrue(prepared < source.length * 5L, "prepared=$prepared length=${source.length}")
        }
    }
}
