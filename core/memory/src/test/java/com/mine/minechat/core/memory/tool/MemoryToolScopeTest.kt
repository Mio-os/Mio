package com.mine.minechat.core.memory.tool

import com.mine.minechat.core.domain.prompt.memory.MemoryPoolBuilder
import com.mine.minechat.core.domain.repository.MemoryRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.memory.store.FakeMemoryFileDao
import com.mine.minechat.core.memory.store.FakeMemoryProgressDao
import com.mine.minechat.core.memory.store.FakeMemoryRunDao
import com.mine.minechat.core.memory.store.MemoryRepositoryImpl
import com.mine.minechat.core.model.ChatSession
import com.mine.minechat.core.model.MemoryCategory
import com.mine.minechat.core.model.MemoryScope
import com.mine.minechat.core.model.RunSource
import com.mine.minechat.core.model.SessionType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// 工具域栏分流单测（2026-11-09 派发统一版）：语境从**调用身份**解析——
// 记忆工具按持久化会话树解析共享归属；全局沉淀只用全局记忆。
class MemoryToolScopeTest {

    // 会话身份假仓：getById 即真相，其余口与域栏分流无关
    private class FakeSessionRepo(vararg sessions: ChatSession) : SessionRepository {
        private val map = sessions.associateBy { it.id }
        override suspend fun getById(id: String): ChatSession? = map[id]
        override fun observeByAssistant(assistantId: String): Flow<List<ChatSession>> = flow { }
        override fun observeChildren(parentSessionId: String): Flow<List<ChatSession>> = flow { }
        override fun observeMainSessions(): Flow<List<ChatSession>> = flow { }
        override fun observeMemorySessions(parentSessionId: String?): Flow<List<ChatSession>> = flow { }
        override fun observeMemorySessionsOfAssistant(assistantId: String): Flow<List<ChatSession>> = flow { }
        override suspend fun sessionIdsOfAssistant(assistantId: String): List<String> = emptyList()
        override suspend fun mainSessionIds(): List<String> = emptyList()
        override fun observeById(id: String): Flow<ChatSession?> = flow { }
        override suspend fun latestWithMessages(assistantId: String): ChatSession? = null
        override suspend fun upsert(session: ChatSession) = Unit
        override suspend fun updateConfig(sessionId: String, transform: (com.mine.minechat.core.model.SessionConfig?) -> com.mine.minechat.core.model.SessionConfig) = Unit
        override suspend fun delete(id: String) = Unit
        override suspend fun delete(ids: List<String>) = Unit
        override suspend fun setPinned(id: String, pinned: Boolean) = Unit
        override suspend fun setPinned(ids: List<String>, pinned: Boolean) = Unit
        override suspend fun rename(id: String, title: String) = Unit
        override suspend fun touch(id: String) = Unit
        override suspend fun sweepOrphanChildren() = Unit
        override suspend fun sweepDerivedSessions(cutoff: Long): Int = 0
        override suspend fun sweepEmptySessions(keep: Collection<String>, graceMs: Long) = Unit
    }

    // 主会话 s1（助手 a1）+ 它名下的 MEMORY 沉淀子会话 m1
    private val sessions = FakeSessionRepo(
        ChatSession(id = "s1", title = "源会话", assistantId = "a1"),
        ChatSession(
            id = "m1", title = "记忆沉淀", assistantId = "a1",
            parentSessionId = "s1", sessionType = SessionType.MEMORY, depth = 1,
        ),
        ChatSession("sub", "子代理", "a1", parentSessionId = "s1", sessionType = SessionType.SUBAGENT),
        ChatSession("auto", "自动作业", "a1", parentSessionId = "sub", sessionType = SessionType.AUTO),
        ChatSession("global-memory", "全局沉淀", "system", sessionType = SessionType.MEMORY),
    )

    private val fileDao = FakeMemoryFileDao()
    private val repo: MemoryRepository = MemoryRepositoryImpl(fileDao, FakeMemoryProgressDao(), FakeMemoryRunDao())

    // 直调助手：调用身份 = (sessionId, runSource, rootSessionId)——语境全部从它解析
    private suspend fun com.mine.minechat.core.domain.tool.Tool.invokeWith(
        arguments: JsonObject,
        sessionId: String = "s1",
        runSource: RunSource? = null,
        rootSessionId: String? = null,
    ): com.mine.minechat.core.model.ToolResultContent = invoke(
        arguments,
        com.mine.minechat.core.domain.tool.ToolCallContext(
            tool = this,
            name = definition.name,
            arguments = arguments,
            sessionId = sessionId,
            runSource = runSource,
            rootSessionId = rootSessionId,
        ),
    )

