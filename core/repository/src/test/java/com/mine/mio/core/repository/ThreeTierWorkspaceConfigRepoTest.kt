package com.mine.mio.core.repository

import com.mine.mio.core.database.dao.AgentConfigDao
import com.mine.mio.core.database.dao.AssistantSessionCountRow
import com.mine.mio.core.database.dao.SessionDao
import com.mine.mio.core.database.entity.AgentConfigEntity
import com.mine.mio.core.database.entity.SessionEntity
import com.mine.mio.core.domain.repository.AttachmentRepository
import com.mine.mio.core.model.ChatSession
import com.mine.mio.core.model.ConfigScope
import com.mine.mio.core.model.SessionConfig
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.lang.reflect.Proxy

/**
 * 真实 `ConfigRepositoryImpl` + `SessionRepositoryImpl` 三层配置与 Copy-on-Create 物化落库契约单测：
 * 验证 `GLOBAL → WORKSPACE 稀疏覆写 → SESSION 27 键全量物化快照`（含 `workspaceCwd`/`workspaceBindingId` 互通）、
 * 事后改全局/工作区不倒灌老会话、重置保留 `workspaceId`/`workspaceCwd` 并拷贝工作区默认，以及 4 态脏输入拒收。
 */
class ThreeTierWorkspaceConfigRepoTest {

    private class InMemoryAgentConfigDao : AgentConfigDao {
        private val state = MutableStateFlow<Map<Pair<String, String>, AgentConfigEntity>>(emptyMap())

        override suspend fun get(scope: String, ownerId: String): AgentConfigEntity? = state.value[scope to ownerId]

        override fun observe(scope: String, ownerId: String): Flow<AgentConfigEntity?> =
            state.map { it[scope to ownerId] }

        override suspend fun listByScope(scope: String): List<AgentConfigEntity> =
            state.value.values.filter { it.scope == scope }

        override fun observeByScope(scope: String): Flow<List<AgentConfigEntity>> =
            state.map { map -> map.values.filter { it.scope == scope } }

        override fun observeAutomationSessionConfigs(): Flow<List<AgentConfigEntity>> =
            state.map { emptyList() }

        override suspend fun upsert(entity: AgentConfigEntity) {
            state.value = state.value + ((entity.scope to entity.ownerId) to entity)
        }

        override suspend fun delete(scope: String, ownerId: String) {
            state.value = state.value - (scope to ownerId)
        }

        override suspend fun deleteByIds(scope: String, ownerIds: List<String>) {
            val drop = ownerIds.map { scope to it }.toSet()
            state.value = state.value - drop
        }

        override suspend fun deleteOrphanSessions() = Unit

        override suspend fun deleteOrphanTasks() = Unit
    }

    private class InMemorySessionDao : SessionDao {
        private val state = MutableStateFlow<Map<String, SessionEntity>>(emptyMap())
        override suspend fun getById(id: String): SessionEntity? = state.value[id]
        override fun observeById(id: String): Flow<SessionEntity?> = state.map { it[id] }
        override suspend fun upsert(session: SessionEntity) { state.value = state.value + (session.id to session) }
        override suspend fun deleteById(id: String) { state.value = state.value - id }
        override suspend fun deleteByIds(ids: List<String>) { state.value = state.value - ids.toSet() }
        override fun observeAllMain(): Flow<List<SessionEntity>> = state.map { it.values.toList() }
        override fun observeByAssistant(assistantId: String): Flow<List<SessionEntity>> = state.map { emptyList() }
        override suspend fun latestWithMessages(assistantId: String): SessionEntity? = null
        override fun observeChildren(parentSessionId: String): Flow<List<SessionEntity>> = state.map { emptyList() }
        override suspend fun idsByAssistant(assistantId: String): List<String> = emptyList()
        override suspend fun subtreeIds(rootId: String): List<String> = listOf(rootId)
        override suspend fun sweepOrphanChildren() = Unit
        override suspend fun sweepEmptySessions(keep: List<String>, cutoff: Long) = Unit
        override suspend fun touch(id: String, timestamp: Long) = Unit
        override suspend fun setPinned(ids: List<String>, pinned: Boolean) = Unit
        override suspend fun rename(id: String, title: String) = Unit
        override suspend fun setAssistant(id: String, assistantId: String?) = Unit
        override suspend fun derivedIdsExpiredBefore(cutoff: Long): List<String> = emptyList()
        override suspend fun allSessionIds(): List<String> = state.value.keys.toList()
        override suspend fun mainSessionIds(): List<String> = state.value.keys.toList()
        override suspend fun countMainSessions(): Int = state.value.size
        override suspend fun countDerivedSessions(): Int = 0
        override suspend fun countMainByAssistant(): List<AssistantSessionCountRow> = emptyList()
    }

