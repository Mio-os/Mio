package com.mine.mio.core.repository

import com.mine.mio.core.model.ChatMessagePart
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class MessagePartBlobStoreTest {

    @TempDir
    lateinit var tempDir: File

    @Test
    fun normalSizedPartsStayInlineWithZeroBlobFiles() {
        val store = MessagePartBlobStore(File(tempDir, MessagePartBlobStore.DIR_NAME))
        val text = "Hello normal reply ".repeat(500) // ~9,500 chars << 131,072
        assertEquals(text, store.encodeIfOverflow(text))
        assertEquals(text, store.decodeIfSentinel(text))
        assertFalse(store.rootDir.exists())
    }

    @Test
    fun giant600kThinkingAndBodyRoundTripLosslesslyThroughCompactSentinel() {
        val store = MessagePartBlobStore(File(tempDir, MessagePartBlobStore.DIR_NAME))
        val giantThinking = buildString {
            repeat(6_000) { i ->
                append("## Step $i\nThinking deeply about streaming architecture 🚀✨ line $i.\n\n")
            }
        }
        assertTrue(giantThinking.length > 400_000)

        val encoded = store.encodeIfOverflow(giantThinking)
        assertTrue(encoded.startsWith(MessagePartBlobStore.SENTINEL_PREFIX))
        assertTrue(encoded.length < 2_200, "SQLite sentinel must stay tiny, was ${encoded.length}")
        val hash = MessagePartBlobStore.extractBlobHash(encoded)
        assertNotNull(hash)
        assertTrue(store.blobFile(hash!!).isFile)

        // Exact bit-for-bit restoration
        assertEquals(giantThinking, store.decodeIfSentinel(encoded))

        // Content-addressed deduplication: identical content reuses the same blob file
        val encodedAgain = store.encodeIfOverflow(giantThinking)
        assertEquals(encoded, encodedAgain)
        assertEquals(1, store.rootDir.listFiles()?.size)
    }

    @Test
    fun missingBlobFileDegradesGracefullyToEmbeddedPreview() {
        val store = MessagePartBlobStore(File(tempDir, MessagePartBlobStore.DIR_NAME), thresholdChars = 100)
        val original = "Opening summary line.\n" + "x".repeat(500)
        val sentinel = store.encodeIfOverflow(original)
        val hash = MessagePartBlobStore.extractBlobHash(sentinel)!!
        assertTrue(store.blobFile(hash).delete())

        val fallback = store.decodeIfSentinel(sentinel)
        assertTrue(fallback.startsWith("Opening summary line."))
        assertFalse(fallback.startsWith(MessagePartBlobStore.SENTINEL_PREFIX))
    }

    @Test
    fun repositoryRoundTripAndOrphanSweepWorkEndToEnd() = runBlocking {
        val store = MessagePartBlobStore(File(tempDir, MessagePartBlobStore.DIR_NAME), thresholdChars = 256)
        val messageDao = FakeMessageDao()
        val partDao = FakeMessagePartDao(messageDao)
        val repo = MessageRepositoryImpl(
            messageDao = messageDao,
            messagePartDao = partDao,
            attachments = StubAttachmentRepository(),
            sweepSubagentOrphans = {},
            tx = object : TransactionRunner {
                override suspend fun <R> run(block: suspend () -> R): R = block()
            },
            blobStore = store,
        )

        val giantThinking = "Thought ".repeat(80) // 640 chars > 256
        val giantBody = "Answer ".repeat(80) // 560 chars > 256
        val keepBody = "Keep ".repeat(80) // 400 chars > 256

        repo.appendAssistant(
            sessionId = "s1",
            id = "m1",
            parts = listOf(
                ChatMessagePart.Thinking(giantThinking, createdAt = 1L, finishedAt = 2L),
                ChatMessagePart.Text(giantBody),
            ),
            modelId = "m",
            usage = null,
            lastUsage = null,
            stats = null,
            createdAt = 1L,
            finishedAt = 2L,
        )
        repo.appendAssistant(
            sessionId = "s1",
            id = "m2",
            parts = listOf(ChatMessagePart.Text(keepBody)),
            modelId = "m",
            usage = null,
            lastUsage = null,
            stats = null,
            createdAt = 3L,
            finishedAt = 4L,
        )

        // Verify SQLite rows store compact sentinels while timeline returns full text
        assertTrue(partDao.parts.all { it.content.startsWith(MessagePartBlobStore.SENTINEL_PREFIX) })
        assertEquals(3, store.rootDir.listFiles()?.count { it.name.endsWith(".utf8") })

        val timeline = repo.getTimeline("s1")
        assertEquals(2, timeline.messages.size)
        val m1Parts = timeline.messages[0].parts
        assertEquals(giantThinking, (m1Parts[0] as ChatMessagePart.Thinking).content)
        assertEquals(giantBody, (m1Parts[1] as ChatMessagePart.Text).content)
        assertEquals(keepBody, (timeline.messages[1].parts[0] as ChatMessagePart.Text).content)

        // Delete m1 -> cascades orphan blob sweep, removing m1's 2 blobs while keeping m2's 1 blob
        repo.delete("m1")
        assertEquals(1, store.rootDir.listFiles()?.count { it.name.endsWith(".utf8") })
        val afterDelete = repo.getTimeline("s1")
        assertEquals(1, afterDelete.messages.size)
        assertEquals(keepBody, (afterDelete.messages[0].parts[0] as ChatMessagePart.Text).content)
    }
}
