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
        override suspend fun deleteByIds(ids: List<String>) = error("unused")
        override suspend fun derivedIdsExpiredBefore(cutoff: Long): List<String> = error("unused")
        override suspend fun allSessionIds(): List<String> = rows.map { it.id }
        override fun observeAllMain(): Flow<List<SessionEntity>> = error("unused")
        override suspend fun mainSessionIds(): List<String> = error("unused")
        override suspend fun countMainSessions(): Int = rows.count { it.sessionType == "MAIN" }
        override suspend fun countDerivedSessions(): Int = rows.count { it.sessionType != "MAIN" }
        override suspend fun countMainByAssistant(): List<com.mine.mio.core.database.dao.AssistantSessionCountRow> = emptyList()
        override suspend fun earliestCreatedAt(): Long? = rows.minOfOrNull { it.createdAt }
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

    private fun message(id: String, parent: String?, session: String = "s1", createdAt: Long = 0, group: String? = id) =
        MessageEntity(
            id = id, sessionId = session, role = "User", parentId = parent, modelId = null,
            swipeGroupId = group, content = "c-$id", createdAt = createdAt,
        )

    private fun part(messageId: String, index: Int = 0, foldedFrom: String? = null, foldedTo: String? = null) =
        MessagePartEntity(
            id = "p-$messageId-$index", messageId = messageId, type = "text", index = index,
            content = "text-$messageId", foldedFromId = foldedFrom, foldedToId = foldedTo,
        )

    @Test
    fun sessionWritesSeparateBaselineAndWorkspaceState() = runBlocking {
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
        val session = com.mine.mio.core.model.ChatSession(id = "s1", title = "", assistantId = "a1")
        repo.upsert(session)
        val baseline = configs.get("SESSION", "s1")!!.baselineJson

        configs.upsert(AgentConfigEntity("GLOBAL", "", overridesJson = """{"presetId":"later","chatModelId":"m2"}"""))
        assertEquals("at-birth", repo.getById("s1")?.config?.presetId)
        repo.updateConfig("s1") {
            checkNotNull(it).copy(presetId = "", workspaceCwd = "/workspace/new", workspaceBindingId = "binding")
        }
        val saved = checkNotNull(repo.getById("s1"))
        assertEquals("m1", saved.modelId)
        assertEquals("", saved.config?.presetId)
        assertEquals("/workspace/new", saved.config?.workspaceCwd)
        assertEquals("binding", sessions.getById("s1")?.workspaceBindingId)
        assertEquals(baseline, configs.get("SESSION", "s1")?.baselineJson)
        assertEquals("""{"presetId":null}""", configs.get("SESSION", "s1")?.overridesJson)

        repo.upsert(saved.copy(modelId = "m3", config = null))
        assertEquals("m3", repo.getById("s1")?.modelId)
        assertEquals("/workspace/new", repo.getById("s1")?.config?.workspaceCwd)
    }

    @Test
    fun `branch 全量拷贝重铸 id 且 parent 与版本组成对改写`() = runBlocking {
        val sessions = FakeSessionDao().apply {
            rows += SessionEntity(id = "s1", assistantId = "a1", title = "源会话", pinned = true)
        }
        val configs = FakeConfigDao().apply {
            rows += configRow(com.mine.mio.core.model.ConfigScope.SESSION, "s1").freeze(
                com.mine.mio.core.domain.session.AgentConfigResolver.builtin,
                com.mine.mio.core.model.AgentConfigSource(com.mine.mio.core.model.AgentConfigScope.ASSISTANT, "a1"),
                1,
            ).patch(com.mine.mio.core.model.SessionConfig(), com.mine.mio.core.model.SessionConfig(presetId = "p1"))
        }
        val messages = FakeMessageDao().apply {
            // 三行链 + 首行双版本（同组两行）
            rows += listOf(
                message("u1", null, createdAt = 1),
                message("a1v1", "u1", createdAt = 2, group = "g1"),
                message("a1v2", "u1", createdAt = 3, group = "g1").copy(isSelected = false),
                message("u2", "a1v1", createdAt = 4),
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

        // 树形保真：4 行全拷、parent/版本组指向新 id、组内两行仍同组
        val copied = messages.rows.filter { it.sessionId == "b1" }
        assertEquals(4, copied.size)
        val byOld = copied.associateBy { it.content } // content = "c-<oldId>"
        val newU1 = byOld.getValue("c-u1")
        assertNull(newU1.parentId)
        val v1 = byOld.getValue("c-a1v1")
        val v2 = byOld.getValue("c-a1v2")
        assertEquals(newU1.id, v1.parentId)
        assertEquals(newU1.id, v2.parentId)
        assertEquals(v1.swipeGroupId, v2.swipeGroupId, "同轮版本组拷贝后仍同组")
        assertTrue(v1.swipeGroupId != "g1", "组 id 重铸")
        val u2 = byOld.getValue("c-u2")
        assertEquals(v1.id, u2.parentId)
        // 分片随行改挂新消息 id
        assertEquals(4, parts.parts.count { it.messageId in copied.map { m -> m.id } })
        // 配置快照行随拷（同 payload 新 owner）
        val forkConfig = checkNotNull(configs.get("SESSION", "b1"))
        assertEquals("{}", forkConfig.overridesJson)
        assertEquals("p1", forkConfig.frozenSession().values.presetId)
    }

    @Test
    fun `branch 摘要折叠锚成对改写指向新树`() = runBlocking {
        val sessions = FakeSessionDao().apply { rows += SessionEntity(id = "s1", assistantId = "a1", title = "") }
        val messages = FakeMessageDao().apply {
            // 折叠后链形：u1 → sum → u2，而 sum 的 created_at（9）晚于下游 u2（2）
            // ——验证父先子后的插入序不靠时间序
            rows += message("u1", null, createdAt = 1)
            rows += message("sum", "u1", createdAt = 9).copy(role = "Assistant")
            rows += message("u2", "sum", createdAt = 2)
        }
        val parts = FakeMessagePartDao(messages).apply {
            parts += part("sum", foldedFrom = "u2-old", foldedTo = "u2") // 折叠锚指向被折叠区间
        }
        assertTrue(SessionForkOps.branchAll(sessions, FakeConfigDao(), messages, parts, "s1", "b1"))
        val copiedSum = messages.rows.first { it.sessionId == "b1" && it.content == "c-sum" }
        val copiedU2 = messages.rows.first { it.sessionId == "b1" && it.content == "c-u2" }
        assertEquals(copiedSum.id, copiedU2.parentId, "折叠链形保真")
        val copiedPart = parts.parts.first { it.messageId == copiedSum.id }
        // 折叠锚若指向拷贝集内的行则成对改写；指向集外（悬空）则置 null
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
                message("u1", null, createdAt = 1),
                message("a1", "u1", createdAt = 2),
                message("u2", "a1", createdAt = 3),
            )
        }
        val parts = FakeMessagePartDao(messages).apply {
            parts += listOf(part("u2"), part("a1"))
        }
        // 窗口 = [a1, u2]（u1 不在窗内）；「ghost」已并发删除 → 按原序跳过
        SessionForkOps.forkWindow(messages, parts, "s1", "m1", listOf("a1", "ghost", "u2"))

        val copied = messages.rows.filter { it.sessionId == "m1" }
        assertEquals(2, copied.size, "缺行跳过")
        val first = copied.first { it.content == "c-a1" }
        val second = copied.first { it.content == "c-u2" }
        assertNull(first.parentId, "首条挂 null 成根")
        assertEquals(first.id, second.parentId, "其余逐条挂前一条")
        assertEquals(first.id, first.swipeGroupId, "窗口只含选中版本：每条自成版本组")
        // 分片随行改挂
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
