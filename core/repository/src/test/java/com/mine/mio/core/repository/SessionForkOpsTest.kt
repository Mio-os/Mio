package com.mine.mio.core.repository

import com.mine.mio.core.database.dao.AgentConfigDao
import com.mine.mio.core.database.dao.SessionDao
import com.mine.mio.core.database.entity.AgentConfigEntity
import com.mine.mio.core.database.entity.MessageEntity
import com.mine.mio.core.database.entity.MessagePartEntity
import com.mine.mio.core.database.entity.SessionEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// 会话分叉/窗口 fork 事务体单测（2026-11-09 派发统一）：
// branchAll 全量拷贝（id 重铸 / parent·版本组·折叠锚成对改写 / 父先子后 / 配置行随拷）+
// forkWindow 窗口拷贝（链序线性化 / 并发缺行跳过 / 折叠锚保留原值）。
class SessionForkOpsTest {

    // 最小 SessionDao 假件：branchAll 只消费 getById/upsert，其余口不触达即 error。
    private class FakeSessionDao : SessionDao {
        val rows = mutableListOf<SessionEntity>()
        override suspend fun getById(id: String): SessionEntity? = rows.firstOrNull { it.id == id }
        override suspend fun upsert(session: SessionEntity) {
            rows.removeAll { it.id == session.id }
            rows.add(session)
        }
        override fun observeByAssistant(assistantId: String): Flow<List<SessionEntity>> = error("unused")
        override suspend fun latestWithMessages(assistantId: String): SessionEntity? = error("unused")
        override fun observeChildren(parentSessionId: String): Flow<List<SessionEntity>> = error("unused")
        override suspend fun idsByAssistant(assistantId: String): List<String> = error("unused")
        override suspend fun subtreeIds(rootId: String): List<String> = error("unused")
        override suspend fun sweepOrphanChildren() = error("unused")
        override suspend fun sweepEmptySessions(keep: List<String>, cutoff: Long) = error("unused")
        override fun observeById(id: String): Flow<SessionEntity?> = error("unused")
        override suspend fun deleteById(id: String) = error("unused")
        override suspend fun touch(id: String, timestamp: Long) = error("unused")
        override suspend fun setPinned(ids: List<String>, pinned: Boolean) = error("unused")
        override suspend fun rename(id: String, title: String) = error("unused")
        override suspend fun setAssistant(id: String, assistantId: String?) = error("unused")
        override suspend fun deleteByIds(ids: List<String>) = error("unused")
        override suspend fun derivedIdsExpiredBefore(cutoff: Long): List<String> = error("unused")
        override suspend fun allSessionIds(): List<String> = rows.map { it.id }
        override fun observeAllMain(): Flow<List<SessionEntity>> = error("unused")
        override suspend fun mainSessionIds(): List<String> = error("unused")
        override suspend fun countMainSessions(): Int = rows.count { it.sessionType == "MAIN" }
        override suspend fun countDerivedSessions(): Int = rows.count { it.sessionType != "MAIN" }
        override suspend fun countMainByAssistant(): List<com.mine.mio.core.database.dao.AssistantSessionCountRow> = emptyList()
    }

    // 最小 AgentConfigDao 假件：branchAll 只消费 get/upsert。
    private class FakeConfigDao : AgentConfigDao {
        val rows = mutableListOf<AgentConfigEntity>()
        override suspend fun get(scope: String, ownerId: String): AgentConfigEntity? =
            rows.firstOrNull { it.scope == scope && it.ownerId == ownerId }
        override suspend fun upsert(entity: AgentConfigEntity) {
            rows.removeAll { it.scope == entity.scope && it.ownerId == entity.ownerId }
            rows.add(entity)
        }
        override fun observe(scope: String, ownerId: String): Flow<AgentConfigEntity?> = error("unused")
        override suspend fun listByScope(scope: String): List<AgentConfigEntity> = error("unused")
        override fun observeByScope(scope: String): Flow<List<AgentConfigEntity>> = error("unused")
        override fun observeAutomationSessionConfigs(): Flow<List<AgentConfigEntity>> = error("unused")
        override suspend fun delete(scope: String, ownerId: String) = error("unused")
        override suspend fun deleteByIds(scope: String, ownerIds: List<String>) = error("unused")
        override suspend fun deleteOrphanSessions() = error("unused")
        override suspend fun deleteOrphanTasks() = error("unused")
    }

    private fun message(id: String, slotOrder: Long, session: String = "s1", createdAt: Long = 0, slotId: String = id) =
        MessageEntity(
            id = id, sessionId = session, role = "User", slotId = slotId, slotOrder = slotOrder, modelId = null,
            preview = "c-$id", createdAt = createdAt,
        )

