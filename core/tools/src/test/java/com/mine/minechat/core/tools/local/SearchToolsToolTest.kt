package com.mine.minechat.core.tools.local

import com.mine.minechat.core.domain.repository.McpServerRepository
import com.mine.minechat.core.domain.repository.ToolDescriptionRepository
import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.domain.tool.ToolCatalog
import com.mine.minechat.core.model.McpServer
import com.mine.minechat.core.model.ToolDefinition
import com.mine.minechat.core.model.ToolSource
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * #67 揭示通道契约（终版）：搜**池子**（本地 100% 入池 + enabled server 的 MCP）——
 * 本地工具全可搜（常驻与否不影响，本工具不感知助手勾选）；禁用 server 的 MCP 工具不进池；
 * name 精确命中；空命中给可读提示；空 query 拒绝。
 */
class SearchToolsToolTest {

    private class FakeTool(name: String, group: String, description: String, source: ToolSource = ToolSource.LOCAL) : Tool {
        override val definition = ToolDefinition(
            name = name,
            description = description,
            inputSchema = buildJsonObject { put("type", "object") },
            source = source,
            group = group,
        )

        override suspend fun invoke(arguments: JsonObject) = TODO()
    }

    private class FakeCatalog(private val tools: List<Tool>) : ToolCatalog {
        override fun all(): List<Tool> = tools
        override fun findByName(name: String): Tool? = tools.firstOrNull { it.definition.name == name }
        override suspend fun refreshMCP(serverIds: List<String>) = Unit
    }

    private class FakeMcpRepo(list: List<McpServer> = emptyList()) : McpServerRepository {
        private val flow = MutableStateFlow(list)
        override val servers: Flow<List<McpServer>> = flow
        override suspend fun getById(id: String): McpServer? = flow.value.firstOrNull { it.id == id }
        override suspend fun upsert(server: McpServer) = Unit
        override suspend fun delete(id: String) = Unit
    }

    private class FakeDescriptionRepo : ToolDescriptionRepository {
        override val overrides = MutableStateFlow<Map<String, String>>(emptyMap())
        override suspend fun setOverride(toolName: String, description: String) = Unit
    }

    private fun searchTool(
        catalog: FakeCatalog,
        mcp: FakeMcpRepo = FakeMcpRepo(),
        descriptions: FakeDescriptionRepo = FakeDescriptionRepo(),
    ) = SearchToolsTool(
        catalog = lazy { catalog },
        mcpServerRepo = mcp,
        descriptionRepo = descriptions,
    )

    private fun query(text: String): JsonObject = buildJsonObject { put("query", text) }

    @Test
    fun `空关键词拒绝`() = runBlocking {
        val result = searchTool(catalogOf(FakeTool("a", "ga", "描述"))).invoke(query(" "))
        assertTrue(result.isError)
    }

    @Test
    fun `本地工具全可搜（常驻与否不影响——本工具不感知助手勾选）`() = runBlocking {
        val catalog = catalogOf(
            FakeTool("workenv_read_file", "workenv", "读文件"),
            FakeTool("moegirl_search", "moegirl", "萌娘百科搜索"),
        )
        val result = searchTool(catalog).invoke(query("search"))
        assertFalse(result.isError)
        assertTrue(result.text.contains("moegirl_search"))
    }

    @Test
    fun `禁用server的MCP工具搜不到`() = runBlocking {
        val mcp = FakeMcpRepo(listOf(McpServer(id = "srv-1", name = "S1", enabled = false)))
        val catalog = catalogOf(
            FakeTool("m_tool", "srv-1", "远端工具", ToolSource.MCP),
            FakeTool("moegirl_search", "moegirl", "萌娘百科搜索"),
        )
        val result = searchTool(catalog, mcp = mcp).invoke(query("远端"))
        assertFalse(result.text.contains("m_tool"), "server 关闭 ⇒ 不进池（enabled 清单不含它）")
    }

    @Test
    fun `name精确命中`() = runBlocking {
        val catalog = catalogOf(
            FakeTool("moegirl_search", "moegirl", "搜索"),
            FakeTool("memory_write", "memory", "写入长期记忆"),
        )
        val result = searchTool(catalog).invoke(query("moegirl_search"))
        assertTrue(result.text.contains("moegirl_search"), "精确名命中（score 100）")
        assertFalse(result.text.contains("memory_write"), "与 query 无关的工具不出现")
    }

    @Test
    fun `空命中给可读提示`() = runBlocking {
        val result = searchTool(catalogOf(FakeTool("a", "ga", "无关"))).invoke(query("不存在的工具"))
        assertFalse(result.isError)
        assertTrue(result.text.contains("没有匹配"), "空命中是正常结果不是错误，给可读建议")
    }

    private fun catalogOf(vararg tools: Tool) = FakeCatalog(tools.toList())
}