    private fun writeArguments(name: String, content: String, scope: String? = null, category: String? = null) =
        buildJsonObject {
            put("name", name)
            put("content", content)
            scope?.let { put("scope", it) }
            category?.let { put("category", it) }
        }

    private suspend fun write(
        name: String,
        content: String,
        scope: String? = null,
        category: String? = null,
        sessionId: String = "s1",
        runSource: RunSource? = null,
        rootSessionId: String? = null,
    ) = MemoryWriteTool(sessions, repo).invokeWith(
        writeArguments(name, content, scope, category), sessionId, runSource, rootSessionId,
    )

    @Test
    fun `write 缺省 scope 与 category 落 ASSISTANT 域综合栏`() = suspendToolTest {
        val result = write("背景", "- 已确认的设定\n")
        assertFalse(result.isError)
        assertEquals(1, fileDao.files.values.count { it.scopeType == "ASSISTANT" && it.scopeId == "a1" && it.category == "COMPREHENSIVE" })
        assertEquals(0, fileDao.files.values.count { it.scopeType == "GLOBAL" })
    }

    @Test
    fun `write scope global 加 category profile 落 GLOBAL 域画像栏`() = suspendToolTest {
        val result = write("用户", "- 用户事实\n", scope = "global", category = "profile")
        assertFalse(result.isError)
        assertEquals(1, fileDao.files.values.count { it.scopeType == "GLOBAL" && it.category == "PROFILE" })
        assertEquals(0, fileDao.files.values.count { it.scopeType == "ASSISTANT" })
    }

    @Test
    fun `scope assistant 无助手语境回可读错误`() = suspendToolTest {
        val result = MemoryWriteTool(FakeSessionRepo(), repo).invokeWith(writeArguments("背景", "- 设定\n"))
        assertTrue(result.isError)
        assertTrue("没有选中助手" in result.text)
        assertEquals(0, fileDao.files.size)
    }

    @Test
    fun `read 缺省读三段清单且按栏分组（会话 + 角色 + 全局）`() = suspendToolTest {
        write("背景", "- 角色设定\n")
        write("用户", "- 用户事实\n", scope = "global", category = "profile")
        write("本局约定", "- 本局约定\n", scope = "session")
        val read = MemoryReadTool(sessions, repo).invokeWith(buildJsonObject { })
        val text = read.text
        assertTrue("<memory_session_listing>" in text)
        assertTrue("本局约定" in text)
        assertTrue("<memory_assistant_listing>" in text)
        assertTrue("背景" in text)
        assertTrue("<memory_listing>" in text)
        assertTrue("[用户画像]" in text) // 栏分组标签
        assertTrue("用户" in text)
    }

    @Test
    fun `read names 按级与栏定位（同名多域各读各的）`() = suspendToolTest {
        write("同题", "角色版\n")
        write("同题", "全局版\n", scope = "global")
        write("同题", "画像版\n", scope = "global", category = "profile")
        val assistantRead = MemoryReadTool(sessions, repo).invokeWith(
            buildJsonObject { put("names", buildJsonArray { add("同题") }) },
        )
        val globalRead = MemoryReadTool(sessions, repo).invokeWith(
            buildJsonObject {
                put("scope", "global")
                put("names", buildJsonArray { add("同题") })
            },
        )
        val profileRead = MemoryReadTool(sessions, repo).invokeWith(
            buildJsonObject {
                put("scope", "global")
                put("category", "profile")
                put("names", buildJsonArray { add("同题") })
            },
        )
        assertTrue("角色版" in assistantRead.text)
        assertTrue("全局版" in globalRead.text)
        assertFalse("画像版" in globalRead.text) // 综合栏缺省只读综合栏
        assertTrue("画像版" in profileRead.text)
    }

    @Test
    fun `edit 缺省改角色域综合栏文件`() = suspendToolTest {
        write("状态", "- 旧状态\n- 次行\n")
        val result = MemoryEditTool(sessions, repo).invokeWith(
            buildJsonObject {
                put("name", "状态")
                put("old_str", "- 旧状态")
                put("new_str", "- 新状态")
            },
        )
        assertFalse(result.isError)
        assertEquals(
            "- 新状态\n- 次行",
            fileDao.files.values.first { it.name == "状态" }.content.trimEnd('\n'),
        )
    }