    private fun part(messageId: String, index: Int = 0, foldedFrom: String? = null, foldedTo: String? = null) =
        MessagePartEntity(
            id = "p-$messageId-$index", messageId = messageId, type = "text", index = index,
            content = "text-$messageId", foldedFromId = foldedFrom, foldedToId = foldedTo,
        )

    @Test
    fun sessionCopyOnCreateSnapshotIsolatesFromGlobalAndResetPreservesWorkspaceAndCwd() = runBlocking {
        val sessions = FakeSessionDao()
        val configs = FakeConfigDao()
        val repo = SessionRepositoryImpl(
            sessions, configs,
            object : com.mine.mio.core.domain.repository.AttachmentRepository {
                override suspend fun sweepOrphans(keepYoungerThanMs: Long): Int = error("unused")
            },
            object : TransactionRunner {
                override suspend fun <R> run(block: suspend () -> R): R = block()
            },
        )
        configs.upsert(AgentConfigEntity("GLOBAL", "", overridesJson = """{"presetId":"at-birth","chatModelId":"m1"}"""))
        configs.upsert(AgentConfigEntity("WORKSPACE", "ws-2", overridesJson = """{"localTools":["workenv"],"presetId":"ws2-default"}"""))
        val session = com.mine.mio.core.model.ChatSession(
            id = "s1",
            title = "",
            assistantId = "a1",
            config = com.mine.mio.core.model.SessionConfig(
                workspaceId = "ws-2",
                presetId = "at-birth",
                chatModelId = "m1",
                localTools = listOf("workenv", "skill", "browser", "search"),
            ),
        )
        repo.upsert(session)
        assertNull(configs.get("SESSION", "s1")!!.baselineJson)

        // Copy-on-Create 独立副本：事后修改全局与工作区默认绝不倒改已存在会话
        configs.upsert(AgentConfigEntity("GLOBAL", "", overridesJson = """{"presetId":"later","chatModelId":"m2"}"""))
        assertEquals("at-birth", repo.getById("s1")?.config?.presetId)
        assertEquals("m1", repo.getById("s1")?.modelId)
        assertEquals(listOf("workenv", "skill", "browser", "search"), repo.getById("s1")?.config?.localTools)

        // 会话显式覆盖独立于全局，工作目录单独落 SessionEntity
        repo.updateConfig("s1") {
            checkNotNull(it).copy(presetId = "", workspaceCwd = "/workspace/new", workspaceBindingId = "binding")
        }
        val saved = checkNotNull(repo.getById("s1"))
        assertEquals("m1", saved.modelId)
        assertEquals("", saved.config?.presetId)
        assertEquals("/workspace/new", saved.config?.workspaceCwd)
        assertEquals("binding", sessions.getById("s1")?.workspaceBindingId)

        repo.upsert(saved.copy(modelId = "m3", config = null))
        assertEquals("m3", repo.getById("s1")?.modelId)
        assertEquals("/workspace/new", repo.getById("s1")?.config?.workspaceCwd)

        // 重置恢复工作区默认：保留 workspaceId=ws-2 与工作目录，拷贝当前工作区有效默认快照
        repo.resetConfigToGlobal("s1")
        val reset = checkNotNull(repo.getById("s1"))
        assertEquals("ws-2", reset.config?.workspaceId)
        assertEquals("ws2-default", reset.config?.presetId)
        assertEquals(listOf("workenv"), reset.config?.localTools)
        assertEquals("m2", reset.modelId)
        assertEquals("/workspace/new", reset.config?.workspaceCwd)
    }

    @Test
    fun `branch 全量拷贝重铸 id 且槽位与槽序成对改写`() = runBlocking {
        val sessions = FakeSessionDao().apply {
            rows += SessionEntity(id = "s1", assistantId = "a1", title = "源会话", pinned = true)
        }
        val configs = FakeConfigDao().apply {
            rows += configRow(com.mine.mio.core.model.ConfigScope.SESSION, "s1").freeze(
                com.mine.mio.core.domain.session.AgentConfigResolver.builtin,
                com.mine.mio.core.model.AgentConfigSource(com.mine.mio.core.model.AgentConfigScope.GLOBAL, ""),
                1,
            ).patch(com.mine.mio.core.model.SessionConfig(), com.mine.mio.core.model.SessionConfig(presetId = "p1"))
        }
        val messages = FakeMessageDao().apply {
            rows += listOf(
                message("u1", 10_000L, createdAt = 1),
                message("a1v1", 20_000L, createdAt = 2, slotId = "g1"),
                message("a1v2", 20_000L, createdAt = 3, slotId = "g1").copy(isSelected = false),
                message("u2", 30_000L, createdAt = 4),
            )
        }
        val parts = FakeMessagePartDao(messages).apply {
            parts += listOf(part("u1"), part("a1v1"), part("a1v2"), part("u2"))
        }
        val ok = SessionForkOps.branchAll(sessions, configs, messages, parts, "s1", "b1")
        assertTrue(ok)

        val branch = sessions.rows.first { it.id == "b1" }
        assertEquals("源会话（分支）", branch.title)
        assertEquals("MAIN", branch.sessionType)
        assertNull(branch.parentSessionId)
        assertEquals(false, branch.pinned)

        val copied = messages.rows.filter { it.sessionId == "b1" }
        assertEquals(4, copied.size)
        val byOld = copied.associateBy { it.preview }
        val newU1 = byOld.getValue("c-u1")
        val v1 = byOld.getValue("c-a1v1")
        val v2 = byOld.getValue("c-a1v2")
        val u2 = byOld.getValue("c-u2")
        assertEquals(10_000L, newU1.slotOrder)
        assertEquals(20_000L, v1.slotOrder)
        assertEquals(v1.slotId, v2.slotId, "同槽多版本拷贝后仍同槽")
        assertTrue(v1.slotId != "g1", "槽位 id 重铸")
        assertEquals(30_000L, u2.slotOrder)
        assertEquals(4, parts.parts.count { it.messageId in copied.map { m -> m.id } })
        val forkConfig = checkNotNull(configs.get("SESSION", "b1"))
        assertEquals("p1", forkConfig.frozenSession().values.presetId)
    }

