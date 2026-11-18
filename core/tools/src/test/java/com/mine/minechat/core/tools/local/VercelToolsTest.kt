package com.mine.minechat.core.tools.local

import com.mine.minechat.core.domain.repository.ToolSettingsRepository
import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.domain.tool.ToolCatalog
import com.mine.minechat.core.domain.tool.TurnIdentity
import com.mine.minechat.core.domain.tool.VERCEL_GATEWAY_TOOL_ID
import com.mine.minechat.core.domain.tool.VercelGateway
import com.mine.minechat.core.domain.tool.VercelGatewayResult
import com.mine.minechat.core.domain.tool.poolTools
import com.mine.minechat.core.model.ToolAccess
import com.mine.minechat.core.tools.ToolDispatcherImpl
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class VercelToolsTest {
    @Test
    fun `工具恰好两项并随保存或清空进入和离开可用池`() = runBlocking {
        val settings = Settings()
        val gateway = Gateway()
        val tools = vercelTools(settings, gateway)
        val catalog = Catalog(tools)
        val dispatcher = ToolDispatcherImpl(catalog)
        val identity = TurnIdentity(sessionId = "session")
        val args = buildJsonObject { put("query", " 查询 ") }

        assertEquals(listOf("vercel_deepseek_searh", "vercel_deepseek_fetch"), tools.map { it.definition.name })
        assertTrue(tools.all { it.definition.group == VERCEL_GATEWAY_TOOL_ID && it.definition.access == ToolAccess.READ })
        assertTrue(catalog.poolTools(emptyList()).isEmpty())
        assertTrue(dispatcher.dispatch("vercel_deepseek_searh", args, identity).isError)

        settings.setVercelGatewayApiKey("key")
        assertEquals(tools, catalog.poolTools(emptyList()))
        val result = dispatcher.dispatch("vercel_deepseek_searh", args, identity)
        assertFalse(result.isError)
        assertTrue(result.text.contains("https://example.com/"))
        assertEquals(listOf("查询"), gateway.inputs)

        settings.setVercelGatewayApiKey("")
        assertEquals(2, catalog.all().size)
        assertTrue(catalog.poolTools(emptyList()).isEmpty())
    }

    @Test
    fun `拒绝超长搜索词与带密码的 URL 并允许公开网址`() = runBlocking {
        val gateway = Gateway()
        val catalog = Catalog(vercelTools(Settings("key"), gateway))
        val dispatcher = ToolDispatcherImpl(catalog)
        val identity = TurnIdentity(sessionId = "session")
        val longQuery = buildJsonObject { put("query", "🔍".repeat(129)) }
        val credentials = buildJsonObject { put("url", "https://anonymous:password@example.com/page") }
        val url = buildJsonObject { put("url", "https://example.com/page") }

        assertTrue(dispatcher.dispatch("vercel_deepseek_searh", longQuery, identity).isError)
        assertTrue(dispatcher.dispatch("vercel_deepseek_fetch", credentials, identity).isError)
        assertFalse(dispatcher.dispatch("vercel_deepseek_fetch", url, identity).isError)
        assertEquals(listOf("https://example.com/page"), gateway.inputs)
    }

    private class Gateway : VercelGateway {
        val inputs = mutableListOf<String>()
        override suspend fun search(query: String): VercelGatewayResult {
            inputs += query
            return VercelGatewayResult.Success("搜索结果", listOf("https://example.com/"))
        }
        override suspend fun fetch(url: String): VercelGatewayResult {
            inputs += url
            return VercelGatewayResult.Success("网页摘要")
        }
    }

    private class Settings(key: String = "") : ToolSettingsRepository {
        override val vercelGatewayApiKey = MutableStateFlow(key)
        override suspend fun setVercelGatewayApiKey(apiKey: String) { vercelGatewayApiKey.value = apiKey }
        override val hanimeCookie = MutableStateFlow("")
        override val mcpLongTaskServerIds = MutableStateFlow(emptySet<String>())
        override suspend fun setHanimeCookie(cookie: String) = Unit
        override suspend fun setMcpLongTask(serverId: String, enabled: Boolean) = Unit
    }

    private class Catalog(private val tools: List<Tool>) : ToolCatalog {
        override fun all() = tools
        override fun findByName(name: String) = tools.firstOrNull { it.definition.name == name }
        override suspend fun refreshMCP(serverIds: List<String>) = Unit
    }
}
