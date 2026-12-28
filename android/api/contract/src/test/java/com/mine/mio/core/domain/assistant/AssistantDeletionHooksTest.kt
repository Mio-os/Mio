package com.mine.mio.core.domain.assistant

import com.mine.mio.core.domain.ChatSelection
import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.SelectionStore
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ChatSession
import com.mine.mio.core.model.StartupSnapshot
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// [AssistantDeletion] 可选挂载角色卡契约测试：删除助手不级联删除会话、不破坏其他会话记录。
class AssistantDeletionHooksTest {

    private class FakeAssistantRepo : AssistantRepository {
        val rows = mutableMapOf<String, Assistant>()
        private val flow = MutableStateFlow<List<Assistant>>(emptyList())
        override val assistants: Flow<List<Assistant>> = flow
        override fun assistantsSnapshot(): List<Assistant> = rows.values.toList()
        override suspend fun assistantsNow(): List<Assistant> = rows.values.toList()
        override suspend fun getById(id: String): Assistant? = rows[id]
        override suspend fun upsert(assistant: Assistant) {
            rows[assistant.id] = assistant
            flow.value = rows.values.toList()
        }
        override suspend fun delete(id: String) {
            rows.remove(id)
            flow.value = rows.values.toList()
        }
        override suspend fun copy(id: String): Assistant? = null
    }

    private class FakeSessions : SessionRepository {
        val rows = mutableMapOf<String, ChatSession>()
        val deletedIds = mutableListOf<String>()
        override fun observeByAssistant(assistantId: String): Flow<List<ChatSession>> =
            MutableStateFlow(rows.values.filter { it.assistantId == assistantId })
        override fun observeChildren(parentSessionId: String): Flow<List<ChatSession>> =
            MutableStateFlow(rows.values.filter { it.parentSessionId == parentSessionId })
        override fun observeMainSessions(): Flow<List<ChatSession>> = MutableStateFlow(emptyList())
        override suspend fun mainSessionIds(): List<String> = emptyList()
        override suspend fun sessionIdsOfAssistant(assistantId: String): List<String> =
            rows.values.filter { it.assistantId == assistantId }.map { it.id }
        override suspend fun getById(id: String): ChatSession? = rows[id]
        override fun observeById(id: String): Flow<ChatSession?> = MutableStateFlow(rows[id])
        override suspend fun latestWithMessages(assistantId: String): ChatSession? = null
        override suspend fun upsert(session: ChatSession) { rows[session.id] = session }
        override suspend fun updateConfig(
            sessionId: String, transform: (com.mine.mio.core.model.SessionConfig?) -> com.mine.mio.core.model.SessionConfig,
        ) = Unit
        override suspend fun delete(id: String) {
            deletedIds += id
            rows.remove(id)
        }
        override suspend fun delete(ids: List<String>) {
            deletedIds += ids
            ids.forEach { rows.remove(it) }
        }
        override suspend fun setPinned(id: String, pinned: Boolean) = Unit
        override suspend fun setPinned(ids: List<String>, pinned: Boolean) = Unit
        override suspend fun rename(id: String, title: String) = Unit
        override suspend fun touch(id: String) = Unit
        override suspend fun sweepOrphanChildren() = Unit
        override suspend fun sweepDerivedSessions(cutoff: Long): Int = 0
        override suspend fun sweepEmptySessions(keep: Collection<String>, graceMs: Long) = Unit
    }

    private class FakeStore : SelectionStore {
        private val assistant = MutableStateFlow("a1")
        private val session = MutableStateFlow("")
        private val model = MutableStateFlow("")
        override val modelId: Flow<String> = model
        override val assistantId: Flow<String> = assistant
        override val sessionId: Flow<String> = session
        override suspend fun setModelId(id: String) { model.value = id }
        override suspend fun setAssistantId(id: String) { assistant.value = id }
        override suspend fun setSessionId(id: String) { session.value = id }
        override suspend fun setAssistantAndSession(assistantId: String, sessionId: String) {
            assistant.value = assistantId
            session.value = sessionId
        }
        override fun startupSnapshot(): StartupSnapshot = StartupSnapshot(assistantId = "a1")
        override fun syncStartupMirror(snapshot: StartupSnapshot) = Unit
    }

    private fun assistant(id: String) = Assistant(id = id, name = "助手$id", avatar = "")

    @Test
    fun `deleting assistant removes only the assistant and never calls session delete`() = runBlocking {
        val assistants = FakeAssistantRepo()
        assistants.upsert(assistant("a1"))
        assistants.upsert(assistant("a2"))
        val sessions = FakeSessions()
        sessions.upsert(ChatSession(id = "s1", title = "甲", assistantId = "a2"))
        val selection = ChatSelection(FakeStore(), sessions)
        val deletion = AssistantDeletion(assistants, selection)

        deletion.delete("a2")

        assertNull(assistants.getById("a2"))
        assertTrue(sessions.deletedIds.isEmpty())
        assertEquals("s1", sessions.getById("s1")?.id)
        assertEquals("a1", selection.currentAssistantId.value)
    }

    @Test
    fun `deleting currently mounted assistant falls back while keeping existing session intact`() = runBlocking {
        val assistants = FakeAssistantRepo()
        assistants.upsert(assistant("a1"))
        assistants.upsert(assistant("a2"))
        val sessions = FakeSessions()
        sessions.upsert(ChatSession(id = "s9", title = "乙", assistantId = "a2"))
        val store = FakeStore().apply { setAssistantId("a2") }
        val selection = ChatSelection(store, sessions)
        val deletion = AssistantDeletion(assistants, selection)

        deletion.delete("a2")

        assertNull(assistants.getById("a2"))
        assertTrue(sessions.deletedIds.isEmpty())
        assertEquals("s9", sessions.getById("s9")?.id)
        assertEquals("a1", selection.currentAssistantId.value)
    }
}
