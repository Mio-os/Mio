package com.mine.mio.core.domain

import com.mine.mio.core.domain.repository.SelectionStore
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.session.SessionConfigAccess
import com.mine.mio.core.domain.session.SessionConfigOwner
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ChatSession
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.StartupSnapshot
import com.mine.mio.core.model.SessionType
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals

// [ChatSelection.restoreAssistant] 让位三态契约：空指针必灌、预填可被权威值纠偏、显式意图不被盘上旧值覆盖
class ChatSelectionTest {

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
        private val rows = mutableMapOf<String, ChatSession>()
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

    private fun selection(snapshot: StartupSnapshot = StartupSnapshot(restoreLastSession = true)) =
        ChatSelection(FakeStore(snapshot), FakeSessions())

    private class FakeConfigs(initial: SessionConfig = SessionConfig()) :
        com.mine.mio.core.domain.repository.ConfigRepository {
        private val state = MutableStateFlow(initial)
        override fun observeGlobal(): Flow<SessionConfig> = state
        override suspend fun global(): SessionConfig = state.value
        override suspend fun updateGlobal(transform: (SessionConfig) -> SessionConfig) {
            state.value = transform(state.value)
        }
    }

    @Test
    fun `主聊天换会话后子会话配置仍按原路由读写`() = runBlocking {
        val sessions = FakeSessions()
        val parent = ChatSession("parent", "父会话", "assistant", config = SessionConfig(presetId = "parent-preset"))
        val child = ChatSession("child", "子会话", "assistant", parentSessionId = parent.id,
            config = SessionConfig(presetId = "child-preset"), sessionType = SessionType.SUBAGENT)
        val other = ChatSession("other", "新会话", "assistant", config = SessionConfig(presetId = "other-preset"))
        listOf(parent, child, other).forEach { sessions.upsert(it) }
        val selection = ChatSelection(FakeStore(StartupSnapshot(sessionId = parent.id, restoreLastSession = true)), sessions)
        val configs = SessionConfigAccess(sessions, FakeConfigs())
        val owner = SessionConfigOwner(child.id, child.assistantId)

        selection.restoreSession(other.id)
        assertEquals("child-preset", configs.observe(owner).first()?.presetId)
        configs.update(owner) { it.copy(localTools = listOf("knowledge")) }

        assertEquals(other.id, selection.selectedSessionId.value)
        assertEquals(listOf("knowledge"), sessions.getById(child.id)?.config?.localTools)
        assertEquals(parent, sessions.getById(parent.id))
        assertEquals(other, sessions.getById(other.id))
    }

    @Test
    fun `未建会话只写本工作区草稿不污染全局且已删除会话不回写全局`() = runBlocking {
        val sessions = FakeSessions()
        val globalConfigs = FakeConfigs(SessionConfig(presetId = "preset", compressModelId = "compress"))
        val selection = ChatSelection(FakeStore(StartupSnapshot(restoreLastSession = true)), sessions)
        selection.selectWorkspace("ws-1")
        val configs = SessionConfigAccess(sessions, globalConfigs, selection)
        val owner = SessionConfigOwner("old", "other", workspaceId = "ws-1")
        sessions.upsert(ChatSession("old", "旧会话", "owner"))

        assertEquals("preset", configs.observe(owner).first()?.presetId)
        configs.update(owner) { it.copy(knowledgeBaseId = "kb") }
        assertEquals(globalConfigs.global().copy(knowledgeBaseId = "kb", workspaceId = "ws-1"), sessions.getById("old")?.config)
        sessions.delete("old")
        configs.update(owner) { it.copy(presetId = "wrong") }
        assertEquals(null, configs.observe(owner).first())
        assertEquals("preset", globalConfigs.global().presetId)

        // 未落户新会话修改配置：仅落本工作区稀疏草稿，绝不静默篡改 GLOBAL 默认
        val draftOwner = SessionConfigOwner(null, "owner", workspaceId = "ws-1")
        configs.update(draftOwner) { it.copy(presetId = "new-draft") }
        assertEquals("new-draft", configs.observe(draftOwner).first()?.presetId)
        assertEquals("preset", globalConfigs.global().presetId)
        assertEquals(null, configs.observe(SessionConfigOwner(null, "owner", workspaceId = "ws-2")).first()?.presetId.takeIf { it == "new-draft" })
        assertEquals("preset", configs.observe(SessionConfigOwner(null, "owner", workspaceId = "ws-2")).first()?.presetId)
    }

