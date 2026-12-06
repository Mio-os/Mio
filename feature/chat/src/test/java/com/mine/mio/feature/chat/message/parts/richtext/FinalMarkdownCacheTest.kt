package com.mine.mio.feature.chat.message.parts.richtext

import com.mine.mio.feature.chat.pipeline.*
import com.mine.mio.core.contentui.cache.FinalMarkdownDiskBudget

import com.mine.mio.core.contentui.cache.FinalMarkdownCodec
import com.mine.mio.core.contentui.cache.FinalMarkdownDiskStore
import com.mine.mio.core.contentui.cache.FinalMarkdownKey
import com.mine.mio.core.contentui.cache.FinalMarkdownMaxEntry
import com.mine.mio.core.contentui.render.MarkdownArtifact
import com.mine.mio.core.contentui.document.DocumentBlock
import com.mine.mio.core.contentui.document.InlineNode
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.MessageDigest

class FinalMarkdownCacheTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun filenamesStayCompatibleWithPreviouslyPersistedUnicodeContent() {
        val sessionHash = "a63280253f17d4401f9d5b66220903ea555fbd499bd9196ee0392696d192c18f"
        val content = "中文 body 😀"
        val previousDigest = MessageDigest.getInstance("SHA-256")
            .digest("${FinalMarkdownCodec.VERSION}|reply|2|true|$content".toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        val dir = folder.newFolder()
        val bytes = byteArrayOf(4, 2)
        File(dir, "$sessionHash-$previousDigest.mdpack").writeBytes(bytes)
        val key = FinalMarkdownKey.of("会话", "reply", 2, true, content)
        assertArrayEquals(bytes, FinalMarkdownDiskStore(dir).read(key))
    }

    @Test
    fun roundTripKeepsTheSemanticBlocksAndPageBoundaries() {
        val blocks = listOf(
            DocumentBlock.Paragraph(
                blockId = "p0",
                inlines = listOf(
                    InlineNode.Text("中文 "),
                    InlineNode.Emphasis(listOf(InlineNode.Text("😀 & x"))),
                    InlineNode.InlineMath("\\frac{1}{2}", 0),
                ),
            ),
            DocumentBlock.CodeFence(
                blockId = "c0",
                language = "kotlin",
                code = "x",
                rawCode = "x\n",
                codeOrdinal = 0,
            ),
        )
        val artifact = MarkdownArtifact(listOf("\\frac{1}{2}"), blocks, sourceLength = 100_000)
        val bytes = requireNotNull(FinalMarkdownCodec.encode(artifact, FinalMarkdownMaxEntry))
        val restored = requireNotNull(FinalMarkdownCodec.decode(bytes))
        assertEquals(artifact.blocks, restored.blocks)
        assertEquals(artifact.formulas, restored.formulas)
        assertEquals(artifact.codeSources, restored.codeSources)
        bytes[bytes.lastIndex - 4] = 99
        assertNull(FinalMarkdownCodec.decode(bytes))
        assertNull(FinalMarkdownCodec.encode(artifact, 16))
    }

    @Test
    fun newStoreReadsPersistedEntryAndDiscardsAbandonedStagingWhenWriting() {
        val dir = folder.newFolder()
        val key = FinalMarkdownKey.of("session", "reply", 0, false, "body")
        assertTrue(FinalMarkdownDiskStore(dir).write(key, byteArrayOf(1, 2, 3)))
        val reopened = FinalMarkdownDiskStore(dir)
        assertArrayEquals(byteArrayOf(1, 2, 3), reopened.read(key))
        val pending = File(dir, "pending.tmp").apply { writeBytes(byteArrayOf(9, 8)) }
        assertEquals(5L, reopened.usage(key.session).bytes)
        assertTrue(reopened.write(key, byteArrayOf(4)))
        assertFalse(pending.exists())
        assertArrayEquals(byteArrayOf(4), reopened.read(key))
        assertNull(reopened.read(FinalMarkdownKey.of("session", "reply", 0, true, "body")))
    }

    @Test
    fun admissionCountsBlockRoundingIndexReserveAndStagingBeforeWriting() {
        val dir = folder.newFolder()
        val testBudget = 16L * 1024 * 1024
        val store = FinalMarkdownDiskStore(dir, budget = testBudget)
        val active = FinalMarkdownKey.of("active", "reply", 0, true, "body")
        val other = FinalMarkdownKey.of("other", "reply", 0, true, "body")
        val replacement = FinalMarkdownKey.of("active", "reply", 1, true, "body")
        store.prefer(active.session)
        assertTrue(store.write(active, ByteArray(7 * 1024 * 1024 + 1)))
        assertTrue(store.write(other, ByteArray(7 * 1024 * 1024)))
        assertTrue(store.write(replacement, ByteArray(7 * 1024 * 1024)))
        assertNull(store.read(other))
        assertNotNull(store.read(active))
        val max = FinalMarkdownKey.of("active", "large", 0, false, "body")
        assertFalse(store.write(max, ByteArray(FinalMarkdownMaxEntry.toInt() + 1)))
        assertTrue(store.write(max, ByteArray(FinalMarkdownMaxEntry.toInt())))
        val usage = store.usage(active.session)
        assertEquals(FinalMarkdownMaxEntry, usage.sessionBytes)
        assertEquals(testBudget, usage.charged)
        assertEquals(testBudget, usage.peakCharged)
    }
}
