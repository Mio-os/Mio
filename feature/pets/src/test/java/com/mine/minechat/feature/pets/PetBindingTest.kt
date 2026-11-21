package com.mine.minechat.feature.pets

import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.ChatSession
import com.mine.minechat.core.model.PetBinding
import com.mine.minechat.core.model.PetSettings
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
        assertEquals(mapOf(other to "其他草稿"), afterPetSend(drafts, draftBinding, accepted, "原指令"))
    }

    @Test
    fun `edits made during the first send move onto the accepted session`() {
        val drafts = mapOf(draftBinding to "我又补了两句话", other to "其他草稿")
        val expected = mapOf(accepted to "我又补了两句话", other to "其他草稿")
        assertEquals(expected, afterPetSend(drafts, draftBinding, accepted, "原指令"))
    }

    @Test
    fun `transcription adds a new line while preserving Chinese draft whitespace`() {
        assertEquals("手打内容  \n转写内容", appendPetTranscript("手打内容  ", " 转写内容 "))
        assertEquals("手打内容\n转写内容", appendPetTranscript("手打内容\n", "转写内容"))
        assertEquals("转写内容", appendPetTranscript("", "转写内容"))
    }
}