    @Test
    fun rapidReturnToPersistedSelectionSurvivesQueuedWrites() = runBlocking {
        for (deepLink in listOf(false, true)) {
            val disk = FakeStore(StartupSnapshot(assistantId = "assistant"))
            val entered = CompletableDeferred<Unit>()
            val resume = CompletableDeferred<Unit>()
            val drained = CompletableDeferred<Unit>()
            val writes = mutableListOf<String>()
            val store = object : SelectionStore by disk {
                override suspend fun setModelId(id: String) {
                    if (id == "drained") {
                        drained.complete(Unit)
                        return
                    }
                    if (id == "in-flight") {
                        entered.complete(Unit)
                        resume.await()
                    }
                    writes += "model $id"
                    disk.setModelId(id)
                }
                override suspend fun setSessionId(id: String) {
                    writes += "session $id"
                    disk.setSessionId(id)
                }
                override suspend fun setAssistantAndSession(assistantId: String, sessionId: String) {
                    writes += "session $sessionId"
                    disk.setAssistantAndSession(assistantId, sessionId)
                }
            }
            val selection = ChatSelection(store, FakeSessions())
            fun chooseSession(id: String) {
                if (deepLink) selection.selectSessionInAssistant("assistant", id) else selection.selectSession(id)
            }
            selection.selectModel("first")
            chooseSession("first")
            selection.selectModel("in-flight")
            withTimeout(5_000) { entered.await() }
            selection.selectModel("first")
            chooseSession("other")
            chooseSession("first")
            // 重复最后的意图，只写一份同值。
            chooseSession("first")
            selection.selectModel("drained")
            resume.complete(Unit)
            withTimeout(5_000) { drained.await() }

            assertEquals("first" to "first", disk.modelId.first() to disk.sessionId.first())
            assertEquals(listOf("model first", "session first", "model in-flight", "model first",
                "session other", "session first"), writes)
        }
    }