    @Test
    fun `delete scope global 删的是全域该名文件`() = suspendToolTest {
        write("杂记", "角色版\n")
        write("杂记", "全局版\n", scope = "global")
        val result = MemoryDeleteTool(sessions, repo).invokeWith(
            buildJsonObject {
                put("name", "杂记")
                put("scope", "global")
            },
        )
        assertFalse(result.isError)
        assertNull(fileDao.files.keys.firstOrNull { it.name == "杂记" && it.scopeType == "GLOBAL" })
        assertEquals(1, fileDao.files.keys.count { it.name == "杂记" && it.scopeType == "ASSISTANT" })
    }

    // ---- session scope 三值 ----

    @Test
    fun `write scope session 落 SESSION 域（会话文件）`() = suspendToolTest {
        val result = write("本局约定", "- 只在本局有效\n", scope = "session")
        assertFalse(result.isError)
        assertEquals(1, fileDao.files.values.count { it.scopeType == "SESSION" && it.scopeId == "s1" })
    }

    @Test
    fun `read scope session 读会话域文件（同名多域各读各的）`() = suspendToolTest {
        write("同题", "角色版\n")
        write("同题", "全局版\n", scope = "global")
        write("同题", "会话版\n", scope = "session")
        val sessionRead = MemoryReadTool(sessions, repo).invokeWith(
            buildJsonObject {
                put("scope", "session")
                put("names", buildJsonArray { add("同题") })
            },
        )
        assertTrue("会话版" in sessionRead.text)
        assertTrue("角色版" !in sessionRead.text)
    }

    @Test
    fun `scope session 无会话语境回可读错误`() = suspendToolTest {
        val result = MemoryWriteTool(FakeSessionRepo(), repo).invokeWith(
            writeArguments("杂记", "- 临时\n", scope = "session"),
        )
        assertTrue(result.isError)
        assertTrue("会话语境" in result.text)
        assertEquals(0, fileDao.files.size)
    }

    @Test
    fun `沉淀后人工续聊修改的文件立即由主会话和其他子会话读取`() = suspendToolTest {
        val scope = MemoryScope.session("s1")
        assertFalse(write("项目", "项目 A", "session", sessionId = "m1", runSource = RunSource.MEMORY).isError)
        assertFalse(write("项目", "项目 B", "session", sessionId = "m1", runSource = RunSource.USER, rootSessionId = "m1").isError)
        assertEquals(1, fileDao.files.values.count { it.scopeType == "SESSION" })
        repo.setPinned(scope, MemoryCategory.COMPREHENSIVE, "项目", true)
        val pools = MemoryPoolBuilder(repo)
        for (id in listOf("s1", "m1", "sub", "auto")) {
            assertEquals("项目 B", pools.buildForSession(sessions, id).session)
        }
        val childWrite = write("决定", "继续测试", "session", sessionId = "sub", runSource = RunSource.SUBAGENT)
        assertFalse(childWrite.isError)
        assertTrue("继续测试" in repo.getFile(scope, MemoryCategory.COMPREHENSIVE, "决定")!!.body)
    }

    @Test
    fun `MEMORY 全局沉淀无父级时两域全关只写 GLOBAL`() = suspendToolTest {
        val sessionResult = write(
            "本局约定", "- 临时\n", scope = "session",
            sessionId = "global-memory", runSource = RunSource.MEMORY, rootSessionId = null,
        )
        assertTrue(sessionResult.isError)
        assertTrue("会话语境" in sessionResult.text)

        val assistantResult = write(
            "背景", "- 设定\n",
            sessionId = "global-memory", runSource = RunSource.MEMORY, rootSessionId = null,
        )
        assertTrue(assistantResult.isError)
        assertTrue("没有选中助手" in assistantResult.text)

        val globalResult = write(
            "世界大事", "- 公共信息\n", scope = "global",
            sessionId = "global-memory", runSource = RunSource.MEMORY, rootSessionId = null,
        )
        assertFalse(globalResult.isError)
        assertEquals(1, fileDao.files.values.count { it.scopeType == "GLOBAL" })
    }
}

private fun suspendToolTest(block: suspend () -> Unit) = kotlinx.coroutines.runBlocking { block() }
