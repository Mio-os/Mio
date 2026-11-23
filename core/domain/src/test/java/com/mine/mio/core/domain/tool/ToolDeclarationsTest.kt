package com.mine.mio.core.domain.tool

import com.mine.mio.core.domain.repository.McpServerRepository
import com.mine.mio.core.domain.repository.ToolDescriptionRepository
import com.mine.mio.core.model.McpServer
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.ProviderType
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolSource
import com.mine.mio.core.model.withNativeWebSearchEnabled
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

class ToolDeclarationsTest {
    @Test
    fun `catalog descriptions and schemas are shared across steps and honor reveal scope and server enable state`() = runBlocking {
        val locals = tool("read", "workspace", ToolSource.LOCAL)
        val plugin = tool("plugin", "plugin-group", ToolSource.PLUGIN)
        val mcp = tool("mcp", "server", ToolSource.MCP)
        val hidden = tool("other", "other", ToolSource.LOCAL)
        val catalog = object : ToolCatalog {
            override fun all() = listOf(locals, plugin, mcp, hidden)
            override fun findByName(name: String) = all().firstOrNull { it.definition.name == name }
            override suspend fun refreshMCP(serverIds: List<String>) = Unit
        }
        val serverRows = MutableStateFlow(listOf(McpServer("server", "test", enabled = true)))
        val servers = object : McpServerRepository {
            override val servers = serverRows
            override suspend fun getById(id: String) = serverRows.value.firstOrNull { it.id == id }
            override suspend fun upsert(server: McpServer) = error("unused")
            override suspend fun delete(id: String) = error("unused")
        }
        val descriptions = object : ToolDescriptionRepository {
            override val overrides = MutableStateFlow(mapOf("read" to "user text"))
            override suspend fun setOverride(toolName: String, description: String) = error("unused")
        }
        val dispatcher = object : ToolDispatcher {
            override suspend fun filterOffers(identity: TurnIdentity, definitions: List<ToolDefinition>) =
                definitions.filterNot { it.name == "other" }
            override suspend fun dispatch(name: String, arguments: JsonObject, identity: TurnIdentity, callId: String?) =
                error("unused")
        }
        val reveal = ToolRevealRegistry()
        reveal.reveal("target", listOf("mcp"))
        val resolver = ToolDeclarations(catalog, dispatcher, descriptions, servers, reveal)
        val provider = Provider("p", "test", ProviderType.OpenAI)
        val model = ModelInfo("m", "wire", "test", provider.id)
        val target = TurnIdentity("target")
        val task = target.copy(toolScopeId = "task")
        val groups = listOf("workspace", "plugin-group")
        val direct = resolver.resolve(target, groups, model, provider)
        assertEquals(listOf("read", "plugin", "mcp"), direct.map { it.name })
        assertEquals(listOf("plugin"), resolver.resolve(target, emptyList(), model, provider,
            selectedNames = setOf("plugin", "other")).map { it.name })
        val initialTask = resolver.resolve(task, groups, model, provider)
        assertEquals(direct.take(2), initialTask)
        assertEquals("user text", initialTask.first().description)
        assertSame(locals.definition.inputSchema, initialTask.first().inputSchema)

        reveal.reveal("task", listOf("mcp", "other"))
        assertEquals(direct, resolver.resolve(task, groups, model, provider))
        serverRows.value = serverRows.value.map { it.copy(enabled = false) }
        assertEquals(initialTask, resolver.resolve(target, groups, model, provider))
        assertEquals(initialTask, resolver.resolve(task, groups, model, provider))
    }

