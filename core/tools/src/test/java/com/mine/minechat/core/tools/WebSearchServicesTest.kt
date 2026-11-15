package com.mine.minechat.core.tools

import com.mine.minechat.core.domain.repository.McpServerRepository
import com.mine.minechat.core.domain.repository.WebSearchRepository
import com.mine.minechat.core.domain.repository.WebSearchSettingsRepository
import com.mine.minechat.core.domain.tool.McpConnectionState
import com.mine.minechat.core.domain.tool.McpToolRegistry
import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.domain.tool.ToolExposureContext
import com.mine.minechat.core.domain.tool.TurnIdentity
import com.mine.minechat.core.domain.tool.WEB_SEARCH_TOOL_ID
import com.mine.minechat.core.domain.tool.poolTools
import com.mine.minechat.core.domain.tool.residentTools
import com.mine.minechat.core.model.McpServer
import com.mine.minechat.core.model.ToolAccess
import com.mine.minechat.core.model.WebSearchConnection
import com.mine.minechat.core.model.WebSearchEngine
import com.mine.minechat.core.model.WebSearchQueryResult
import com.mine.minechat.core.model.WebSearchService
import com.mine.minechat.core.model.WebSearchSettings
import com.mine.minechat.core.tools.local.WebSearchTools
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class WebSearchServicesTest {
    @Test
    fun `每条配置独立暴露和派发 总开关与实例开关即时生效`() = runBlocking {
        val zhipu = service("zhipu_search", WebSearchEngine.ZHIPU, "k1")
        val brave = service("brave_search", WebSearchEngine.BRAVE, "k2")
        val second = service("research_search", WebSearchEngine.BRAVE, "k3")
        val draft = service("draft_search", WebSearchEngine.EXA, "")
        val settings = Settings(WebSearchSettings(services = listOf(zhipu, brave, second, draft)))
        val credentials = mutableListOf<String>()
        val search = WebSearchRepository { connection, query, _ ->
            credentials.add(connection.apiKey)
            WebSearchQueryResult(query)
        }
        val source = WebSearchTools(settings, search)
        val catalog = ToolCatalogImpl(emptyList(), Registry, Servers, configuredTools = source::registered)
        val dispatcher = ToolDispatcherImpl(catalog)
        suspend fun visible() = residentTools(catalog.poolTools(emptyList()), emptyList()).map { it.definition.name }
        val arguments = Json.parseToJsonElement("""{"queries":["Android"]}""").jsonObject
        suspend fun dispatch(name: String) = dispatcher.dispatch(name, arguments, TurnIdentity("test"), null)

        assertEquals(listOf("zhipu_search", "brave_search", "research_search"), visible())
        assertEquals(ToolAccess.READ, catalog.resolveTool("research_search")?.definition?.access)
        assertFalse(dispatch(zhipu.toolName).isError)
        assertFalse(dispatch(brave.toolName).isError)
        assertFalse(dispatch(second.toolName).isError)
        assertEquals(listOf("k1", "k2", "k3"), credentials)
        assertTrue(dispatch("web_search").isError)
        assertTrue(dispatch(draft.toolName).isError)
        settings.setServiceEnabled(brave.id, false)
        assertEquals(listOf("zhipu_search", "research_search"), visible())
        assertTrue(dispatch(brave.toolName).isError)
        settings.setEnabled(false)
        assertEquals(emptyList<String>(), visible())
        assertTrue(dispatch(zhipu.toolName).isError)
        settings.setEnabled(true)
        assertEquals(listOf("zhipu_search", "research_search"), visible())
        withContext(ToolExposureContext(emptySet(), setOf(WEB_SEARCH_TOOL_ID))) {
            assertEquals(emptyList<String>(), visible())
            assertTrue(dispatch(zhipu.toolName).isError)
        }
    }

    private fun service(name: String, engine: WebSearchEngine, key: String) =
        WebSearchService(name, name, name, WebSearchConnection(engine, apiKey = key))

    private class Settings(initial: WebSearchSettings) : WebSearchSettingsRepository {
        override val settings = MutableStateFlow(initial)
        override suspend fun setEnabled(enabled: Boolean) {
            settings.value = settings.value.copy(enabled = enabled)
        }
        override suspend fun setServiceEnabled(id: String, enabled: Boolean) {
            settings.value = settings.value.copy(services = settings.value.services.map {
                if (it.id == id) it.copy(enabled = enabled) else it
            })
        }
        override suspend fun save(service: WebSearchService, creating: Boolean) = error("unused")
        override suspend fun remove(id: String) = error("unused")
    }

    private object Servers : McpServerRepository {
        override val servers = flowOf(emptyList<McpServer>())
        override suspend fun getById(id: String): McpServer? = null
        override suspend fun upsert(server: McpServer) = error("unused")
        override suspend fun delete(id: String) = error("unused")
    }

    private object Registry : McpToolRegistry {
        override val connectionStates = MutableStateFlow(emptyMap<String, McpConnectionState>())
        override suspend fun listTools(server: McpServer): List<Tool> = emptyList()
        override fun cachedTools(): List<Tool> = emptyList()
        override fun cachedToolCounts(): Map<String, Int> = emptyMap()
        override suspend fun check(server: McpServer) = Unit
        override fun invalidate(serverId: String) = Unit
    }
}
