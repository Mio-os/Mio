package com.mine.mio.core.domain.tool

import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.ToolSource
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

        override suspend fun invoke(arguments: JsonObject, call: com.mine.mio.core.domain.tool.ToolCallContext): ToolResultContent = TODO()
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

    // ---- 常驻例外表（D7）已于 2026-11-10 退役：常驻只认勾选组，工具级例外契约随之删除 ----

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

    @Test
    fun `激活工具严格按揭示顺序尾追不按pool插队重排`() {
        val pool = listOf(
            FakeTool(SEARCH_TOOL_NAME, AGENT_TOOL_ID),
            FakeTool("alpha_tool", MOEGIRL_TOOL_ID),
            FakeTool("beta_tool", MOEGIRL_TOOL_ID),
            FakeTool("gamma_tool", MOEGIRL_TOOL_ID),
        )
        val registry = ToolRevealRegistry()
        registry.reveal("s1", listOf("gamma_tool"))
        val first = residentToolsWithRevealed(pool, listOf(AGENT_TOOL_ID), registry.revealed("s1"))
        assertEquals(listOf(SEARCH_TOOL_NAME, "gamma_tool"), first.map { it.definition.name })

        // 新揭示排在 pool 前面的 alpha_tool，必须追加到 gamma_tool 之后，不得插队重排
        registry.reveal("s1", listOf("alpha_tool", "gamma_tool"))
        val second = residentToolsWithRevealed(pool, listOf(AGENT_TOOL_ID), registry.revealed("s1"))
        assertEquals(
            listOf(SEARCH_TOOL_NAME, "gamma_tool", "alpha_tool"),
            second.map { it.definition.name },
            "已揭示工具按首次揭示顺序只追加，保住 tools 前缀稳定性",
        )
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
    fun `禁用轴退役——池内工具全量在场`() = runBlocking {
        val catalog = FakeCatalog(
            listOf(
                FakeTool("a", "ga"),
                FakeTool("b", "gb"),
                FakeTool("m1", "srv-1", ToolSource.MCP),
            ),
        )
        val pooled = catalog.poolTools(mcpServerIds = listOf("srv-1"))
        assertEquals(listOf("a", "b", "m1"), pooled.map { it.definition.name }, "D7 禁用轴退役（2026-11-10）：存在即入池可搜")
    }

    // ---- 插件源（D2：插件工具与本地同池同暴露模型） ----

    @Test
    fun `插件工具恒入池`() = runBlocking {
        val catalog = FakeCatalog(listOf(FakeTool("p_tool", "weather", ToolSource.PLUGIN)))
        val pooled = catalog.poolTools(mcpServerIds = emptyList())
        assertEquals(listOf("p_tool"), pooled.map { it.definition.name }, "PLUGIN 源 100% 入池（安装即准入）")
    }

    @Test
    fun `插件工具经勾选组常驻`() {
        val pool = listOf(FakeTool("p_tool", "weather", ToolSource.PLUGIN))
        assertEquals(
            listOf("p_tool"),
            residentTools(pool, listOf("weather")).map { it.definition.name },
            "插件组 id 勾选 = 整组常驻",
        )
    }
}