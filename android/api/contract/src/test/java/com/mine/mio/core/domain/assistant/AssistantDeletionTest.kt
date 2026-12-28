package com.mine.mio.core.domain.assistant

import com.mine.mio.core.domain.ChatSelection
import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.SelectionStore
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ChatSession
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.StartupSnapshot
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

// [AssistantDeletion] 删助手契约测试：删中选中时指针回落、无回落清空、保留全部既有会话。
class AssistantDeletionTest {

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

    private class FakeStore(private val snapshot: StartupSnapshot) : SelectionStore {
        private val model = MutableStateFlow(snapshot.modelId)
        private val assistant = MutableStateFlow(snapshot.assistantId)
        private val session = MutableStateFlow(snapshot.sessionId)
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
        override fun startupSnapshot(): StartupSnapshot = snapshot
        override fun syncStartupMirror(snapshot: StartupSnapshot) = Unit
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
        override suspend fun updateConfig(sessionId: String, transform: (SessionConfig?) -> SessionConfig) {
            rows[sessionId]?.let { rows[sessionId] = it.copy(config = transform(it.config)) }
        }
        override suspend fun delete(id: String) {
            deletedIds += id
            rows.remove(id)
        }
        override suspend fun delete(ids: List<String>) {
            deletedIds += ids
            ids.forEach { rows.remove(it) }
        }
        override suspend fun setPinned(id: String, pinned: Boolean) {
            rows[id]?.let { rows[id] = it.copy(pinned = pinned) }
        }
        override suspend fun setPinned(ids: List<String>, pinned: Boolean) = ids.forEach { setPinned(it, pinned) }
        override suspend fun rename(id: String, title: String) {
            rows[id]?.let { rows[id] = it.copy(title = title) }
        }
        override suspend fun touch(id: String) { rows[id]?.let { rows[id] = it.copy(updatedAt = 1L) } }
        override suspend fun sweepOrphanChildren() = Unit
        override suspend fun sweepDerivedSessions(cutoff: Long): Int = 0
        override suspend fun sweepEmptySessions(keep: Collection<String>, graceMs: Long) = Unit
    }

    private fun assistant(id: String) =
        Assistant(id = id, name = "助手$id", avatar = "")

    private fun build(
        assistants: FakeAssistantRepo,
        sessions: FakeSessions = FakeSessions(),
        selectedId: String,
    ): Pair<AssistantDeletion, ChatSelection> {
        val selection = ChatSelection(FakeStore(StartupSnapshot(assistantId = selectedId)), sessions)
        return AssistantDeletion(assistants, selection) to selection
    }

    @Test
    fun `delete removes assistant and falls back selection to first remaining`() = runBlocking {
        val assistants = FakeAssistantRepo()
        assistants.upsert(assistant("a1"))
        assistants.upsert(assistant("a2"))
        val (deletion, selection) = build(assistants, selectedId = "a2")

        deletion.delete("a2")

        assertNull(assistants.getById("a2"))
        assertEquals("a1", selection.currentAssistantId.value)
    }

    @Test
    fun `deleting unselected assistant keeps current selection`() = runBlocking {
        val assistants = FakeAssistantRepo()
        assistants.upsert(assistant("a1"))
        assistants.upsert(assistant("a2"))
        val (deletion, selection) = build(assistants, selectedId = "a1")

        deletion.delete("a2")

        assertNull(assistants.getById("a2"))
        assertEquals("a1", selection.currentAssistantId.value)
    }

    @Test
    fun `no fallback clears selection to unmounted`() = runBlocking {
        val assistants = FakeAssistantRepo()
        assistants.upsert(assistant("a2"))
        val (deletion, selection) = build(assistants, selectedId = "a2")

        deletion.delete("a2")

        assertNull(assistants.getById("a2"))
        assertEquals("", selection.currentAssistantId.value)
    }

    @Test
    fun `deleting assistant preserves sessions and never calls session delete`() = runBlocking {
        val assistants = FakeAssistantRepo()
        assistants.upsert(assistant("a1"))
        assistants.upsert(assistant("a2"))
        val sessions = FakeSessions()
        sessions.upsert(ChatSession(id = "s1", title = "甲", assistantId = "a2"))
        sessions.upsert(ChatSession(id = "s2", title = "乙", assistantId = "a2"))
        sessions.upsert(ChatSession(id = "s3", title = "别人的", assistantId = "a1"))
        val (deletion, _) = build(assistants, sessions, selectedId = "a1")

        deletion.delete("a2")

        assertTrue(sessions.deletedIds.isEmpty())
        assertEquals("s1", sessions.getById("s1")?.id)
        assertEquals("s2", sessions.getById("s2")?.id)
        assertEquals("s3", sessions.getById("s3")?.id)
    }
}
