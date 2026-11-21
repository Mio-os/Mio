package com.mine.minechat.core.agent.orchestrate

import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.session.SessionResolution
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.ChatSession
import com.mine.minechat.core.model.RunMode
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.SessionType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// 会话任务解析单测（服务化方案 T9.1）：显式优先 / 回退会话归属 / 两类失败原因。
class SessionTaskResolverTest {

    @Test
    fun `记忆沉淀续聊使用原预设而不会重跑继承的父流程`() = runTest {
        val inherited = SessionConfig(presetId = "memory-preset", runMode = RunMode.FLOW, flowId = "parent-flow")
        val sessions = FakeSessions().apply {
            rows["memory"] = session("memory", "a1").copy(sessionType = SessionType.SUBAGENT, config = inherited, dispatchedByAutomation = true)
            rows["tool-child"] = session("tool-child", "a1").copy(sessionType = SessionType.SUBAGENT, config = inherited)
            rows["main"] = session("main", "a1").copy(config = inherited)
        }
        val assistants = FakeAssistants().apply { rows["a1"] = assistant("a1") }
        val resolver = SessionTaskResolverImpl(sessions, assistants)
        val memory = resolver.resolve("memory") as SessionResolution.Resolved
        val main = resolver.resolve("main") as SessionResolution.Resolved

        assertEquals(inherited.copy(runMode = RunMode.FREE), memory.session.config)
        assertEquals(inherited, main.session.config)
        assertEquals(inherited, (resolver.resolve("tool-child") as SessionResolution.Resolved).session.config)
        assertEquals(inherited, sessions.rows["memory"]?.config)
    }

    private class FakeSessions : SessionRepository {
        val rows = mutableMapOf<String, ChatSession>()
        override fun observeByAssistant(assistantId: String): Flow<List<ChatSession>> =
            MutableStateFlow(rows.values.filter { it.assistantId == assistantId })
        override fun observeChildren(parentSessionId: String): Flow<List<ChatSession>> = MutableStateFlow(emptyList())
        override fun observeMainSessions(): Flow<List<ChatSession>> = MutableStateFlow(emptyList())
        override suspend fun mainSessionIds(): List<String> = emptyList()
        override suspend fun sessionIdsOfAssistant(assistantId: String): List<String> = emptyList()
        override suspend fun getById(id: String): ChatSession? = rows[id]
        override fun observeById(id: String): Flow<ChatSession?> = MutableStateFlow(rows[id])
        override suspend fun latestWithMessages(assistantId: String): ChatSession? = null
        override suspend fun upsert(session: ChatSession) { rows[session.id] = session }
        override suspend fun updateConfig(sessionId: String, transform: (SessionConfig?) -> SessionConfig) = Unit
        override suspend fun delete(id: String) { rows.remove(id) }
        override suspend fun delete(ids: List<String>) = ids.forEach { rows.remove(it) }
        override suspend fun setPinned(id: String, pinned: Boolean) = Unit
        override suspend fun setPinned(ids: List<String>, pinned: Boolean) = Unit
        override suspend fun rename(id: String, title: String) = Unit
        override suspend fun touch(id: String) = Unit
        override suspend fun sweepOrphanChildren() = Unit
        override suspend fun sweepDerivedSessions(cutoff: Long): Int = 0
        override suspend fun sweepEmptySessions(keep: Collection<String>, graceMs: Long) = Unit
    }

    private class FakeAssistants : AssistantRepository {
        val rows = mutableMapOf<String, Assistant>()
        override val assistants: Flow<List<Assistant>> = MutableStateFlow(emptyList())
        override fun assistantsSnapshot(): List<Assistant> = emptyList()
        override suspend fun assistantsNow(): List<Assistant> = rows.values.toList()
        override suspend fun getById(id: String): Assistant? = rows[id]
        override suspend fun upsert(assistant: Assistant) { rows[assistant.id] = assistant }
        override suspend fun delete(id: String) { rows.remove(id) }
        override suspend fun copy(id: String): Assistant? = null
        override suspend fun assistantConfig(id: String): SessionConfig = SessionConfig()
        override suspend fun updateAssistantConfig(id: String, transform: (SessionConfig) -> SessionConfig) = Unit
    }

    private fun session(id: String, assistantId: String) =
        ChatSession(id = id, title = "会话$id", assistantId = assistantId)

    private fun assistant(id: String) =
        Assistant(id = id, name = "助手$id", avatar = "", modelId = "")

    @Test
    fun `显式 assistantId 命中：不读会话归属`() = runTest {
        val sessions = FakeSessions().apply { rows["s1"] = session("s1", "归属者") }
        val assistants = FakeAssistants().apply { rows["显式者"] = assistant("显式者") }
        val resolver = SessionTaskResolverImpl(sessions, assistants)

        val result = resolver.resolve("s1", "显式者")

        assertTrue(result is SessionResolution.Resolved)
        result as SessionResolution.Resolved
        assertEquals("s1", result.session.id)
        assertEquals("显式者", result.assistant.id)
    }

    @Test
    fun `显式 assistantId 缺失：即使会话归属助手在场也报 ASSISTANT_MISSING`() = runTest {
        val sessions = FakeSessions().apply { rows["s1"] = session("s1", "归属者") }
        val assistants = FakeAssistants().apply { rows["归属者"] = assistant("归属者") }
        val resolver = SessionTaskResolverImpl(sessions, assistants)

        val result = resolver.resolve("s1", "不在场的")

        assertEquals(SessionResolution.Failed(SessionResolution.Reason.ASSISTANT_MISSING), result)
    }

    @Test
    fun `缺省回退会话归属的助手`() = runTest {
        val sessions = FakeSessions().apply { rows["s1"] = session("s1", "归属者") }
        val assistants = FakeAssistants().apply { rows["归属者"] = assistant("归属者") }
        val resolver = SessionTaskResolverImpl(sessions, assistants)

        val result = resolver.resolve("s1")

        assertTrue(result is SessionResolution.Resolved)
        assertEquals("归属者", (result as SessionResolution.Resolved).assistant.id)
    }

    @Test
    fun `回退后助手缺失：报 ASSISTANT_MISSING`() = runTest {
        val sessions = FakeSessions().apply { rows["s1"] = session("s1", "归属者") }
        val resolver = SessionTaskResolverImpl(sessions, FakeAssistants())

        val result = resolver.resolve("s1")

        assertEquals(SessionResolution.Failed(SessionResolution.Reason.ASSISTANT_MISSING), result)
    }

    @Test
    fun `会话缺失：报 SESSION_MISSING 且不查助手`() = runTest {
        val assistants = FakeAssistants().apply { rows["a1"] = assistant("a1") }
        val resolver = SessionTaskResolverImpl(FakeSessions(), assistants)

        val result = resolver.resolve("不存在的", "a1")

        assertEquals(SessionResolution.Failed(SessionResolution.Reason.SESSION_MISSING), result)
    }
}
