package com.mine.minechat.feature.pets

import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.ChatSession
import com.mine.minechat.core.model.PetBinding
import com.mine.minechat.core.model.PetSettings
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class PetBindingTest {
    private val draftBinding = PetBinding("assistant", null)
    private val accepted = PetBinding("assistant", "session")
    private val other = PetBinding("other", "other-session")
    private val assistant = Assistant(id = "assistant", name = "助手", avatar = "", modelId = "")
    private val catalog = PetsCatalog(
        settings = PetSettings(binding = accepted),
        assistants = listOf(assistant),
        sessions = listOf(ChatSession(id = "session", assistantId = assistant.id, title = "原会话")),
        loaded = true,
    )

    @Test
    fun `binding is resolved from the chosen assistant and exact session`() {
        assertEquals(accepted, catalog.binding)
        assertEquals("原会话", catalog.session?.title)
    }

    @Test
    fun `deleting the session or assistant leaves the binding invalid`() {
        assertNull(catalog.copy(sessions = emptyList()).binding)
        assertNull(catalog.copy(assistants = emptyList()).binding)
    }

    @Test
    fun `a session outside the chosen assistant never becomes a valid destination`() {
        val mismatch = catalog.sessions.single().copy(assistantId = "other")
        assertNull(catalog.copy(sessions = listOf(mismatch)).binding)
    }

    @Test
    fun `first send remains available with an assistant before a session exists`() {
        val uncreated = catalog.copy(settings = PetSettings(binding = draftBinding), sessions = emptyList())
        assertEquals(draftBinding, uncreated.binding)
        assertNull(uncreated.session)
    }

    @Test
    fun `accepted first send clears its draft and leaves other session drafts alone`() {
        val drafts = mapOf(draftBinding to "原指令", other to "其他草稿")
        assertEquals(mapOf(other to "其他草稿"), afterPetSend(drafts, draftBinding, "原指令"))
    }

    @Test
    fun `edits made during the first send stay with the active binding`() {
        val drafts = mapOf(draftBinding to "我又补了两句话", other to "其他草稿")
        assertEquals(drafts, afterPetSend(drafts, draftBinding, "原指令"))
    }

    @Test
    fun `an assistant reuses only its own session in the same process`() = runTest {
        val process = PetProcessSessions()
        val session = catalog.sessions.single()
        val otherAssistant = PetBinding(other.assistantId, null)
        val otherSession = session.copy(id = requireNotNull(other.sessionId), assistantId = other.assistantId)
        val existing = listOf(session, otherSession).associateBy(ChatSession::id)
        assertEquals(draftBinding, process.resolve(draftBinding, existing::get))
        process.accepted(draftBinding, session.id)
        process.accepted(otherAssistant, otherSession.id)
        assertEquals(accepted, process.resolve(draftBinding, existing::get))
        assertEquals(other, process.resolve(otherAssistant, existing::get))
        assertEquals(draftBinding, PetProcessSessions().resolve(draftBinding, existing::get))
        assertEquals(draftBinding, process.resolve(draftBinding) { null })
    }

    @Test
    fun `a fixed session survives a new process without becoming the assistant session`() = runTest {
        val process = PetProcessSessions()
        process.accepted(accepted, requireNotNull(accepted.sessionId))
        assertEquals(draftBinding, process.resolve(draftBinding) { error("Unexpected cached session") })
        assertEquals(accepted, PetProcessSessions().resolve(accepted) { error("Unexpected cache lookup") })
    }

    @Test
    fun `transcription adds a new line while preserving Chinese draft whitespace`() {
        assertEquals("手打内容  \n转写内容", appendPetTranscript("手打内容  ", " 转写内容 "))
        assertEquals("手打内容\n转写内容", appendPetTranscript("手打内容\n", "转写内容"))
        assertEquals("转写内容", appendPetTranscript("", "转写内容"))
    }
}
