package com.mine.minechat.core.repository

import com.mine.minechat.core.database.entity.MessageEntity
import com.mine.minechat.core.database.entity.MessagePartEntity
import com.mine.minechat.core.domain.attachment.AttachmentPaths
import com.mine.minechat.core.model.ChatRole
import java.io.File
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class ReplyImageRepositoryTest {
    @TempDir lateinit var filesDir: File

    private val reply = MessageEntity(
        "reply", "session", ChatRole.Assistant.name, parentId = "user", swipeGroupId = "reply",
        content = "committed reply", modelId = null, finishedAt = 20,
    )
    private val messages = FakeMessageDao(listOf(reply, reply.copy(id = "unfinished", finishedAt = null)))
    private val parts = FakeMessagePartDao(messages)
    private val tx = object : TransactionRunner {
        override suspend fun <R> run(block: suspend () -> R): R = block()
    }
    private val png = byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47)

    private fun repo() = ReplyImageRepositoryImpl(filesDir, messages, parts, tx)

    @Test
    fun `only the committed target is claimed once even with concurrent events and a new instance`() = runBlocking {
        assertNull(repo().claim("other", "reply"))
        assertNull(repo().claim("session", "unfinished"))
        val attempts = List(8) { async { repo().claim("session", "reply") } }
        assertEquals(listOf("committed reply"), attempts.mapNotNull { it.await() })
        assertNull(repo().claim("session", "reply"))
    }

    @Test
    fun `image appends after existing parts without editing the reply and duplicate attachment is ignored`() = runBlocking {
        val text = MessagePartEntity("text", "reply", "text", index = 2, content = reply.content)
        parts.insertAll(listOf(text))
        assertTrue(repo().attach("session", "reply", png))
        assertFalse(repo().attach("session", "reply", png))
        val stored = parts.getByMessage("reply")
        assertEquals(text, stored.first())
        assertEquals(listOf(2, 3), stored.map { it.index })
        val image = stored.last()
        assertEquals("image", image.type)
        val url = requireNotNull(AttachmentPaths.localPathOf(image.content))
        assertTrue(File(url).isFile)
        assertEquals(reply, messages.getById("reply"))
        assertEquals(1, File(filesDir, "upload").listFiles()?.size)
    }

    @Test
    fun `missing reply does not leave a generated file or attach to another session`() = runBlocking {
        assertFalse(repo().attach("session", "deleted", png))
        assertFalse(repo().attach("other", "reply", png))
        assertEquals(0, File(filesDir, "upload").listFiles()?.size)
        assertTrue(parts.getByMessage("reply").isEmpty())
    }
}
