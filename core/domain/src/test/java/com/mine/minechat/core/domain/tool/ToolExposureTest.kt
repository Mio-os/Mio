package com.mine.minechat.core.domain.tool

import com.mine.minechat.core.model.ToolDefinition
import com.mine.minechat.core.model.ToolResultContent
import com.mine.minechat.core.model.ToolSource
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * #67 工具按需暴露·纯函数面：residentTools（常驻解析）与 poolTools（池子准入）。
 * 语义 = 方案 D1/D2：常驻开关 ∩ 池子 - 排除集；本地组开关管准入、MCP 按 server id 过滤。
 */
class ToolExposureTest {

    private class FakeTool(name: String, group: String, source: ToolSource = ToolSource.LOCAL) : Tool {
        override val definition = ToolDefinition(
            name = name,
            description = "",
            inputSchema = JsonObject(emptyMap()),
            source = source,
            group = group,
        )

        override suspend fun invoke(arguments: JsonObject): ToolResultContent = TODO()
    }

    private class FakeCatalog(private val tools: List<Tool>) : ToolCatalog {
        val refreshed = mutableListOf<List<String>>()
        override fun all(): List<Tool> = tools
        override fun findByName(name: String): Tool? = tools.firstOrNull { it.definition.name == name }
        override suspend fun refreshMCP(serverIds: List<String>) {
            refreshed += serverIds
        }
    }

    // ---- residentTools ----

    @Test
    fun `缺省名录=null 时用 DEFAULT_RESIDENT`() {
        val pool = listOf(
            FakeTool(SEARCH_TOOL_NAME, "search"),
            FakeTool("workenv_read_file", "workenv"),
            FakeTool("moegirl_search", "moegirl"),
        )
        val resident = residentTools(pool, null)
        assertEquals(listOf(SEARCH_TOOL_NAME, "workenv_read_file"), resident.map { it.definition.name }, "null = 缺省 6 件 ∩ 池子")
    }

    @Test
    fun `显式空集=纯聊天（短路返回空）`() {
        val pool = listOf(FakeTool(SEARCH_TOOL_NAME, "search"))
        assertTrue(residentTools(pool, emptySet()).isEmpty(), "空集短路，不进全表过滤")
    }

    @Test
    fun `显式集合按名过滤且排除集摘除`() {
        val pool = listOf(
            FakeTool("a", "ga"),
            FakeTool("b", "gb"),
            FakeTool("c", "gc"),
        )
        val resident = residentTools(pool, setOf("a", "b", "c"), excluded = setOf("b"))
        assertEquals(listOf("a", "c"), resident.map { it.definition.name }, "子代理排除集（如摘 agent_run）在此生效")
    }

    // ---- poolTools ----

    @Test
    fun `本地组开关null=全组入池`() = runBlocking {
        val catalog = FakeCatalog(
            listOf(
                FakeTool("a", "ga"),
                FakeTool("b", "gb"),
                FakeTool("m", "srv-1", ToolSource.MCP),
            ),
        )
        val pooled = catalog.poolTools(pooledLocalGroups = null, mcpServerIds = listOf("srv-1"))
        assertEquals(listOf("a", "b", "m"), pooled.map { it.definition.name })
    }

    @Test
    fun `本地组开关收窄只留命中组`() = runBlocking {
        val catalog = FakeCatalog(
            listOf(
                FakeTool("a", "ga"),
                FakeTool("b", "gb"),
            ),
        )
        val pooled = catalog.poolTools(pooledLocalGroups = setOf("gb"), mcpServerIds = emptyList())
        assertEquals(listOf("b"), pooled.map { it.definition.name }, "未入池组被剔除（准入闸同源判定）")
    }

    @Test
    fun `MCP 按 server id 过滤且 refreshMCP 只收启用清单`() = runBlocking {
        val catalog = FakeCatalog(
            listOf(
                FakeTool("m1", "srv-1", ToolSource.MCP),
                FakeTool("m2", "srv-2", ToolSource.MCP),
            ),
        )
        val pooled = catalog.poolTools(pooledLocalGroups = null, mcpServerIds = listOf("srv-1"))
        assertEquals(listOf("m1"), pooled.map { it.definition.name }, "关掉的 server 即便缓存还在也不进池")
        assertEquals(listOf(listOf("srv-1")), catalog.refreshed, "refreshMCP 收到的就是启用清单（发现语义统一）")
    }
}