    @Test
    fun lateInvalidationKeepsNewerSavedSessionForTheAssistant() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        val disk = FakeStore(StartupSnapshot(assistantId = "A"))
        val rows = FakeSessions()
        rows.upsert(ChatSession("new", "", "A"))
        val sessions = object : SessionRepository by rows {
            override suspend fun getById(id: String): ChatSession? {
                if (id == "old") {
                    entered.complete(Unit)
                    resume.await()
                }
                return rows.getById(id)
            }
        }
        val selection = ChatSelection(disk, sessions)
        selection.selectSession("old")
        selection.selectAssistant("B")
        selection.selectAssistant("A")
        withTimeout(5_000) { entered.await() }
        selection.selectSession("new")
        selection.selectAssistant("B")
        selection.selectModel("drained")
        resume.complete(Unit)
        withTimeout(5_000) { disk.modelId.first { it == "drained" } }
        selection.selectAssistant("A")
        assertEquals("new", selection.selectedSessionId.value)
    }

    @Test
    fun draftPatchIsIsolatedPerWorkspaceAndClearedExplicitly() {
        val selection = selection()
        selection.setDraftPatch(
            "ws-1",
            kotlinx.serialization.json.buildJsonObject {
                put("workspaceCwd", kotlinx.serialization.json.JsonPrimitive("/ext/project"))
            },
        )
        assertEquals(1, selection.draftPatch("ws-1").size)
        assertEquals(0, selection.draftPatch("ws-2").size)
        selection.clearDraft("ws-1")
        assertEquals(0, selection.draftPatch("ws-1").size)
    }

    @Test
    fun startupSessionIncludesPrimingAndAuthoritativeRestore() {
        val cs = selection(StartupSnapshot(sessionId = "mirror", restoreLastSession = true))
        assertEquals(true, cs.isStartupSession("mirror"))
        cs.restoreSession("authoritative")
        assertEquals(false, cs.isStartupSession("mirror"))
        assertEquals(true, cs.isStartupSession("authoritative"))
    }

    @Test
    fun selectingStartupSessionAgainDoesNotCountAsRestore() {
        val cs = selection(StartupSnapshot(sessionId = "startup", restoreLastSession = true))
        cs.selectSession("another")
        cs.selectSession("startup")
        assertEquals(false, cs.isStartupSession("startup"))
    }

    // 空指针即使已碰过会话操作也必灌。
    @Test
    fun `空指针在会话操作后仍必灌`() = runBlocking {
        val cs = selection()
        cs.selectSession("s1") // 置 selectionTouched（旧判据的卡死触发器）
        cs.restoreAssistant("a1")
        assertEquals("a1", cs.currentAssistantId.value)
    }

    // 预填猜测可被权威值纠偏。
    @Test
    fun `预填猜测可被权威值纠偏`() {
        val cs = selection(StartupSnapshot(assistantId = "x"))
        cs.restoreAssistant("y")
        assertEquals("y", cs.currentAssistantId.value)
    }

    // 用户显式切换后不被盘上旧值覆盖。
    @Test
    fun `用户显式切换后不被盘上旧值覆盖`() {
        val cs = selection(StartupSnapshot(assistantId = "x"))
        cs.selectAssistant("z")
        cs.restoreAssistant("x")
        assertEquals("z", cs.currentAssistantId.value)
    }

    // 切回预填同值也不被旧盘值顶掉。
    @Test
    fun `切回预填同值后不被旧盘值顶掉`() {
        val cs = selection(StartupSnapshot(assistantId = "x"))
        cs.selectAssistant("z")
        cs.selectAssistant("x") // 用户切回预填同值
        cs.restoreAssistant("y") // 盘上（漂移）旧值
        assertEquals("x", cs.currentAssistantId.value)
    }

    // 深链确定意图不被盘上旧值覆盖。
    @Test
    fun `深链确定意图不被盘上旧值覆盖`() {
        val cs = selection(StartupSnapshot(assistantId = "x"))
        cs.selectSessionInAssistant("d", "sd")
        cs.restoreAssistant("x")
        assertEquals("d", cs.currentAssistantId.value)
    }

    // 原子切换工作区隔离草稿与会话：新建/切到空工作区时立即清空旧会话与助手，彻底杜绝跨工作区左右脑分裂。
    @Test
    fun `原子切换工作区同步隔离会话与草稿`() {
        val cs = selection()
        cs.selectWorkspace("default")
        cs.selectSession("s1")
        cs.setDraftPatch(
            "default",
            kotlinx.serialization.json.buildJsonObject {
                put("workspaceCwd", kotlinx.serialization.json.JsonPrimitive("/old"))
            },
        )

        cs.switchWorkspace("ws-empty", sessionId = null, assistantId = "")
        assertEquals("ws-empty", cs.currentWorkspaceId.value)
        assertEquals(null, cs.selectedSessionId.value)
        assertEquals("", cs.currentAssistantId.value)
        assertEquals(0, cs.draftPatch("ws-empty").size)

        cs.syncAssistantForSession("")
        cs.clearSession()
        assertEquals("ws-empty", cs.currentWorkspaceId.value)
    }

    @Test
    fun `clearSession 同步清空旧会话助手指针绝不泄漏到新建会话`() {
        val cs = selection(StartupSnapshot(assistantId = "a1", sessionId = "s-old", restoreLastSession = true))
        assertEquals("a1", cs.currentAssistantId.value)
        assertEquals("s-old", cs.selectedSessionId.value)

        cs.clearSession()
        assertEquals(null, cs.selectedSessionId.value)
        assertEquals("", cs.currentAssistantId.value)
    }

    @Test
    fun `clearSession 同步清除旧助手寄存会话 切回同助手不会复活旧会话`() {
        val cs = selection(StartupSnapshot(assistantId = "a1", restoreLastSession = true))
        cs.selectSession("s-old")
        assertEquals("a1", cs.currentAssistantId.value)
        assertEquals("s-old", cs.selectedSessionId.value)

        cs.clearSession()
        assertEquals(null, cs.selectedSessionId.value)
        assertEquals("", cs.currentAssistantId.value)

        cs.selectAssistant("a1")
        assertEquals("a1", cs.currentAssistantId.value)
        assertEquals(null, cs.selectedSessionId.value)
    }

    @Test
    fun `新建会话软配置权限按节点与工作区隔离且清草稿同步复位`() {
        val cs = selection()
        assertEquals(com.mine.mio.core.model.SessionPermission.GUARDED, cs.draftPermission("ws-1"))

        cs.setDraftPermission("ws-1", com.mine.mio.core.model.SessionPermission.PLAN)
        cs.setDraftPermission("ws-2", com.mine.mio.core.model.SessionPermission.FULL)
        assertEquals(com.mine.mio.core.model.SessionPermission.PLAN, cs.draftPermission("ws-1"))
        assertEquals(com.mine.mio.core.model.SessionPermission.FULL, cs.draftPermission("ws-2"))

        // clearDraftConfigOnly 仅清 Class A 配方，不误清已选软权限
        cs.setDraftPatch(
            "ws-2",
            kotlinx.serialization.json.buildJsonObject {
                put("presetId", kotlinx.serialization.json.JsonPrimitive("p1"))
            },
        )
        cs.clearDraftConfigOnly("ws-2")
        assertEquals(0, cs.draftPatch("ws-2").size)
        assertEquals(com.mine.mio.core.model.SessionPermission.FULL, cs.draftPermission("ws-2"))

        // clearDraft 同步清空配置草稿与权限草稿，且不伤其他工作区
        cs.clearDraft("ws-2")
        assertEquals(com.mine.mio.core.model.SessionPermission.GUARDED, cs.draftPermission("ws-2"))
        assertEquals(com.mine.mio.core.model.SessionPermission.PLAN, cs.draftPermission("ws-1"))

        // 切节点清零全部草稿权限
        cs.reloadFrom(StartupSnapshot(), nodeId = "remote-1")
        assertEquals(com.mine.mio.core.model.SessionPermission.GUARDED, cs.draftPermission("ws-1"))
    }
}