    @Test
    fun `no tools or unrevealed session never refreshes enabled MCP servers`() = runBlocking {
        val local = tool("read", "workspace", ToolSource.LOCAL)
        val mcp = tool("mcp", "server", ToolSource.MCP)
        val refreshed = mutableListOf<List<String>>()
        val catalog = object : ToolCatalog {
            override fun all() = listOf(local, mcp)
            override fun findByName(name: String) = all().firstOrNull { it.definition.name == name }
            override suspend fun refreshMCP(serverIds: List<String>) {
                refreshed += serverIds
            }
        }
        val servers = object : McpServerRepository {
            override val servers = MutableStateFlow(listOf(McpServer("server", "test", enabled = true)))
            override suspend fun getById(id: String) = servers.value.firstOrNull { it.id == id }
            override suspend fun upsert(server: McpServer) = error("unused")
            override suspend fun delete(id: String) = error("unused")
        }
        val descriptions = object : ToolDescriptionRepository {
            override val overrides = MutableStateFlow<Map<String, String>>(emptyMap())
            override suspend fun setOverride(toolName: String, description: String) = error("unused")
        }
        val dispatcher = object : ToolDispatcher {
            override suspend fun filterOffers(identity: TurnIdentity, definitions: List<ToolDefinition>) = definitions
            override suspend fun dispatch(name: String, arguments: JsonObject, identity: TurnIdentity, callId: String?) = error("unused")
        }
        val reveal = ToolRevealRegistry()
        val resolver = ToolDeclarations(catalog, dispatcher, descriptions, servers, reveal)
        val provider = Provider("p", "test", ProviderType.OpenAI)
        val model = ModelInfo("m", "wire", "test", provider.id)
        val session = TurnIdentity("s-no-tools")

        // 无任何工具组且未揭示时：直接返回空，绝不刷新 MCP
        assertEquals(emptyList(), resolver.resolve(session, emptyList(), model, provider))
        assertEquals(emptyList(), refreshed)

        // 仅勾选本地常驻组、尚未通过 search_tools 揭示隐藏工具时：同样不刷新 MCP
        assertEquals(listOf("read"), resolver.resolve(session, listOf("workspace"), model, provider).map { it.name })
        assertEquals(emptyList(), refreshed)

        // 揭示 MCP 工具后才触发 refreshMCP
        reveal.reveal("s-no-tools", listOf("mcp"))
        assertEquals(listOf("read", "mcp"), resolver.resolve(session, listOf("workspace"), model, provider).map { it.name })
        assertEquals(listOf(listOf("server")), refreshed)
    }

    @Test
    fun `search and declarations share automation and internal tool visibility`() {
        val definition = tool("schedule_create", SCHEDULE_TOOL_ID, ToolSource.LOCAL).definition
        val user = TurnIdentity("s", context = com.mine.mio.core.model.RunContext.user("s"))
        assertEquals(true, modelVisibleTool(definition, user))
        assertEquals(false, modelVisibleTool(definition, user.copy(
            context = user.context.copy(automationTaskId = "task"))))
        assertEquals(false, modelVisibleTool(definition.copy(
            name = com.mine.mio.core.domain.prompt.memory.StorySceneMemory.TOOL), user))
    }

    @Test
    fun `Gemini 3 and 4 allow tools with native web search while Gemini 2_5 stays search-only`() = runBlocking {
        val local = tool("read", "workspace", ToolSource.LOCAL)
        val catalog = object : ToolCatalog {
            override fun all() = listOf(local)
            override fun findByName(name: String) = all().firstOrNull { it.definition.name == name }
            override suspend fun refreshMCP(serverIds: List<String>) = Unit
        }
        val servers = object : McpServerRepository {
            override val servers = MutableStateFlow<List<McpServer>>(emptyList())
            override suspend fun getById(id: String) = null
            override suspend fun upsert(server: McpServer) = error("unused")
            override suspend fun delete(id: String) = error("unused")
        }
        val descriptions = object : ToolDescriptionRepository {
            override val overrides = MutableStateFlow<Map<String, String>>(emptyMap())
            override suspend fun setOverride(toolName: String, description: String) = error("unused")
        }
        val dispatcher = object : ToolDispatcher {
            override suspend fun filterOffers(identity: TurnIdentity, definitions: List<ToolDefinition>) = definitions
            override suspend fun dispatch(name: String, arguments: JsonObject, identity: TurnIdentity, callId: String?) = error("unused")
        }
        val resolver = ToolDeclarations(catalog, dispatcher, descriptions, servers, ToolRevealRegistry())
        val google = Provider("g", "Google", ProviderType.Google)
        val session = TurnIdentity("s-gemini")
        val g25 = ModelInfo("m25", "gemini-2.5-flash", "2.5", google.id).withNativeWebSearchEnabled(true)
        val g3 = ModelInfo("m3", "gemini-3-flash-preview", "3", google.id).withNativeWebSearchEnabled(true)
        val g4 = ModelInfo("m4", "gemini-4-hydrogen", "4", google.id).withNativeWebSearchEnabled(true)

        assertEquals(emptyList(), resolver.resolve(session, listOf("workspace"), g25, google))
        assertEquals(listOf("read"), resolver.resolve(session, listOf("workspace"), g3, google).map { it.name })
        assertEquals(listOf("read"), resolver.resolve(session, listOf("workspace"), g4, google).map { it.name })
    }

    private fun tool(name: String, group: String, source: ToolSource): Tool = object : Tool {
        override val definition = ToolDefinition(
            name = name, group = group, source = source, description = name,
            inputSchema = JsonObject(mapOf("type" to JsonPrimitive("object"))),
        )
        override suspend fun invoke(arguments: JsonObject, call: ToolCallContext) = error("unused")
    }
}
