package com.mine.mio.core.tools.mcp

import com.mine.mio.core.model.McpAppUiMeta
import com.mine.mio.core.model.ToolResultContent
import java.util.Base64
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// MCP Apps（#120 M3）协议层契约：能力宣告 / _meta.ui 解析 / visibility 过滤 / resources/read + CSP / McpApp 分片封装。
class McpAppsProtocolTest {

    @Test
    fun `initialize 与无状态请求均宣告 MCP Apps UI 扩展能力`() {
        val init = McpJsonRpc.initializeParams(McpJsonRpc.PROTOCOL_STREAMABLE)
        val uiExt = init["capabilities"]?.obj()?.get("extensions")?.obj()?.get(McpJsonRpc.EXT_UI)?.obj()
        assertNotNull(uiExt)
        assertEquals(listOf(McpJsonRpc.MCP_APP_MIME), uiExt!!["mimeTypes"]?.arr()?.mapNotNull { it.str() })

        val stateless = McpJsonRpc.statelessRequest(1L, "tools/list")
        val caps = stateless["params"]?.obj()?.get("_meta")?.obj()?.get(McpJsonRpc.META_CLIENT_CAPABILITIES)?.obj()
        val sUiExt = caps?.get("extensions")?.obj()?.get(McpJsonRpc.EXT_UI)?.obj()
        assertNotNull(sUiExt)
        assertEquals(listOf(McpJsonRpc.MCP_APP_MIME), sUiExt!!["mimeTypes"]?.arr()?.mapNotNull { it.str() })
    }

    @Test
    fun `解析标准与兼容格式的 _meta ui 元数据及可见性`() {
        val raw = Json.parseToJsonElement(
            """
            [
              {
                "name": "create_view",
                "title": "Excalidraw 画板",
                "description": "绘制架构图",
                "inputSchema": { "type": "object" },
                "_meta": {
                  "ui": { "resourceUri": "ui://excalidraw/mcp-app.html" },
                  "ui/resourceUri": "ui://excalidraw/mcp-app.html"
                }
              },
              {
                "name": "export_to_excalidraw",
                "description": "仅应用内可调用",
                "inputSchema": { "type": "object" },
                "_meta": {
                  "ui": { "visibility": ["app"] }
                }
              },
              {
                "name": "legacy_ui_tool",
                "description": "旧扁平键兼容",
                "inputSchema": { "type": "object" },
                "_meta": { "ui/resourceUri": "ui://legacy/app.html" }
              }
            ]
            """.trimIndent(),
        ).arr()!!

        val defs = McpResultParser.parseToolDefinitions("srv1", raw)
        assertEquals(3, defs.size)

        val createView = defs[0]
        assertEquals("ui://excalidraw/mcp-app.html", createView.mcpUi?.resourceUri)
        assertEquals("Excalidraw 画板", createView.mcpUi?.title)
        assertTrue(createView.mcpUi!!.visibleToModel)
        assertTrue(createView.mcpUi!!.hasUiResource)

        val appOnly = defs[1]
        assertFalse(appOnly.mcpUi!!.visibleToModel, "visibility=[\"app\"] 不应暴露给模型")
        assertTrue(appOnly.mcpUi!!.visibleToApp)

        val legacy = defs[2]
        assertEquals("ui://legacy/app.html", legacy.mcpUi?.resourceUri)
        assertTrue(legacy.mcpUi!!.visibleToModel)
    }

    @Test
    fun `解析 Excalidraw 实机形态 resources read 与 CSP 域名归一化`() {
        val response = Json.parseToJsonElement(
            """
            {
              "contents": [
                {
                  "uri": "ui://excalidraw/mcp-app.html",
                  "mimeType": "text/html;profile=mcp-app",
                  "text": "<!doctype html><html><body>excalidraw</body></html>",
                  "_meta": {
                    "ui": {
                      "csp": {
                        "resourceDomains": ["https://esm.sh", "*.wildcard.invalid"],
                        "connectDomains": ["https://esm.sh/v135"]
                      }
                    }
                  }
                }
              ]
            }
            """.trimIndent(),
        )

        val resource = McpResultParser.parseResourceRead("ui://excalidraw/mcp-app.html", response)
        assertEquals("ui://excalidraw/mcp-app.html", resource.uri)
        assertEquals("text/html;profile=mcp-app", resource.mimeType)
        assertTrue(resource.html.contains("excalidraw"))
        assertEquals(setOf("esm.sh"), resource.resourceDomains, "带通配符域名被剔除，HTTPS URL 归一化为裸主机")
        assertEquals(setOf("esm.sh"), resource.connectDomains)
    }

    @Test
    fun `支持 blob base64 编码的 HTML 资源`() {
        val html = "<html><body>blob-ok</body></html>"
        val b64 = Base64.getEncoder().encodeToString(html.toByteArray(Charsets.UTF_8))
        val res = Json.parseToJsonElement(
            """{"contents":[{"uri":"ui://b/app.html","blob":"$b64"}]}""",
        )
        val parsed = McpResultParser.parseResourceRead("ui://b/app.html", res)
        assertEquals(html, parsed.html)
    }

    @Test
    fun `工具成功时附加 McpApp 分片，失败或无 UI 资源时不附加`() {
        val uiMeta = McpAppUiMeta(resourceUri = "ui://excalidraw/mcp-app.html", title = "画板")
        val args = buildJsonObject { put("elements", "[]") }
        val rawResult = buildJsonObject { put("content", Json.parseToJsonElement("""[{"type":"text","text":"done"}]""")) }

        val okPart = McpResultParser.parseMcpAppPart("srv1", "create_view", uiMeta, args, rawResult, ToolResultContent("done"))
        assertNotNull(okPart)
        assertEquals("srv1", okPart!!.serverId)
        assertEquals("画板", okPart.title)
        assertEquals("ui://excalidraw/mcp-app.html", okPart.resourceUri)
        assertTrue(okPart.resultJson.contains("done"))

        val errPart = McpResultParser.parseMcpAppPart("srv1", "create_view", uiMeta, args, rawResult, ToolResultContent("boom", isError = true))
        assertNull(errPart, "出错的工具调用不附加 McpApp 卡")

        val noUiPart = McpResultParser.parseMcpAppPart("srv1", "plain", null, JsonObject(emptyMap()), rawResult, ToolResultContent("ok"))
        assertNull(noUiPart)
    }
}
