package com.mine.minechat.core.domain

import com.mine.minechat.core.domain.repository.SelectionStore
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.session.SessionConfigAccess
import com.mine.minechat.core.domain.session.SessionConfigOwner
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.ChatSession
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.StartupSnapshot
import com.mine.minechat.core.model.SessionType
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

    private fun selection(snapshot: StartupSnapshot = StartupSnapshot(restoreLastSession = true)) =
        ChatSelection(FakeStore(snapshot), FakeSessions())

    private class ConfigAssistants(vararg initial: Assistant) : AssistantRepository {
        private val rows = MutableStateFlow(initial.toList())
        override val assistants: Flow<List<Assistant>> = rows
        override fun assistantsSnapshot(): List<Assistant> = rows.value
        override suspend fun assistantsNow(): List<Assistant> = rows.value
        override suspend fun getById(id: String): Assistant? = rows.value.find { it.id == id }
        override suspend fun upsert(assistant: Assistant) {
            rows.value = rows.value.filterNot { it.id == assistant.id } + assistant
        }
        override suspend fun delete(id: String) = error("Unexpected delete")
        override suspend fun copy(id: String): Assistant? = error("Unexpected copy")
        override suspend fun assistantConfig(id: String): SessionConfig = error("Unexpected config read")
        override suspend fun updateAssistantConfig(id: String, transform: (SessionConfig) -> SessionConfig) =
            error("Unexpected config write")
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
        val configs = SessionConfigAccess(sessions, ConfigAssistants())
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
    fun `旧会话缺快照时按持久归属补基座而已删除会话不回写助手`() = runBlocking {
        val ownerAssistant = Assistant(id = "owner", name = "归属助手", avatar = "", modelId = "",
            presetId = "preset", compressModelId = "compress")
        val otherAssistant = Assistant(id = "other", name = "当前助手", avatar = "", modelId = "")
        val sessions = FakeSessions()
        val assistants = ConfigAssistants(ownerAssistant, otherAssistant)
        val configs = SessionConfigAccess(sessions, assistants)
        val owner = SessionConfigOwner("old", otherAssistant.id)
        sessions.upsert(ChatSession("old", "旧会话", ownerAssistant.id))

        assertEquals("preset", configs.observe(owner).first()?.presetId)
        configs.update(owner) { it.copy(knowledgeBaseId = "kb") }
        assertEquals(SessionConfig.of(ownerAssistant).copy(knowledgeBaseId = "kb"), sessions.getById("old")?.config)
        sessions.delete("old")
        configs.update(owner) { it.copy(presetId = "wrong") }
        assertEquals(null, configs.observe(owner).first())
        assertEquals(otherAssistant, assistants.getById(otherAssistant.id))

        configs.update(SessionConfigOwner(null, ownerAssistant.id)) { it.copy(presetId = "new-default") }
        assertEquals("new-default", assistants.getById(ownerAssistant.id)?.presetId)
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
    fun draftDirectoryAppliesOnlyToTheNextSession() {
        val selection = selection()
        val defaults = SessionConfig(workenvId = "space")
        selection.draftWorkspace.value = defaults.copy(workspaceCwd = "/ext/project")
        assertEquals("/ext/project", selection.applyDraftWorkspace(defaults).workspaceCwd)
        assertEquals("/workspace", selection.applyDraftWorkspace(defaults).workspaceCwd)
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
}
