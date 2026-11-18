package com.mine.minechat.core.domain.assistant

import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.MemoryRepository
import com.mine.minechat.core.domain.repository.SelectionStore
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.tool.TodoListStore
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.ChatSession
import com.mine.minechat.core.model.Schedule
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.MemoryCategory
import com.mine.minechat.core.model.MemoryConsolidationRun
import com.mine.minechat.core.model.MemoryFile
import com.mine.minechat.core.model.MemoryScope
import com.mine.minechat.core.model.MemoryWriteResult
import com.mine.minechat.core.model.StartupSnapshot
import com.mine.minechat.core.model.TodoItem
import com.mine.minechat.core.model.TodoStatus
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

// [AssistantDeletion] 删助手级联契约测试：级联清理、清理失败不阻断主链、删中选中时指针回落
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
    override suspend fun assistantConfig(id: String): SessionConfig = SessionConfig()
    override suspend fun updateAssistantConfig(id: String, transform: (SessionConfig) -> SessionConfig) = Unit
    }

    // 只实现删除口（可注毒失败），其余成员本测试不触达，触达即抛。
    private class FakeMemoryRepo : MemoryRepository {
        val deletedScopes = mutableListOf<MemoryScope>()
        val deletedSessions = mutableListOf<String>()
        val clearedRunScopes = mutableListOf<MemoryScope>()
        var failScopeDelete = false
        override suspend fun deleteScopeFiles(scope: MemoryScope) {
            if (failScopeDelete) throw IOException("清理失败")
            deletedScopes += scope
        }
        override fun filesFlow(scope: MemoryScope): Flow<List<MemoryFile>> = TODO()
        override suspend fun getFiles(scope: MemoryScope): List<MemoryFile> = TODO()
        override suspend fun getFile(scope: MemoryScope, category: MemoryCategory, name: String): MemoryFile? = TODO()
        override suspend fun writeFile(
            scope: MemoryScope, category: MemoryCategory, name: String, content: String, ifVersion: String?,
        ): MemoryWriteResult = TODO()
        override suspend fun replaceInFile(
            scope: MemoryScope, category: MemoryCategory, name: String,
            oldStr: String, newStr: String, ifVersion: String?,
        ): MemoryWriteResult = TODO()
        override suspend fun appendToFile(
            scope: MemoryScope, category: MemoryCategory, name: String, line: String, ifVersion: String?,
        ): MemoryWriteResult = TODO()
        override suspend fun deleteFile(
            scope: MemoryScope, category: MemoryCategory, name: String, ifVersion: String?,
        ): MemoryWriteResult = TODO()
        override suspend fun updateFileFields(
            scope: MemoryScope, category: MemoryCategory, name: String,
            newName: String, description: String, aliases: List<String>, body: String,
        ): MemoryWriteResult = TODO()
        override suspend fun setPinned(
            scope: MemoryScope, category: MemoryCategory, name: String, pinned: Boolean,
        ): Unit = TODO()
        override suspend fun reorder(
            scope: MemoryScope, category: MemoryCategory, orderedNames: List<String>,
        ): Unit = TODO()
        override suspend fun deleteSessionMemory(sessionId: String) { deletedSessions += sessionId }
        override suspend fun deleteGlobalProgressByMessages(messageIds: List<String>): Unit = TODO()
        override fun runsFlow(scope: MemoryScope): Flow<List<MemoryConsolidationRun>> = TODO()
        override suspend fun clearRuns(scope: MemoryScope) { clearedRunScopes += scope }
    }

    // 只实现 deleteByAnchor（记录调用），其余成员本测试不触达，触达即抛。
    private class FakeAutomationRepo : com.mine.minechat.core.domain.repository.AutomationRepository {
        override suspend fun copyTask(id: String, title: String) = error("Unused by this test")

        override fun observeConfigBase(anchorType: String, anchorId: String) = error("Unused by this test")
        override suspend fun createWithBindings(
            task: com.mine.minechat.core.model.AutomationTask, overrides: com.mine.minechat.core.model.AgentConfigOverrides,
            sessionAssistantId: String?,
        ) = error("Unused by this test")
        override suspend fun setScope(id: String, target: com.mine.minechat.core.model.AutomationTarget) = error("Unused by this test")
        override suspend fun claimRounds(task: com.mine.minechat.core.model.AutomationTask, sessionId: String, turns: List<Long>, threshold: Int): Boolean = error("Unexpected rounds claim")
        override suspend fun advanceSchedule(task: com.mine.minechat.core.model.AutomationTask, nextFireAt: Long?, firedAt: Long?): Boolean = error("Unexpected schedule advance")

        val deletedAnchors = mutableListOf<String>()
        override val tasks: Flow<List<com.mine.minechat.core.model.AutomationTask>> get() = TODO()
        override suspend fun getById(id: String): com.mine.minechat.core.model.AutomationTask? = TODO()
        override suspend fun upsert(task: com.mine.minechat.core.model.AutomationTask) { TODO() }
        override suspend fun delete(id: String) { TODO() }
        override fun runsOf(taskId: String): Flow<List<com.mine.minechat.core.model.AutomationRun>> = TODO()
        override suspend fun recordRun(run: com.mine.minechat.core.model.AutomationRun) { TODO() }
        override suspend fun clearRuns(taskId: String) { TODO() }
        override suspend fun deleteByAnchor(anchorId: String) { deletedAnchors += anchorId }
        override suspend fun sweepRuns(cutoff: Long) { TODO() }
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
        override fun observeByAssistant(assistantId: String): Flow<List<ChatSession>> =
            MutableStateFlow(rows.values.filter { it.assistantId == assistantId })
        override fun observeChildren(parentSessionId: String): Flow<List<ChatSession>> =
            MutableStateFlow(rows.values.filter { it.parentSessionId == parentSessionId })
        override fun observeMainSessions(): Flow<List<ChatSession>> = MutableStateFlow(emptyList())
        override fun observeMemorySessions(parentSessionId: String?): Flow<List<ChatSession>> = MutableStateFlow(emptyList())
        override fun observeMemorySessionsOfAssistant(assistantId: String): Flow<List<ChatSession>> = MutableStateFlow(emptyList())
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
        override suspend fun delete(id: String) { rows.remove(id) }
        override suspend fun delete(ids: List<String>) { ids.forEach { rows.remove(it) } }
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
        Assistant(id = id, name = "助手$id", avatar = "", modelId = "")

    // 装配用例，持有 selection 供断言读 currentAssistantId。
    private fun build(
        assistants: FakeAssistantRepo,
        memory: FakeMemoryRepo,
        sessions: FakeSessions = FakeSessions(),
        automation: FakeAutomationRepo = FakeAutomationRepo(),
        todos: TodoListStore = TodoListStore(),
        selectedId: String,
    ): Pair<AssistantDeletion, ChatSelection> {
        val selection = ChatSelection(FakeStore(StartupSnapshot(assistantId = selectedId)), sessions)
        return AssistantDeletion(assistants, memory, sessions, automation, todos, selection) to selection
    }

    @Test
    fun `delete cascades memory cleanup and selection fallback to first remaining`() = runBlocking {
        val assistants = FakeAssistantRepo()
        assistants.upsert(assistant("a1"))
        assistants.upsert(assistant("a2"))
        val memory = FakeMemoryRepo()
        val (deletion, selection) = build(assistants, memory, selectedId = "a2")

        deletion.delete("a2")

        assertNull(assistants.getById("a2"))
        assertEquals(listOf(MemoryScope.assistant("a2")), memory.deletedScopes)
        // 删的是当前选中 → 完整切到剩余第一个（指针不悬空）
        assertEquals("a1", selection.currentAssistantId.value)
    }

    @Test
    fun `deleting unselected assistant keeps current selection`() = runBlocking {
        val assistants = FakeAssistantRepo()
        assistants.upsert(assistant("a1"))
        assistants.upsert(assistant("a2"))
        val memory = FakeMemoryRepo()
        val (deletion, selection) = build(assistants, memory, selectedId = "a1")

        deletion.delete("a2")

        assertNull(assistants.getById("a2"))
        assertEquals(listOf(MemoryScope.assistant("a2")), memory.deletedScopes)
        assertEquals("a1", selection.currentAssistantId.value)
    }

    @Test
    fun `memory cleanup failure does not block deletion or fallback`() = runBlocking {
        val assistants = FakeAssistantRepo()
        assistants.upsert(assistant("a1"))
        assistants.upsert(assistant("a2"))
        val memory = FakeMemoryRepo()
        memory.failScopeDelete = true
        val (deletion, selection) = build(assistants, memory, selectedId = "a2")

        deletion.delete("a2") // runCatching 吞掉 IOException，主链完成

        assertNull(assistants.getById("a2"))
        assertTrue(memory.deletedScopes.isEmpty())
        assertEquals("a1", selection.currentAssistantId.value)
    }

    @Test
    fun `no fallback leaves pointer for cold start`() = runBlocking {
        val assistants = FakeAssistantRepo()
        assistants.upsert(assistant("a2"))
        val memory = FakeMemoryRepo()
        val (deletion, selection) = build(assistants, memory, selectedId = "a2")

        deletion.delete("a2")

        assertNull(assistants.getById("a2"))
        assertEquals(listOf(MemoryScope.assistant("a2")), memory.deletedScopes)
        // 无回落（正常不可达：内置助手不可删）→ 指针原位留待冷启兜底
        assertEquals("a2", selection.currentAssistantId.value)
    }

    @Test
    fun `deleting assistant purges session-scoped artifacts of its own sessions only`() = runBlocking {
        val assistants = FakeAssistantRepo()
        assistants.upsert(assistant("a1"))
        assistants.upsert(assistant("a2"))
        val memory = FakeMemoryRepo()
        val sessions = FakeSessions()
        sessions.upsert(ChatSession(id = "s1", title = "甲", assistantId = "a2"))
        sessions.upsert(ChatSession(id = "s2", title = "乙", assistantId = "a2"))
        sessions.upsert(ChatSession(id = "s3", title = "别人的", assistantId = "a1"))
        val automation = FakeAutomationRepo()
        val todos = TodoListStore()
        todos.replace("s1", listOf(TodoItem("买牛奶", TodoStatus.PENDING)))
        val (deletion, _) = build(assistants, memory, sessions, automation, todos, selectedId = "a1")

        deletion.delete("a2")

        // 会话级附属四件逐会话补删，且只动 a2 名下的（s3 不受牵连）
        assertEquals(listOf("s1", "s2"), memory.deletedSessions)
        assertEquals(listOf(MemoryScope.session("s1"), MemoryScope.session("s2")), memory.clearedRunScopes)
        assertEquals(listOf("s1", "s2"), automation.deletedAnchors)
        assertTrue(todos.list("s1").value.isEmpty(), "任务清单随会话删除清空")
        // 别人的会话与记忆原封不动
        assertEquals("s3", sessions.getById("s3")?.id)
    }
}
