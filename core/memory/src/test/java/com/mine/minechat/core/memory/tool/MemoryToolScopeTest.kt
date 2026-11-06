package com.mine.minechat.core.memory.tool

import com.mine.minechat.core.domain.repository.MemoryRepository
import com.mine.minechat.core.memory.store.FakeMemoryFileDao
import com.mine.minechat.core.memory.store.FakeMemoryProgressDao
import com.mine.minechat.core.memory.store.FakeMemoryRunDao
import com.mine.minechat.core.memory.store.MemoryRepositoryImpl
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// 工具域栏分流单测：scope 缺省 assistant / category 缺省综合 / 缺省读三段清单按栏分组。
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

    // 直调助手：显式会话身份（空串 = 无会话直调哨兵；记忆域读 resolver，不读会话）
    private suspend fun com.mine.minechat.core.domain.tool.Tool.invokeWith(
        arguments: JsonObject,
    ): com.mine.minechat.core.model.ToolResultContent = invoke(
        arguments,
        com.mine.minechat.core.domain.tool.ToolCallContext(
            tool = this,
            name = definition.name,
            arguments = arguments,
            sessionId = "",
        ),
    )

    private suspend fun write(
        resolver: MemoryContextResolver,
        name: String,
        content: String,
        scope: String? = null,
        category: String? = null,
    ) = MemoryWriteTool(resolver, repo).invokeWith(
        buildJsonObject {
            put("name", name)
            put("content", content)
            scope?.let { put("scope", it) }
            category?.let { put("category", it) }
        },
    )

    @Test
    fun `write 缺省 scope 与 category 落 ASSISTANT 域综合栏`() = suspendToolTest {
        val result = write(FakeResolver(), "背景", "- 已确认的设定\n")
        assertFalse(result.isError)
        assertEquals(1, fileDao.files.values.count { it.scopeType == "ASSISTANT" && it.scopeId == "a1" && it.category == "COMPREHENSIVE" })
        assertEquals(0, fileDao.files.values.count { it.scopeType == "GLOBAL" })
    }

    @Test
    fun `write scope global 加 category profile 落 GLOBAL 域画像栏`() = suspendToolTest {
        val result = write(FakeResolver(), "用户", "- 用户事实\n", scope = "global", category = "profile")
        assertFalse(result.isError)
        assertEquals(1, fileDao.files.values.count { it.scopeType == "GLOBAL" && it.category == "PROFILE" })
        assertEquals(0, fileDao.files.values.count { it.scopeType == "ASSISTANT" })
    }

    @Test
    fun `scope assistant 无助手语境回可读错误`() = suspendToolTest {
        val result = write(FakeResolver(aid = null), "背景", "- 设定\n")
        assertTrue(result.isError)
        assertTrue("没有选中助手" in result.text)
        assertEquals(0, fileDao.files.size)
    }

    @Test
    fun `read 缺省读三段清单且按栏分组（会话 + 角色 + 全局）`() = suspendToolTest {
        write(FakeResolver(), "背景", "- 角色设定\n")
        write(FakeResolver(), "用户", "- 用户事实\n", scope = "global", category = "profile")
        write(FakeResolver(), "本局约定", "- 本局约定\n", scope = "session")
        val read = MemoryReadTool(FakeResolver(), repo).invokeWith(buildJsonObject { })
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
        write(FakeResolver(), "同题", "角色版\n")
        write(FakeResolver(), "同题", "全局版\n", scope = "global")
        write(FakeResolver(), "同题", "画像版\n", scope = "global", category = "profile")
        val assistantRead = MemoryReadTool(FakeResolver(), repo).invokeWith(
            buildJsonObject { put("names", buildJsonArray { add("同题") }) },
        )
        val globalRead = MemoryReadTool(FakeResolver(), repo).invokeWith(
            buildJsonObject {
                put("scope", "global")
                put("names", buildJsonArray { add("同题") })
            },
        )
        val profileRead = MemoryReadTool(FakeResolver(), repo).invokeWith(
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
        write(FakeResolver(), "状态", "- 旧状态\n- 次行\n")
        val result = MemoryEditTool(FakeResolver(), repo).invokeWith(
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
        write(FakeResolver(), "杂记", "角色版\n")
        write(FakeResolver(), "杂记", "全局版\n", scope = "global")
        val result = MemoryDeleteTool(FakeResolver(), repo).invokeWith(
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
        val result = write(FakeResolver(), "本局约定", "- 只在本局有效\n", scope = "session")
        assertFalse(result.isError)
        assertEquals(1, fileDao.files.values.count { it.scopeType == "SESSION" && it.scopeId == "s1" })
    }

    @Test
    fun `read scope session 读会话域文件（同名多域各读各的）`() = suspendToolTest {
        write(FakeResolver(), "同题", "角色版\n")
        write(FakeResolver(), "同题", "全局版\n", scope = "global")
        write(FakeResolver(), "同题", "会话版\n", scope = "session")
        val sessionRead = MemoryReadTool(FakeResolver(), repo).invokeWith(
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
        val result = write(FakeResolver(sid = null), "杂记", "- 临时\n", scope = "session")
        assertTrue(result.isError)
        assertTrue("会话语境" in result.text)
        assertEquals(0, fileDao.files.size)
    }
}

private fun suspendToolTest(block: suspend () -> Unit) = kotlinx.coroutines.runBlocking { block() }