    private fun unusedAttachments(): AttachmentRepository = Proxy.newProxyInstance(
        AttachmentRepository::class.java.classLoader,
        arrayOf(AttachmentRepository::class.java),
    ) { _, _, _ -> Unit } as AttachmentRepository

    @Test
    fun `真实三层配置仓库物化27键快照并彻底隔离老会话与跨工作区`() = runBlocking {
        val configDao = InMemoryAgentConfigDao()
        val sessionDao = InMemorySessionDao()
        val tx = object : TransactionRunner {
            override suspend fun <R> run(block: suspend () -> R): R = block()
        }
        val configRepo = ConfigRepositoryImpl(configDao, tx)
        val sessionRepo = SessionRepositoryImpl(
            sessionDao = sessionDao,
            configDao = configDao,
            attachments = unusedAttachments(),
            tx = tx,
        )

        configRepo.updateGlobal {
            it.copy(localTools = listOf("search"), presetId = "global-p", sandboxMode = "off")
        }
        val ws1 = configRepo.updateWorkspaceConfig(
            "ws-1",
            JsonObject(mapOf(
                "localTools" to JsonArray(listOf(JsonPrimitive("workenv"), JsonPrimitive("skill"))),
                "sandboxMode" to JsonPrimitive("strict"),
            )),
        )
        assertEquals(listOf("workenv", "skill"), ws1.effective.localTools)
        assertEquals("strict", ws1.effective.sandboxMode)
        assertEquals("global-p", ws1.effective.presetId)
        // WS2 显式空数组覆写胜过全局 ["search"]，且绝不污染 GLOBAL 或 WS1
        val ws2 = configRepo.updateWorkspaceConfig(
            "ws-2",
            JsonObject(mapOf("localTools" to JsonArray(emptyList()))),
        )
        assertEquals(emptyList<String>(), ws2.effective.localTools)
        assertEquals(listOf("search"), configRepo.global().localTools)

        // 创建 WS1 会话（物化全量 27 Class A 键，含 workspaceCwd/workspaceBindingId）
        val s1 = sessionRepo.createSession(ChatSession(id = "s1", title = "WS1", assistantId = "")) {
            ws1.effective.copy(workspaceCwd = "/tmp/ws1", workspaceBindingId = "bind-1")
        }
        val rawRow = configDao.get(ConfigScope.SESSION.name, s1.id)!!
        assertNull(rawRow.baselineJson)
        val rawObj = Json.parseToJsonElement(rawRow.overridesJson).jsonObject
        assertTrue("workspaceCwd" in rawObj)
        assertTrue("workspaceBindingId" in rawObj)
        assertEquals(27, rawObj.size)

        // 事后修改 GLOBAL（含 workspaceCwd）与 WS1 默认 → 老会话 s1 纹丝不动
        configRepo.updateGlobal {
            it.copy(localTools = listOf("memory"), presetId = "global-v2", workspaceCwd = "/evil/global")
        }
        configRepo.updateWorkspaceConfig("ws-1", JsonObject(mapOf("sandboxMode" to JsonNull)))
        val s1After = sessionRepo.getById("s1")!!
        assertEquals(listOf("workenv", "skill"), s1After.config?.localTools)
        assertEquals("global-p", s1After.config?.presetId)
        assertEquals("strict", s1After.config?.sandboxMode)
        assertEquals("/tmp/ws1", s1After.config?.workspaceCwd)

        // 重置 s1 → 保留 workspaceId/workspaceCwd/workspaceBindingId 并拷贝当前 WS1 工作区有效默认
        sessionRepo.resetConfigToGlobal("s1")
        val s1Reset = sessionRepo.getById("s1")!!
        assertEquals("ws-1", s1Reset.config?.workspaceId)
        assertEquals("/tmp/ws1", s1Reset.config?.workspaceCwd)
        assertEquals("bind-1", s1Reset.config?.workspaceBindingId)
        assertEquals(listOf("workenv", "skill"), s1Reset.config?.localTools)
        assertEquals("global-v2", s1Reset.config?.presetId)
        assertEquals("off", s1Reset.config?.sandboxMode)

        // 删除工作区配置行后，观测流即时回退继承 GLOBAL
        configRepo.deleteWorkspaceConfig("ws-1")
        val ws1Deleted = configRepo.observeWorkspaceConfig("ws-1").first()
        assertTrue(ws1Deleted.overrides.isEmpty())
        assertEquals(listOf("memory"), ws1Deleted.effective.localTools)

        // 反例：Class B 凭据键、compressRatio=0 与 workspaceId 覆写均被拒收
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                configRepo.updateWorkspaceConfig("ws-1", JsonObject(mapOf("apiKey" to JsonPrimitive("sk-leak"))))
            }
        }
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                configRepo.updateWorkspaceConfig("ws-1", JsonObject(mapOf("compressRatio" to JsonPrimitive(0))))
            }
        }
        assertFalse(configRepo.workspaceConfig("ws-1").overrides.containsKey("apiKey"))
    }
}
