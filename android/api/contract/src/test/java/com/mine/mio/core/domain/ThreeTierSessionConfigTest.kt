package com.mine.mio.core.domain

import com.mine.mio.core.domain.repository.ConfigRepository
import com.mine.mio.core.domain.repository.SelectionStore
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.session.SessionConfigAccess
import com.mine.mio.core.domain.session.SessionConfigOwner
import com.mine.mio.core.model.BUILTIN_PRESET_ID
import com.mine.mio.core.model.ChatSession
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.StartupSnapshot
import com.mine.mio.core.model.WorkspaceConfig
import com.mine.mio.core.model.applySparsePatch
import com.mine.mio.core.model.sanitizeSessionConfigPatch
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ThreeTierSessionConfigTest {

    private class FakeConfigRepo : ConfigRepository {
        val globalFlow = MutableStateFlow(SessionConfig())
        val wsOverrides = MutableStateFlow<Map<String, JsonObject>>(emptyMap())
        var globalUpdateCalls = 0

        override fun observeGlobal(): Flow<SessionConfig> = globalFlow
        override suspend fun global(): SessionConfig = globalFlow.value
        override suspend fun updateGlobal(transform: (SessionConfig) -> SessionConfig) {
            globalUpdateCalls += 1
            globalFlow.value = transform(globalFlow.value)
        }

        override fun observeWorkspaceConfig(workspaceId: String): Flow<WorkspaceConfig> {
            val ws = workspaceId.trim().ifBlank { "default" }
            return combine(globalFlow, wsOverrides) { g, map ->
                val ov = map[ws] ?: JsonObject(emptyMap())
                WorkspaceConfig(effective = g.applySparsePatch(ov).copy(workspaceId = ws), overrides = ov)
            }
        }

        override suspend fun workspaceConfig(workspaceId: String): WorkspaceConfig {
            val ws = workspaceId.trim().ifBlank { "default" }
            val ov = wsOverrides.value[ws] ?: JsonObject(emptyMap())
            return WorkspaceConfig(effective = globalFlow.value.applySparsePatch(ov).copy(workspaceId = ws), overrides = ov)
        }

        override suspend fun updateWorkspaceConfig(workspaceId: String, patch: JsonObject): WorkspaceConfig {
            val ws = workspaceId.trim().ifBlank { "default" }
            val clean = sanitizeSessionConfigPatch(patch, allowWorkspaceId = false)
            val cur = (wsOverrides.value[ws] ?: JsonObject(emptyMap())).toMutableMap()
            for ((k, v) in clean) {
                if (v is JsonNull) cur.remove(k) else cur[k] = v
            }
            wsOverrides.value = wsOverrides.value + (ws to JsonObject(cur))
            return workspaceConfig(ws)
        }
    }

    private class StubSelectionStore : SelectionStore {
        override val modelId: Flow<String> = flowOf("")
        override val assistantId: Flow<String> = flowOf("")
        override val sessionId: Flow<String> = flowOf("")
        override suspend fun setModelId(id: String) {}
        override suspend fun setAssistantId(id: String) {}
        override suspend fun setSessionId(id: String) {}
        override suspend fun setAssistantAndSession(assistantId: String, sessionId: String) {}
        override fun startupSnapshot(): StartupSnapshot = StartupSnapshot()
        override fun syncStartupMirror(snapshot: StartupSnapshot) {}
    }

    private class StubSessionRepo : SessionRepository {
        private val store = MutableStateFlow<Map<String, ChatSession>>(emptyMap())
        override fun observeMainSessions(): Flow<List<ChatSession>> = store.map { it.values.toList() }
        override fun observeByAssistant(assistantId: String): Flow<List<ChatSession>> = flowOf(emptyList())
        override fun observeChildren(parentSessionId: String): Flow<List<ChatSession>> = flowOf(emptyList())
        override suspend fun sessionIdsOfAssistant(assistantId: String): List<String> = emptyList()
        override suspend fun mainSessionIds(): List<String> = store.value.keys.toList()
        override suspend fun getById(id: String): ChatSession? = store.value[id]
        override fun observeById(id: String): Flow<ChatSession?> = store.map { it[id] }
        override suspend fun latestWithMessages(assistantId: String): ChatSession? = null
        override suspend fun upsert(session: ChatSession) { store.value = store.value + (session.id to session) }
        override suspend fun createSession(session: ChatSession, initialize: (SessionConfig) -> SessionConfig): ChatSession {
            val created = session.copy(config = initialize(session.config ?: SessionConfig()))
            upsert(created)
            return created
        }
        override suspend fun updateConfig(sessionId: String, transform: (SessionConfig?) -> SessionConfig) {
            val cur = store.value[sessionId] ?: return
            upsert(cur.copy(config = transform(cur.config)))
        }
        override suspend fun resetConfigToGlobal(sessionId: String) {}
        override suspend fun delete(id: String) { store.value = store.value - id }
        override suspend fun delete(ids: List<String>) { store.value = store.value - ids.toSet() }
        override suspend fun setPinned(id: String, pinned: Boolean) {}
        override suspend fun setPinned(ids: List<String>, pinned: Boolean) {}
        override suspend fun rename(id: String, title: String) {}
        override suspend fun setAssistant(id: String, assistantId: String?) {}
        override suspend fun touch(id: String) {}
        override suspend fun sweepOrphanChildren() {}
        override suspend fun sweepDerivedSessions(cutoff: Long): Int = 0
        override suspend fun sweepEmptySessions(keep: Collection<String>, graceMs: Long) {}
    }

    @Test
    fun unsentDraftEditsNeverMutateGlobalAndAreIsolatedAcrossWorkspaces() = runBlocking {
        val configs = FakeConfigRepo()
        val sessions = StubSessionRepo()
        val selection = ChatSelection(StubSelectionStore(), sessions)
        val access = SessionConfigAccess(sessions, configs, selection)

        // 1. WS1 空白草稿勾选 4 个工具 → 绝不触发 updateGlobal，也不污染 WS2
        val ws1Owner = SessionConfigOwner(sessionId = null, workspaceId = "default")
        access.update(ws1Owner) { it.copy(localTools = listOf("workspace", "skill", "browser", "search")) }
        assertEquals(0, configs.globalUpdateCalls)
        assertEquals(emptyList<String>(), configs.global().localTools)
        assertEquals(listOf("workspace", "skill", "browser", "search"), access.observe(ws1Owner).first()?.localTools)

        // 2. 切到 WS2 新建会话 → 0 工具泄露！
        val ws2Owner = SessionConfigOwner(sessionId = null, workspaceId = "ws-2")
        assertEquals(emptyList<String>(), access.observe(ws2Owner).first()?.localTools)
        assertEquals(0, access.observeDraftPatch(ws2Owner).first().size)

        // 3. 在 WS2 草稿中启用工具并一键「设为工作区默认」→ 只写 WS2，不碰 GLOBAL 与 WS1
        access.update(ws2Owner) { it.copy(localTools = listOf("workspace"), sandboxMode = "strict") }
        assertEquals(2, access.observeDraftPatch(ws2Owner).first().size)
        assertTrue(access.promoteDraftToWorkspaceDefault(ws2Owner))
        assertEquals(0, configs.globalUpdateCalls)
        assertEquals(0, access.observeDraftPatch(ws2Owner).first().size)
        assertEquals(listOf("workspace"), configs.workspaceConfig("ws-2").effective.localTools)
        assertEquals("strict", configs.workspaceConfig("ws-2").effective.sandboxMode)
        assertEquals(emptyList<String>(), configs.workspaceConfig("default").effective.localTools)
    }

    @Test
    fun untouchedDraftFieldsLiveSyncWithWorkspaceDefaultsPreventingStaleBlankSessionBug() = runBlocking {
        val configs = FakeConfigRepo()
        val sessions = StubSessionRepo()
        val selection = ChatSelection(StubSelectionStore(), sessions)
        val access = SessionConfigAccess(sessions, configs, selection)

        val ws2Owner = SessionConfigOwner(sessionId = null, workspaceId = "ws-2")
        assertEquals(BUILTIN_PRESET_ID, access.observe(ws2Owner).first()?.presetId)

        // 空白草稿已打开但未改 presetId；此时外部更新了 WS2 默认 presetId → 草稿实时跟随最新默认
        configs.updateWorkspaceConfig("ws-2", buildJsonObject { put("presetId", JsonPrimitive("ws2-fresh")) })
        assertEquals("ws2-fresh", access.observe(ws2Owner).first()?.presetId)
    }

    @Test
    fun sanitizeSessionConfigPatchRejectsClassBAndZeroCompressRatio() {
        val badApiKey = runCatching {
            sanitizeSessionConfigPatch(buildJsonObject { put("apiKey", JsonPrimitive("sk-x")) }, allowWorkspaceId = true)
        }
        assertFalse(badApiKey.isSuccess)

        val badZero = runCatching {
            sanitizeSessionConfigPatch(buildJsonObject { put("compressRatio", JsonPrimitive(0)) }, allowWorkspaceId = false)
        }
        assertFalse(badZero.isSuccess)

        val badWs = runCatching {
            sanitizeSessionConfigPatch(buildJsonObject { put("workspaceId", JsonPrimitive("ws-2")) }, allowWorkspaceId = false)
        }
        assertFalse(badWs.isSuccess)
    }

    @Test
    fun resetDraftToWorkspaceDefaultClearsDiscardedDraftAssistantFromChatSelection() = runBlocking {
        val configs = FakeConfigRepo()
        val sessions = StubSessionRepo()
        val selection = ChatSelection(StubSelectionStore(), sessions)
        selection.switchWorkspace("ws-2", sessionId = null, assistantId = "")
        val access = SessionConfigAccess(sessions, configs, selection)
        val owner = SessionConfigOwner(sessionId = null, workspaceId = "ws-2")

        // 模拟在空白新会话的绑定页选中临时助手 "a3"（双写 selection + draftPatch）
        selection.syncAssistantForSession("a3")
        access.update(owner) { it.copy(defaultAssistantId = "a3") }
        assertEquals("a3", selection.currentAssistantId.value)
        assertEquals("a3", access.observe(owner).first()?.defaultAssistantId)

        // 点击「恢复默认」→ 草稿与 selection.currentAssistantId 必须同步清回工作区默认（""），绝不偷发已丢弃的 a3
        access.resetToWorkspaceDefault(owner)
        assertEquals("", access.observe(owner).first()?.defaultAssistantId)
        assertEquals("", selection.currentAssistantId.value)

        // 若工作区默认配置了 "a1"，重置后必须精确对齐回 "a1"
        configs.updateWorkspaceConfig("ws-2", buildJsonObject { put("defaultAssistantId", JsonPrimitive("a1")) })
        selection.syncAssistantForSession("a3")
        access.update(owner) { it.copy(defaultAssistantId = "a3") }
        access.resetToWorkspaceDefault(owner)
        assertEquals("a1", access.observe(owner).first()?.defaultAssistantId)
        assertEquals("a1", selection.currentAssistantId.value)
    }
}
