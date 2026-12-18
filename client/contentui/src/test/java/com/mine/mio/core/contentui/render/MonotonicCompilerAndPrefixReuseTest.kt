package com.mine.mio.core.contentui.render

import com.mine.mio.core.contentui.ContentInput
import com.mine.mio.core.contentui.continuesContentInput
import com.mine.mio.core.contentui.document.ChatDocumentCompiler
import com.mine.mio.core.contentui.document.CompletionMode
import com.mine.mio.core.contentui.document.DisplayOptions
import com.mine.mio.core.contentui.document.DocumentBlock
import com.mine.mio.core.contentui.document.DocumentId
import com.mine.mio.core.contentui.document.SourceStamp
import com.mine.mio.core.model.LivePartBuffer
import com.mine.mio.core.model.MonotonicTextStamps
import com.mine.mio.core.model.PartDelta
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class MonotonicCompilerAndPrefixReuseTest {

    @Test
    fun crlfCodeFenceClosesProperlyAndMatchesLfStructure() {
        val lf = buildString {
            append("## Section 1\n\n")
            append("```kotlin\nfun hello() {\n    println(\"hi\")\n}\n```\n\n")
            append("Paragraph after fence.\n\n")
            append("```python\nprint(1 + 1)\n```\n\n")
            append("Final trailing paragraph.")
        }
        val crlf = lf.replace("\n", "\r\n")

        val lfDoc = ChatDocumentCompiler.compileCold(
            id = DocumentId("lf"),
            stamp = SourceStamp(1L, 1L, CompletionMode.TERMINAL),
            options = DisplayOptions(),
            s1Source = lf,
        )
        val crlfDoc = ChatDocumentCompiler.compileCold(
            id = DocumentId("crlf"),
            stamp = SourceStamp(1L, 1L, CompletionMode.TERMINAL),
            options = DisplayOptions(),
            s1Source = crlf,
        )

        assertEquals(lfDoc.blocks.size, crlfDoc.blocks.size, "CRLF must produce the exact same block count as LF")
        assertEquals(5, crlfDoc.blocks.size)
        val lfFences = lfDoc.blocks.filterIsInstance<DocumentBlock.CodeFence>()
        val crlfFences = crlfDoc.blocks.filterIsInstance<DocumentBlock.CodeFence>()
        assertEquals(2, crlfFences.size)
        assertEquals(lfFences.map { it.code }, crlfFences.map { it.code })
        assertTrue(crlfDoc.blocks.last() is DocumentBlock.Paragraph)

        // Also verify streaming incremental append with CRLF never stalls or corrupts fence closure.
        val streamCompiler = ChatDocumentCompiler()
        val mid = crlf.indexOf("Paragraph after fence.") + 10
        val partial = streamCompiler.compile(
            id = DocumentId("crlf-stream"),
            stamp = SourceStamp(1L, 1L, CompletionMode.STREAMING_REPAIR),
            options = DisplayOptions(),
            s1Source = crlf.substring(0, mid),
        )
        assertTrue(partial.blocks.any { it is DocumentBlock.CodeFence })
        val full = streamCompiler.compile(
            id = DocumentId("crlf-stream"),
            stamp = SourceStamp(1L, 2L, CompletionMode.TERMINAL, monotonicAppendVerified = true),
            options = DisplayOptions(),
            s1Source = crlf,
        )
        assertEquals(5, full.blocks.size)
        assertEquals(2, full.blocks.filterIsInstance<DocumentBlock.CodeFence>().size)
    }

    @Test
    fun markdownArtifactReusesFrozenPrefixStableBlocksAndCodeSources() {
        val compiler = ChatDocumentCompiler()
        val prefix = buildString {
            for (i in 1..20) {
                append("### Heading $i\n\n")
                append("Paragraph body number $i with **bold** and `code`.\n\n")
                if (i % 5 == 0) {
                    append("```kotlin\nval x$i = $i\n```\n\n")
                }
            }
        }
        val first = compileStreamingArtifact(
            compiler = compiler,
            content = prefix + "<div><p>Embedded HTML block</p></div>\n\nActive tail paragraph one",
            latex = true,
            revision = 1L,
            terminal = false,
            documentKey = "doc-prefix-reuse",
            epoch = 1L,
            reuse = null,
        )
        assertTrue(first.frozenBlockCount >= 20)
        assertEquals(first.stableBlocks.size, first.stableBlocks.map { it.stableKey }.toSet().size)

        val second = compileStreamingArtifact(
            compiler = compiler,
            content = prefix + "<div><p>Embedded HTML block</p></div>\n\nActive tail paragraph one extended with more words\n\n```kotlin\nval tail = 99\n```\n",
            latex = true,
            revision = 2L,
            terminal = false,
            documentKey = "doc-prefix-reuse",
            epoch = 1L,
            reuse = first,
            monotonicAppendVerified = true,
        )
        assertEquals(second.stableBlocks.size, second.stableBlocks.map { it.stableKey }.toSet().size)
        val frozenPrefix = minOf(first.frozenBlockCount, second.stableBlocks.size)
        for (i in 0 until frozenPrefix) {
            assertSame(first.stableBlocks[i], second.stableBlocks[i], "Frozen block $i must be reused by identity even after HTML blocks")
        }
        for (c in first.codeSources.indices) {
            assertSame(first.codeSources[c], second.codeSources[c], "Frozen code source $c must be reused by identity")
        }
        assertEquals(first.codeSources.size + 1, second.codeSources.size)
    }

    @Test
    fun monotonicTextStampProvesContinuationInO1AndInvalidatesOnReset() {
        val buf = LivePartBuffer()
        buf.appendText("Hello ", nowMs = 1L)
        val s1 = (buf.snapshot().single() as com.mine.mio.core.model.ChatMessagePart.Text).content
        val st1 = MonotonicTextStamps.lookup(s1)
        assertNotNull(st1)

        buf.appendText("world!", nowMs = 2L)
        val s2 = (buf.snapshot().single() as com.mine.mio.core.model.ChatMessagePart.Text).content
        val st2 = MonotonicTextStamps.lookup(s2)
        assertNotNull(st2)
        assertEquals(st1!!.chainId, st2!!.chainId)
        assertTrue(st2.version > st1.version)

        val in1 = ContentInput("k1", s1, sourceFinished = false, appendChainId = st1.chainId, appendVersion = st1.version)
        val in2 = ContentInput("k1", s2, sourceFinished = false, appendChainId = st2.chainId, appendVersion = st2.version)
        assertTrue(in2.isProvenAppendOf(in1))
        assertTrue(continuesContentInput(in1, in2))

        // Reset creates a brand-new chainId so non-append replacements never falsely match.
        buf.apply(listOf(PartDelta.Reset(listOf(com.mine.mio.core.model.ChatMessagePart.Text("Completely replaced text!")))))
        val s3 = (buf.snapshot().single() as com.mine.mio.core.model.ChatMessagePart.Text).content
        val st3 = MonotonicTextStamps.lookup(s3)
        assertNotNull(st3)
        assertFalse(st3!!.chainId == st2.chainId)
        val in3 = ContentInput("k1", s3, sourceFinished = false, appendChainId = st3.chainId, appendVersion = st3.version)
        assertFalse(in3.isProvenAppendOf(in2))
        assertFalse(continuesContentInput(in2, in3))
    }

    @Test
    fun markdownContentCompilerDoesNotBorrowStalePrefixWhenUnstampedDocumentReplacesText() {
        val compiler = MarkdownContentCompiler(latex = false)
        val firstReq = com.mine.mio.core.contentui.ContentRequest(
            input = ContentInput(
                documentKey = "reply:body:0",
                text = "Alpha continues.\n\nBravo continues.\n\nCharlie continues.",
                sourceFinished = true,
                configurationKey = "latex:false",
            ),
            epoch = 0L,
            revision = 1L,
        )
        val secondReq = com.mine.mio.core.contentui.ContentRequest(
            input = ContentInput(
                documentKey = "reply:body:0",
                text = "BODY_START replaced with a completely different longer message.\n\nSecond new paragraph.\n\nBODY_END_1",
                sourceFinished = false,
                configurationKey = "latex:false",
            ),
            epoch = 0L,
            revision = 2L,
        )
        kotlinx.coroutines.runBlocking {
            compiler.prepare(firstReq)
            val second = compiler.prepare(secondReq)
            val rendered = second.blocks.joinToString("\n") { block ->
                when (block) {
                    is com.mine.mio.core.contentui.document.DocumentBlock.Paragraph ->
                        block.inlines.filterIsInstance<com.mine.mio.core.contentui.document.InlineNode.Text>().joinToString("") { it.value }
                    else -> ""
                }
            }
            assertTrue(rendered.startsWith("BODY_START"), "Expected replaced content to start with BODY_START, got: $rendered")
            assertFalse("Alpha" in rendered, "Stale prefix from previous document must never leak: $rendered")
        }
    }
}
