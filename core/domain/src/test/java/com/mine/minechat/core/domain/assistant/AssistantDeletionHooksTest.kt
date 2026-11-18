package com.mine.minechat.core.domain.assistant

import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.MemoryRepository
import com.mine.minechat.core.domain.repository.SelectionStore
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.ChatSession
import com.mine.minechat.core.model.MemoryScope
import com.mine.minechat.core.model.StartupSnapshot
import com.mine.minechat.core.domain.tool.TodoListStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// [AssistantDeletion] G2 内核钩子契约测试（自 AssistantDeletionTest 拆出守 300 硬门）：
// 级联前取消在飞（cancel+join）、级联后 forget——顺序镜像 feature:chat SessionDeletion；
// 无钩子装配 = 旧语义不变。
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
        override suspend fun assistantConfig(id: String): com.mine.minechat.core.model.SessionConfig =
            com.mine.minechat.core.model.SessionConfig()
        override suspend fun updateAssistantConfig(
            id: String,
            transform: (com.mine.minechat.core.model.SessionConfig) -> com.mine.minechat.core.model.SessionConfig,
        ) = Unit
    }

    // 内存级最小 fake：删除三口全部记调，其余不触达即抛。
    private class FakeMemoryRepo : MemoryRepository {
        val deletedScopes = mutableListOf<MemoryScope>()
        override suspend fun deleteScopeFiles(scope: MemoryScope) { deletedScopes += scope }
        override fun filesFlow(scope: MemoryScope) = TODO()
        override suspend fun getFiles(scope: MemoryScope) = TODO()
        override suspend fun getFile(
            scope: MemoryScope, category: com.mine.minechat.core.model.MemoryCategory, name: String,
        ) = TODO()
        override suspend fun writeFile(
            scope: MemoryScope, category: com.mine.minechat.core.model.MemoryCategory, name: String,
            content: String, ifVersion: String?,
        ) = TODO()
        override suspend fun replaceInFile(
            scope: MemoryScope, category: com.mine.minechat.core.model.MemoryCategory, name: String,
            oldStr: String, newStr: String, ifVersion: String?,
        ) = TODO()
        override suspend fun appendToFile(
            scope: MemoryScope, category: com.mine.minechat.core.model.MemoryCategory, name: String,
            line: String, ifVersion: String?,
        ) = TODO()
        override suspend fun deleteFile(
            scope: MemoryScope, category: com.mine.minechat.core.model.MemoryCategory, name: String,
            ifVersion: String?,
        ) = TODO()
        override suspend fun updateFileFields(
            scope: MemoryScope, category: com.mine.minechat.core.model.MemoryCategory, name: String,
            newName: String, description: String, aliases: List<String>, body: String,
        ) = TODO()
        override suspend fun setPinned(
            scope: MemoryScope, category: com.mine.minechat.core.model.MemoryCategory, name: String,
            pinned: Boolean,
        ) = TODO()
        override suspend fun reorder(
            scope: MemoryScope, category: com.mine.minechat.core.model.MemoryCategory, orderedNames: List<String>,
        ) = TODO()
        override suspend fun deleteSessionMemory(sessionId: String) = Unit
        override suspend fun deleteGlobalProgressByMessages(messageIds: List<String>) = TODO()
        override fun runsFlow(scope: MemoryScope) = TODO()
        override suspend fun clearRuns(scope: MemoryScope) = Unit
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
        override suspend fun updateConfig(
            sessionId: String, transform: (com.mine.minechat.core.model.SessionConfig?) -> com.mine.minechat.core.model.SessionConfig,
        ) = Unit
        override suspend fun delete(id: String) { rows.remove(id) }
        override suspend fun delete(ids: List<String>) { ids.forEach { rows.remove(it) } }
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

        override val tasks: Flow<List<com.mine.minechat.core.model.AutomationTask>> get() = TODO()
        override suspend fun getById(id: String): com.mine.minechat.core.model.AutomationTask? = TODO()
        override suspend fun upsert(task: com.mine.minechat.core.model.AutomationTask) = TODO()
        override suspend fun delete(id: String) = TODO()
        override fun runsOf(taskId: String): Flow<List<com.mine.minechat.core.model.AutomationRun>> = TODO()
        override suspend fun recordRun(run: com.mine.minechat.core.model.AutomationRun) = TODO()
        override suspend fun clearRuns(taskId: String) = TODO()
        override suspend fun deleteByAnchor(anchorId: String) = Unit
        override suspend fun sweepRuns(cutoff: Long) = TODO()
    }

    private fun assistant(id: String) = Assistant(id = id, name = "助手$id", avatar = "", modelId = "")

    @Test
    fun `kernel hooks fire in order — cancel-and-join before cascade, forget after`() = runBlocking {
        val assistants = FakeAssistantRepo()
        assistants.upsert(assistant("a1"))
        assistants.upsert(assistant("a2"))
        val sessions = FakeSessions()
        sessions.upsert(ChatSession(id = "s1", title = "甲", assistantId = "a2"))
        val events = mutableListOf<String>()
        val selection = ChatSelection(FakeStore(), sessions)
        val deletion = AssistantDeletion(
            assistants, FakeMemoryRepo(), sessions, FakeAutomationRepo(), TodoListStore(), selection,
            withCascadeStopped = { ids, cascade ->
                events += "before:$ids"
                // 钩子必须先于助手行删除（此时 FK 还在——正是取消在飞的意义所在）
                assertTrue(assistants.getById("a2") != null, "取消钩子须在级联删除之前")
                cascade()
                events += "after:$ids"
                // 清场钩子必须晚于级联（行已删，内核状态才不至于为已删会话续跑空轮）
                assertNull(assistants.getById("a2"), "清场钩子须在级联删除之后")
            },
        )

        deletion.delete("a2")

        assertEquals(listOf("before:[s1]", "after:[s1]"), events, "双钩子按「取消 → 级联 → forget」顺序各一次")
    }

    @Test
    fun `hooks absent keeps legacy semantics (no kernel wiring, tests and bare assemblies)`() = runBlocking {
        val assistants = FakeAssistantRepo()
        assistants.upsert(assistant("a1"))
        assistants.upsert(assistant("a2"))
        val memory = FakeMemoryRepo()
        val sessions = FakeSessions()
        sessions.upsert(ChatSession(id = "s9", title = "乙", assistantId = "a2"))
        val deletion = AssistantDeletion(
            assistants, memory, sessions, FakeAutomationRepo(), TodoListStore(), ChatSelection(FakeStore(), sessions),
        )

        deletion.delete("a2") // 无钩子 = 旧语义，主链照常完成

        assertNull(assistants.getById("a2"))
        assertEquals(listOf(MemoryScope.assistant("a2")), memory.deletedScopes)
    }
}
