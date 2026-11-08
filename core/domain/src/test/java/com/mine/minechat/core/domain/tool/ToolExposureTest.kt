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
// 归位口径（2026-11-06）：search_tools 归 Agent 组不再恒驻；默认全关 = 空勾选零工具。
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
            FakeTool("moegirl_search", MOEGIRL_TOOL_ID),
            FakeTool("memory_write", MEMORY_TOOL_ID),
            FakeTool("m_tool", "srv-1", ToolSource.MCP),
        )
        val resident = residentTools(pool, listOf(MOEGIRL_TOOL_ID))
        assertEquals(listOf("moegirl_search"), resident.map { it.definition.name }, "只进勾选组的本地工具")
    }

    @Test
    fun `空勾选零工具——默认全关`() {
        val pool = listOf(
            FakeTool(SEARCH_TOOL_NAME, AGENT_TOOL_ID),
            FakeTool("moegirl_search", MOEGIRL_TOOL_ID),
            FakeTool("memory_read", MEMORY_TOOL_ID),
        )
        val resident = residentTools(pool, emptyList())
        assertTrue(resident.isEmpty(), "默认全关 = 零工具注入（用户手开才进上下文）")
    }

    @Test
    fun `MCP 工具永不常驻`() {
        val pool = listOf(FakeTool("m_tool", "srv-1", ToolSource.MCP))
        assertTrue(residentTools(pool, listOf("srv-1")).isEmpty(), "MCP 准入=server.enabled 只管入池；常驻面无 MCP")
    }

    // ---- 常驻例外表（D7：注入粒度组级 → 工具级） ----

    @Test
    fun `例外件无论勾组与否恒常驻`() {
        val pool = listOf(
            FakeTool("workenv_read_file", "workenv"),
            FakeTool("workenv_shell", "workenv"),
        )
        val resident = residentTools(pool, emptyList(), extraNames = setOf("workenv_read_file"))
        assertEquals(listOf("workenv_read_file"), resident.map { it.definition.name }, "空勾组下例外件照常驻（工具级粒度）")
    }

    @Test
    fun `例外表不捞 MCP——常驻面恒无 MCP`() {
        val pool = listOf(FakeTool("m_tool", "srv-1", ToolSource.MCP))
        assertTrue(residentTools(pool, emptyList(), extraNames = setOf("m_tool")).isEmpty(), "MCP 不常驻是铁律，例外表也改不动")
    }

    @Test
    fun `例外件与勾选组并集去重`() {
        val pool = listOf(
            FakeTool("a", "ga"),
            FakeTool("b", "gb"),
        )
        val resident = residentToolsWithRevealed(pool, listOf("ga"), revealedNames = emptySet(), extraNames = setOf("a", "b"))
        assertEquals(setOf("a", "b"), resident.map { it.definition.name }.toSet(), "勾组件 ∪ 例外件，不重复")
    }

    // ---- residentToolsWithRevealed（激活制：常驻 ∪ 激活） ----

    @Test
    fun `激活件下一轮并入声明`() {
        val pool = listOf(
            FakeTool(SEARCH_TOOL_NAME, AGENT_TOOL_ID),
            FakeTool("moegirl_search", MOEGIRL_TOOL_ID),
            FakeTool("moegirl_page", MOEGIRL_TOOL_ID),
        )
        val tools = residentToolsWithRevealed(pool, residentGroups = listOf(AGENT_TOOL_ID), revealedNames = setOf("moegirl_page"))
        assertEquals(
            listOf(SEARCH_TOOL_NAME, "moegirl_page"),
            tools.map { it.definition.name },
            "Agent 组常驻含搜索器；命中件激活后与常驻并列声明",
        )
    }

    @Test
    fun `激活件与常驻去重且MCP也可激活`() {
        val pool = listOf(
            FakeTool(SEARCH_TOOL_NAME, AGENT_TOOL_ID),
            FakeTool("moegirl_search", MOEGIRL_TOOL_ID),
            FakeTool("m_tool", "srv-1", ToolSource.MCP),
        )
        // moegirl_search 已常驻（勾组）且又被激活 → 只声明一次；MCP 件仅靠激活进声明
        val tools = residentToolsWithRevealed(
            pool,
            residentGroups = listOf(AGENT_TOOL_ID, MOEGIRL_TOOL_ID),
            revealedNames = setOf("moegirl_search", "m_tool"),
        )
        assertEquals(listOf(SEARCH_TOOL_NAME, "moegirl_search", "m_tool"), tools.map { it.definition.name })
    }

    @Test
    fun `空激活集就是纯常驻`() {
        val pool = listOf(
            FakeTool(SEARCH_TOOL_NAME, AGENT_TOOL_ID),
            FakeTool("moegirl_search", MOEGIRL_TOOL_ID),
        )
        val tools = residentToolsWithRevealed(pool, listOf(AGENT_TOOL_ID, MOEGIRL_TOOL_ID), revealedNames = emptySet())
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

    @Test
    fun `禁用件不进池——本地与 MCP 同判`() = runBlocking {
        val catalog = FakeCatalog(
            listOf(
                FakeTool("a", "ga"),
                FakeTool("b", "gb"),
                FakeTool("m1", "srv-1", ToolSource.MCP),
            ),
        )
        val pooled = catalog.poolTools(mcpServerIds = listOf("srv-1"), disabledNames = setOf("a", "m1"))
        assertEquals(listOf("b"), pooled.map { it.definition.name }, "禁用 = 池外（搜不到），本地与 MCP 一致")
    }

    // ---- 插件源（D2：插件工具与本地同池同暴露模型） ----

    @Test
    fun `插件工具恒入池`() = runBlocking {
        val catalog = FakeCatalog(listOf(FakeTool("p_tool", "weather", ToolSource.PLUGIN)))
        val pooled = catalog.poolTools(mcpServerIds = emptyList())
        assertEquals(listOf("p_tool"), pooled.map { it.definition.name }, "PLUGIN 源 100% 入池（安装即准入）")
    }

    @Test
    fun `插件工具可经勾选组或例外表常驻`() {
        val pool = listOf(FakeTool("p_tool", "weather", ToolSource.PLUGIN))
        assertEquals(
            listOf("p_tool"),
            residentTools(pool, listOf("weather")).map { it.definition.name },
            "插件组 id 勾选 = 整组常驻",
        )
        assertEquals(
            listOf("p_tool"),
            residentTools(pool, emptyList(), extraNames = setOf("p_tool")).map { it.definition.name },
            "例外表单件常驻",
        )
    }
}