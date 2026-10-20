package com.mine.minechat.core.memory.tool

import com.mine.minechat.core.domain.repository.MemoryRepository
import com.mine.minechat.core.memory.store.FakeMemoryFileDao
import com.mine.minechat.core.memory.store.FakeMemoryProgressDao
import com.mine.minechat.core.memory.store.FakeMemoryRunDao
import com.mine.minechat.core.memory.store.MemoryRepositoryImpl
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** 工具域分流（3 级 × 2 栏模型）：scope 缺省 assistant / global 显式 / session 会话域 / 无语境可读错误 / 缺省读三段清单。 */
class MemoryToolScopeTest {

    private class FakeResolver(
        private val sid: String? = "s1",
        private val aid: String? = "a1",
    ) : MemoryContextResolver {
        override suspend fun sessionId(): String? = sid
        override suspend fun assistantId(): String? = aid
    }

    private val fileDao = FakeMemoryFileDao()
    private val repo: MemoryRepository = MemoryRepositoryImpl(fileDao, FakeMemoryProgressDao(), FakeMemoryRunDao())

    private suspend fun write(resolver: MemoryContextResolver, path: String, content: String, scope: String? = null) =
        MemoryWriteTool(resolver, repo).invoke(
            buildJsonObject {
                put("path", path)
                put("content", content)
                scope?.let { put("scope", it) }
            },
        )

    @Test
    fun `write 缺省 scope 落 ASSISTANT 域`() = suspendToolTest {
        val result = write(FakeResolver(), "/characters/背景.md", "- 已确认的设定\n")
        assertFalse(result.isError)
        assertEquals(1, fileDao.files.values.count { it.scopeType == "ASSISTANT" && it.scopeId == "a1" })
        assertEquals(0, fileDao.files.values.count { it.scopeType == "GLOBAL" })
    }

    @Test
    fun `write scope global 落 GLOBAL 域`() = suspendToolTest {
        val result = write(FakeResolver(), "/profile.md", "- 用户事实\n", scope = "global")
        assertFalse(result.isError)
        assertEquals(1, fileDao.files.values.count { it.scopeType == "GLOBAL" })
        assertEquals(0, fileDao.files.values.count { it.scopeType == "ASSISTANT" })
    }

    @Test
    fun `scope assistant 无助手语境回可读错误`() = suspendToolTest {
        val result = write(FakeResolver(aid = null), "/characters/背景.md", "- 设定\n")
        assertTrue(result.isError)
        assertTrue("没有选中助手" in result.text)
        assertEquals(0, fileDao.files.size)
    }

    @Test
    fun `read 缺省读三段清单（会话 + 角色 + 全局）`() = suspendToolTest {
        write(FakeResolver(), "/characters/背景.md", "- 角色设定\n")
        write(FakeResolver(), "/profile.md", "- 用户事实\n", scope = "global")
        write(FakeResolver(), "/notes/本局.md", "- 本局约定\n", scope = "session")
        val read = MemoryReadTool(FakeResolver(), repo).invoke(buildJsonObject { })
        val text = read.text
        assertTrue("<memory_session_listing>" in text)
        assertTrue("/notes/本局.md" in text)
        assertTrue("<memory_assistant_listing>" in text)
        assertTrue("/characters/背景.md" in text)
        assertTrue("<memory_listing>" in text)
        assertTrue("/profile.md" in text)
    }

    @Test
    fun `read paths 按 scope 取域文件（同路径两域各读各的）`() = suspendToolTest {
        write(FakeResolver(), "/same.md", "角色版\n")
        write(FakeResolver(), "/same.md", "全局版\n", scope = "global")
        val assistantRead = MemoryReadTool(FakeResolver(), repo).invoke(
            buildJsonObject { put("paths", buildJsonArray { add("/same.md") }) },
        )
        val globalRead = MemoryReadTool(FakeResolver(), repo).invoke(
            buildJsonObject {
                put("scope", "global")
                put("paths", buildJsonArray { add("/same.md") })
            },
        )
        assertTrue("角色版" in assistantRead.text)
        assertTrue("全局版" in globalRead.text)
    }

    @Test
    fun `edit 缺省改角色域文件`() = suspendToolTest {
        write(FakeResolver(), "/state.md", "- 旧状态\n- 次行\n")
        val result = MemoryEditTool(FakeResolver(), repo).invoke(
            buildJsonObject {
                put("path", "/state.md")
                put("old_str", "- 旧状态")
                put("new_str", "- 新状态")
            },
        )
        assertFalse(result.isError)
        assertEquals("- 新状态\n- 次行", fileDao.files.values.first { it.path == "/state.md" }.content.trimEnd('\n'))
    }

    @Test
    fun `delete scope global 删的是全域文件`() = suspendToolTest {
        write(FakeResolver(), "/x.md", "角色版\n")
        write(FakeResolver(), "/x.md", "全局版\n", scope = "global")
        val result = MemoryDeleteTool(FakeResolver(), repo).invoke(
            buildJsonObject {
                put("path", "/x.md")
                put("scope", "global")
            },
        )
        assertFalse(result.isError)
        assertNull(fileDao.files.keys.firstOrNull { it.third == "/x.md" && it.first == "GLOBAL" })
        assertEquals(1, fileDao.files.keys.count { it.third == "/x.md" && it.first == "ASSISTANT" })
    }

    // ---- M3 后演进：session scope 三值 ----

    @Test
    fun `write scope session 落 SESSION 域（会话文件）`() = suspendToolTest {
        val result = write(FakeResolver(), "/notes/本局约定.md", "- 只在本局有效\n", scope = "session")
        assertFalse(result.isError)
        assertEquals(1, fileDao.files.values.count { it.scopeType == "SESSION" && it.scopeId == "s1" })
    }

    @Test
    fun `read scope session 读会话域文件（同路径三域各读各的）`() = suspendToolTest {
        write(FakeResolver(), "/same.md", "角色版\n")
        write(FakeResolver(), "/same.md", "全局版\n", scope = "global")
        write(FakeResolver(), "/same.md", "会话版\n", scope = "session")
        val sessionRead = MemoryReadTool(FakeResolver(), repo).invoke(
            buildJsonObject {
                put("scope", "session")
                put("paths", buildJsonArray { add("/same.md") })
            },
        )
        assertTrue("会话版" in sessionRead.text)
        assertTrue("角色版" !in sessionRead.text)
    }

    @Test
    fun `scope session 无会话语境回可读错误`() = suspendToolTest {
        val result = write(FakeResolver(sid = null), "/notes/x.md", "- 临时\n", scope = "session")
        assertTrue(result.isError)
        assertTrue("会话语境" in result.text)
        assertEquals(0, fileDao.files.size)
    }
}

private fun suspendToolTest(block: suspend () -> Unit) = kotlinx.coroutines.runBlocking { block() }
