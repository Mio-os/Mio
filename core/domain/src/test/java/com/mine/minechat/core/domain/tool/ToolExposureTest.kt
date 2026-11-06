package com.mine.minechat.core.domain.tool

import com.mine.minechat.core.model.ToolDefinition
import com.mine.minechat.core.model.ToolResultContent
import com.mine.minechat.core.model.ToolSource
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// 工具按需暴露纯函数面测试：residentTools（组级常驻）与 poolTools（本地全入池 + MCP 按 server 过滤）
class ToolExposureTest {

    private class FakeTool(name: String, group: String, source: ToolSource = ToolSource.LOCAL) : Tool {
        override val definition = ToolDefinition(
            name = name,
            description = "",
            inputSchema = JsonObject(emptyMap()),
            source = source,
            group = group,
        )

        override suspend fun invoke(arguments: JsonObject, call: com.mine.minechat.core.domain.tool.ToolCallContext): ToolResultContent = TODO()
    }

    private class FakeCatalog(private val tools: List<Tool>) : ToolCatalog {
        val refreshed = mutableListOf<List<String>>()
        override fun all(): List<Tool> = tools
        override fun findByName(name: String): Tool? = tools.firstOrNull { it.definition.name == name }
        override suspend fun refreshMCP(serverIds: List<String>) {
            refreshed += serverIds
        }
    }

    // ---- residentTools（组级常驻） ----

    @Test
    fun `本地工具按勾选组进上下文`() {
        val pool = listOf(
            FakeTool("moegirl_search", "moegirl"),
            FakeTool("memory_write", "memory"),
            FakeTool("m_tool", "srv-1", ToolSource.MCP),
        )
        val resident = residentTools(pool, listOf("moegirl"))
        assertEquals(listOf("moegirl_search"), resident.map { it.definition.name }, "只进勾选组的本地工具")
    }

    @Test
    fun `揭示通道恒驻——空勾选也有 search_tools`() {
        val pool = listOf(
            FakeTool(SEARCH_TOOL_NAME, SEARCH_TOOL_ID),
            FakeTool("moegirl_search", "moegirl"),
        )
        val resident = residentTools(pool, emptyList())
        assertEquals(listOf(SEARCH_TOOL_NAME), resident.map { it.definition.name }, "纯聊天档仍恒发搜索器（揭示通道）")
    }

    @Test
    fun `MCP 工具永不常驻`() {
        val pool = listOf(FakeTool("m_tool", "srv-1", ToolSource.MCP))
        assertTrue(residentTools(pool, listOf("srv-1")).isEmpty(), "MCP 准入=server.enabled 只管入池；常驻面无 MCP")
    }

    // ---- residentToolsWithRevealed（激活制：常驻 ∪ 激活） ----

    @Test
    fun `激活件下一轮并入声明`() {
        val pool = listOf(
            FakeTool(SEARCH_TOOL_NAME, SEARCH_TOOL_ID),
            FakeTool("moegirl_search", "moegirl"),
            FakeTool("moegirl_page", "moegirl"),
        )
        val tools = residentToolsWithRevealed(pool, residentGroups = emptyList(), revealedNames = setOf("moegirl_page"))
        assertEquals(
            listOf(SEARCH_TOOL_NAME, "moegirl_page"),
            tools.map { it.definition.name },
            "空勾选档仍恒发搜索器；命中件激活后与常驻并列声明",
        )
    }

    @Test
    fun `激活件与常驻去重且MCP也可激活`() {
        val pool = listOf(
            FakeTool(SEARCH_TOOL_NAME, SEARCH_TOOL_ID),
            FakeTool("moegirl_search", "moegirl"),
            FakeTool("m_tool", "srv-1", ToolSource.MCP),
        )
        // moegirl_search 已常驻（勾组）且又被激活 → 只声明一次；MCP 件仅靠激活进声明
        val tools = residentToolsWithRevealed(
            pool,
            residentGroups = listOf("moegirl"),
            revealedNames = setOf("moegirl_search", "m_tool"),
        )
        assertEquals(listOf(SEARCH_TOOL_NAME, "moegirl_search", "m_tool"), tools.map { it.definition.name })
    }

    @Test
    fun `空激活集就是纯常驻`() {
        val pool = listOf(
            FakeTool(SEARCH_TOOL_NAME, SEARCH_TOOL_ID),
            FakeTool("moegirl_search", "moegirl"),
        )
        val tools = residentToolsWithRevealed(pool, listOf("moegirl"), revealedNames = emptySet())
        assertEquals(listOf(SEARCH_TOOL_NAME, "moegirl_search"), tools.map { it.definition.name })
    }

    // ---- poolTools ----

    @Test
    fun `本地工具恒入池`() = runBlocking {
        val catalog = FakeCatalog(
            listOf(
                FakeTool("a", "ga"),
                FakeTool("b", "gb"),
            ),
        )
        val pooled = catalog.poolTools(mcpServerIds = emptyList())
        assertEquals(listOf("a", "b"), pooled.map { it.definition.name }, "本地 100% 入池（无入池开关）")
    }

    @Test
    fun `MCP 按 server id 过滤且 refreshMCP 只收启用清单`() = runBlocking {
        val catalog = FakeCatalog(
            listOf(
                FakeTool("m1", "srv-1", ToolSource.MCP),
                FakeTool("m2", "srv-2", ToolSource.MCP),
            ),
        )
        val pooled = catalog.poolTools(mcpServerIds = listOf("srv-1"))
        assertEquals(listOf("m1"), pooled.map { it.definition.name }, "关掉的 server 即便缓存还在也不进池")
        assertEquals(listOf(listOf("srv-1")), catalog.refreshed, "refreshMCP 收到的就是启用清单（发现语义统一）")
    }
}
