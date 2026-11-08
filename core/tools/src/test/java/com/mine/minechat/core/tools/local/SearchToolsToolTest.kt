package com.mine.minechat.core.tools.local

import com.mine.minechat.core.domain.repository.McpServerRepository
import com.mine.minechat.core.domain.repository.ToolDescriptionRepository
import com.mine.minechat.core.domain.repository.ToolSettingsRepository
import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.domain.tool.ToolCallContext
import com.mine.minechat.core.domain.tool.ToolCatalog
import com.mine.minechat.core.domain.tool.ToolRevealRegistry
import com.mine.minechat.core.model.McpServer
import com.mine.minechat.core.model.ToolDefinition
import com.mine.minechat.core.model.ToolSource
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// 揭示通道契约（激活制）：搜池子 + 命中写会话激活集（无上下文只回结果不记）；
// 禁用 server 的 MCP 不进池；name 精确命中；空命中可读提示；空 query 拒绝。
class SearchToolsToolTest {

    private class FakeTool(name: String, group: String, description: String, source: ToolSource = ToolSource.LOCAL) : Tool {
        override val definition = ToolDefinition(
            name = name,
            description = description,
            inputSchema = buildJsonObject { put("type", "object") },
            source = source,
            group = group,
        )

        override suspend fun invoke(arguments: JsonObject, call: ToolCallContext) = TODO()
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

    private class FakeSettingsRepo(disabled: Set<String> = emptySet()) : ToolSettingsRepository {
        private val disabledFlow = MutableStateFlow(disabled)
        override val hanimeCookie: Flow<String> = MutableStateFlow("")
        override suspend fun setHanimeCookie(cookie: String) = Unit
        override val mcpLongTaskServerIds: Flow<Set<String>> = MutableStateFlow(emptySet())
        override suspend fun setMcpLongTask(serverId: String, enabled: Boolean) = Unit
        override val disabledToolNames: Flow<Set<String>> = disabledFlow
        override suspend fun setToolDisabled(name: String, disabled: Boolean) = Unit
        override val residentExtraToolNames: Flow<Set<String>> = MutableStateFlow(emptySet())
        override suspend fun setToolResidentExtra(name: String, resident: Boolean) = Unit
    }

    private fun searchTool(
        catalog: FakeCatalog,
        mcp: FakeMcpRepo = FakeMcpRepo(),
        descriptions: FakeDescriptionRepo = FakeDescriptionRepo(),
        registry: ToolRevealRegistry = ToolRevealRegistry(),
        settings: FakeSettingsRepo = FakeSettingsRepo(),
    ) = SearchToolsTool(
        catalog = lazy { catalog },
        mcpServerRepo = mcp,
        descriptionRepo = descriptions,
        revealRegistry = registry,
        settingsRepo = settings,
    ) to registry

    private fun query(text: String): JsonObject = buildJsonObject { put("query", text) }

    // 直调助手：显式构造调用身份（空串 = 无会话直调哨兵）
    private suspend fun Tool.invokeWith(arguments: JsonObject, sessionId: String) =
        invoke(arguments, ToolCallContext(tool = this, name = definition.name, arguments = arguments, sessionId = sessionId))

    @Test
    fun `空关键词拒绝`() = runBlocking {
        val (tool, _) = searchTool(catalogOf(FakeTool("a", "ga", "描述")))
        val result = tool.invokeWith(query(" "), "")
        assertTrue(result.isError)
    }

    @Test
    fun `本地工具全可搜（常驻与否不影响——本工具不感知助手勾选）`() = runBlocking {
        val catalog = catalogOf(
            FakeTool("workenv_read_file", "workenv", "读文件"),
            FakeTool("moegirl_search", "moegirl", "萌娘百科搜索"),
        )
        val (tool, _) = searchTool(catalog)
        val result = tool.invokeWith(query("search"), "")
        assertFalse(result.isError)
        assertTrue(result.text.contains("moegirl_search"))
    }

    @Test
    fun `会话上下文在场时命中写激活集`() = runBlocking {
        val catalog = catalogOf(
            FakeTool("moegirl_search", "moegirl", "萌娘百科搜索"),
            FakeTool("moegirl_page", "moegirl", "萌娘条目页"),
        )
        val (tool, registry) = searchTool(catalog)
        val result = tool.invokeWith(query("search"), "s1")
        assertTrue(result.text.contains("已加入本会话可用工具列表"), "结果文本告知模型下一步可调")
        assertFalse(result.text.contains("参数 schema"), "瘦身契约：激活制下声明是唯一权威通道，结果文本不带 schema（双份冗余）")
        assertEquals(setOf("moegirl_search"), registry.revealed("s1"), "命中件按会话记入激活集")
    }

    @Test
    fun `无会话上下文只回结果不记激活`() = runBlocking {
        val catalog = catalogOf(FakeTool("moegirl_search", "moegirl", "萌娘百科搜索"))
        val (tool, registry) = searchTool(catalog)
        val result = tool.invokeWith(query("search"), "")
        assertFalse(result.isError)
        assertEquals(emptySet<String>(), registry.revealed("s1"), "无会话身份（测试/直调）不写激活")
    }

    @Test
    fun `禁用server的MCP工具搜不到`() = runBlocking {
        val mcp = FakeMcpRepo(listOf(McpServer(id = "srv-1", name = "S1", enabled = false)))
        val catalog = catalogOf(
            FakeTool("m_tool", "srv-1", "远端工具", ToolSource.MCP),
            FakeTool("moegirl_search", "moegirl", "萌娘百科搜索"),
        )
        val (tool, _) = searchTool(catalog, mcp = mcp)
        val result = tool.invokeWith(query("远端"), "")
        assertFalse(result.text.contains("m_tool"), "server 关闭 ⇒ 不进池（enabled 清单不含它）")
    }

    @Test
    fun `name精确命中`() = runBlocking {
        val catalog = catalogOf(
            FakeTool("moegirl_search", "moegirl", "搜索"),
            FakeTool("memory_write", "memory", "写入长期记忆"),
        )
        val (tool, _) = searchTool(catalog)
        val result = tool.invokeWith(query("moegirl_search"), "")
        assertTrue(result.text.contains("moegirl_search"), "精确名命中（score 100）")
        assertFalse(result.text.contains("memory_write"), "与 query 无关的工具不出现")
    }

    @Test
    fun `空命中给可读提示`() = runBlocking {
        val (tool, _) = searchTool(catalogOf(FakeTool("a", "ga", "无关")))
        val result = tool.invokeWith(query("不存在的工具"), "")
        assertFalse(result.isError)
        assertTrue(result.text.contains("没有匹配"), "空命中是正常结果不是错误，给可读建议")
    }

    @Test
    fun `禁用件搜不到——池外`() = runBlocking {
        val catalog = catalogOf(
            FakeTool("moegirl_search", "moegirl", "萌娘百科搜索"),
            FakeTool("moegirl_page", "moegirl", "萌娘条目页"),
        )
        val (tool, registry) = searchTool(catalog, settings = FakeSettingsRepo(disabled = setOf("moegirl_search")))
        val result = tool.invokeWith(query("moegirl"), "s1")
        assertFalse(result.text.contains("moegirl_search"), "禁用件不进池（搜不到）")
        assertFalse(registry.revealed("s1").contains("moegirl_search"), "禁用件不写激活集")
    }

    private fun catalogOf(vararg tools: Tool) = FakeCatalog(tools.toList())
}