    @Test
    fun `branch 摘要折叠锚成对改写且保留中点槽序`() = runBlocking {
        val sessions = FakeSessionDao().apply { rows += SessionEntity(id = "s1", assistantId = "a1", title = "") }
        val messages = FakeMessageDao().apply {
            rows += message("u1", 10_000L, createdAt = 1)
            rows += message("sum", 15_000L, createdAt = 9).copy(role = "Assistant")
            rows += message("u2", 20_000L, createdAt = 2)
        }
        val parts = FakeMessagePartDao(messages).apply {
            parts += part("sum", foldedFrom = "u2-old", foldedTo = "u2")
        }
        assertTrue(SessionForkOps.branchAll(sessions, FakeConfigDao(), messages, parts, "s1", "b1"))
        val copiedSum = messages.rows.first { it.sessionId == "b1" && it.preview == "c-sum" }
        val copiedU2 = messages.rows.first { it.sessionId == "b1" && it.preview == "c-u2" }
        assertTrue(copiedSum.slotOrder < copiedU2.slotOrder, "摘要槽序保真")
        val copiedPart = parts.parts.first { it.messageId == copiedSum.id }
        assertEquals(copiedU2.id, copiedPart.foldedToId)
        assertNull(copiedPart.foldedFromId)
    }

    @Test
    fun `branch 源会话不存在返回 false`() = runBlocking {
        val result = SessionForkOps.branchAll(FakeSessionDao(), FakeConfigDao(), FakeMessageDao(), FakeMessagePartDao(FakeMessageDao()), "ghost", "b1")
        assertEquals(false, result)
    }

    @Test
    fun `forkWindow 链序线性化且并发缺行跳过`() = runBlocking {
        val messages = FakeMessageDao().apply {
            rows += listOf(
                message("u1", 10_000L, createdAt = 1),
                message("a1", 20_000L, createdAt = 2),
                message("u2", 30_000L, createdAt = 3),
            )
        }
        val parts = FakeMessagePartDao(messages).apply {
            parts += listOf(part("u2"), part("a1"))
        }
        SessionForkOps.forkWindow(messages, parts, "s1", "m1", listOf("a1", "ghost", "u2"))

        val copied = messages.rows.filter { it.sessionId == "m1" }
        assertEquals(2, copied.size, "缺行跳过")
        val first = copied.first { it.preview == "c-a1" }
        val second = copied.first { it.preview == "c-u2" }
        assertTrue(first.slotOrder < second.slotOrder, "窗口槽序严格递增")
        assertEquals(first.id, first.slotId, "窗口只含选中版本：每条自成单槽")
        assertEquals(2, parts.parts.count { it.messageId in copied.map { it.id } })
    }

    @Test
    fun `strict history fork rejects a missing source before copying any messages`() = runBlocking {
        val messages = FakeMessageDao()
        val parts = FakeMessagePartDao(messages)
        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException::class.java) {
            runBlocking { SessionForkOps.forkWindow(messages, parts, "s1", "child", listOf("missing"), requireComplete = true) }
        }
        assertTrue(messages.rows.isEmpty())
    }

    @Test
    fun `forkWindow 空窗口与全部缺行零写入`() = runBlocking {
        val messages = FakeMessageDao()
        val parts = FakeMessagePartDao(messages)
        SessionForkOps.forkWindow(messages, parts, "s1", "m1", emptyList())
        SessionForkOps.forkWindow(messages, parts, "s1", "m1", listOf("ghost"))
        assertEquals(0, messages.rows.size)
        assertEquals(0, parts.parts.size)
    }
}
