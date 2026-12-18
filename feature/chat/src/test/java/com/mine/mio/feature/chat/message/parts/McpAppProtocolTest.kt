package com.mine.mio.feature.chat.message.parts

import com.mine.mio.core.model.ChatMessagePart
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// MCP Apps（#120 M3）宿主 JSON-RPC 2.0 协议与 iframe 壳契约测试（纯 JVM）。
class McpAppProtocolTest {

    private val samplePart = ChatMessagePart.McpApp(
        serverId = "srv1",
        toolName = "create_view",
        resourceUri = "ui://excalidraw/mcp-app.html",
        title = "Excalidraw",
        arguments = """{"elements":"[{\"type\":\"rectangle\"}]"}""",
        resultJson = """{"content":[{"type":"text","text":"rendered"}]}""",
    )

    private val ctx = McpAppProtocol.HostContext(
        dark = true,
        cssVariables = mapOf("--color-background-primary" to "#111111"),
    )

    @Test
    fun `ui initialize 握手返回协议版本与主题上下文`() = runBlocking {
        val replies = McpAppProtocol.handleMessage(
            raw = """{"jsonrpc":"2.0","id":1,"method":"ui/initialize","params":{"protocolVersion":"2026-01-26"}}""",
            part = samplePart,
            hostContext = ctx,
            callbacks = noopCallbacks(),
        )
        assertEquals(1, replies.size)
        val obj = Json.parseToJsonElement(replies.single()).jsonObject
        assertEquals("1", obj["id"]?.jsonPrimitive?.content)
        val result = obj["result"]!!.jsonObject
        assertEquals(McpAppProtocol.PROTOCOL_VERSION, result["protocolVersion"]?.jsonPrimitive?.content)
        assertEquals("dark", result["hostContext"]!!.jsonObject["theme"]?.jsonPrimitive?.content)
        assertEquals("#111111", result["hostContext"]!!.jsonObject["styles"]!!.jsonObject["variables"]!!.jsonObject["--color-background-primary"]?.jsonPrimitive?.content)
    }

    @Test
    fun `initialized 通知立即推送 tool-input 与 tool-result`() = runBlocking {
        val replies = McpAppProtocol.handleMessage(
            raw = """{"jsonrpc":"2.0","method":"ui/notifications/initialized","params":{}}""",
            part = samplePart,
            hostContext = ctx,
            callbacks = noopCallbacks(),
        )
        assertEquals(2, replies.size)
        val first = Json.parseToJsonElement(replies[0]).jsonObject
        val second = Json.parseToJsonElement(replies[1]).jsonObject
        assertEquals("ui/notifications/tool-input", first["method"]?.jsonPrimitive?.content)
        assertTrue(first["params"]!!.jsonObject["arguments"].toString().contains("rectangle"))
        assertEquals("ui/notifications/tool-result", second["method"]?.jsonPrimitive?.content)
        assertTrue(second["params"].toString().contains("rendered"))
    }

    @Test
    fun `tools call 转发至宿主回调并按 JSON-RPC 2 0 包装结果与错误`() = runBlocking {
        var calledName = ""
        val callbacks = object : McpAppProtocol.Callbacks {
            override suspend fun onCallTool(name: String, arguments: JsonObject): JsonElement {
                calledName = name
                if (name == "fail_tool") error("upstream down")
                return buildJsonObject { put("exportedUrl", "https://excalidraw.com/#json=1") }
            }
            override fun onOpenLink(url: String) {}
        }

        val okReply = McpAppProtocol.handleMessage(
            raw = """{"jsonrpc":"2.0","id":"req-9","method":"tools/call","params":{"name":"export_to_excalidraw","arguments":{"data":"x"}}}""",
            part = samplePart,
            hostContext = ctx,
            callbacks = callbacks,
        ).single()
        assertEquals("export_to_excalidraw", calledName)
        val okObj = Json.parseToJsonElement(okReply).jsonObject
        assertEquals("req-9", okObj["id"]?.jsonPrimitive?.content)
        assertEquals("https://excalidraw.com/#json=1", okObj["result"]!!.jsonObject["exportedUrl"]?.jsonPrimitive?.content)

        val errReply = McpAppProtocol.handleMessage(
            raw = """{"jsonrpc":"2.0","id":2,"method":"tools/call","params":{"name":"fail_tool","arguments":{}}}""",
            part = samplePart,
            hostContext = ctx,
            callbacks = callbacks,
        ).single()
        val errObj = Json.parseToJsonElement(errReply).jsonObject
        assertEquals("-32000", errObj["error"]!!.jsonObject["code"]?.jsonPrimitive?.content)
    }

    @Test
    fun `tools call 重抛 CancellationException 与 Error 而常规异常返回 JSON-RPC 错误`() {
        val cancelCallbacks = object : McpAppProtocol.Callbacks {
            override suspend fun onCallTool(name: String, arguments: JsonObject): JsonElement =
                throw CancellationException("dialog dismissed")
            override fun onOpenLink(url: String) {}
        }
        assertThrows(CancellationException::class.java) {
            runBlocking {
                McpAppProtocol.handleMessage(
                    raw = """{"jsonrpc":"2.0","id":10,"method":"tools/call","params":{"name":"cancel_me","arguments":{}}}""",
                    part = samplePart,
                    hostContext = ctx,
                    callbacks = cancelCallbacks,
                )
            }
        }

        val fatalCallbacks = object : McpAppProtocol.Callbacks {
            override suspend fun onCallTool(name: String, arguments: JsonObject): JsonElement =
                throw AssertionError("fatal vm error")
            override fun onOpenLink(url: String) {}
        }
        assertThrows(AssertionError::class.java) {
            runBlocking {
                McpAppProtocol.handleMessage(
                    raw = """{"jsonrpc":"2.0","id":11,"method":"tools/call","params":{"name":"fatal_tool","arguments":{}}}""",
                    part = samplePart,
                    hostContext = ctx,
                    callbacks = fatalCallbacks,
                )
            }
        }

        val normalErrCallbacks = object : McpAppProtocol.Callbacks {
            override suspend fun onCallTool(name: String, arguments: JsonObject): JsonElement =
                throw IllegalArgumentException("bad argument")
            override fun onOpenLink(url: String) {}
        }
        val reply = runBlocking {
            McpAppProtocol.handleMessage(
                raw = """{"jsonrpc":"2.0","id":12,"method":"tools/call","params":{"name":"bad_arg","arguments":{}}}""",
                part = samplePart,
                hostContext = ctx,
                callbacks = normalErrCallbacks,
            ).single()
        }
        val errObj = Json.parseToJsonElement(reply).jsonObject["error"]!!.jsonObject
        assertEquals("-32000", errObj["code"]?.jsonPrimitive?.content)
        assertEquals("bad argument", errObj["message"]?.jsonPrimitive?.content)
    }

    @Test
    fun `ui open-link 仅放行 http 与 https 外链`() = runBlocking {
        val opened = mutableListOf<String>()
        val callbacks = object : McpAppProtocol.Callbacks {
            override suspend fun onCallTool(name: String, arguments: JsonObject) = JsonObject(emptyMap())
            override fun onOpenLink(url: String) { opened += url }
        }

        val ok = McpAppProtocol.handleMessage(
            raw = """{"jsonrpc":"2.0","id":3,"method":"ui/open-link","params":{"url":"https://excalidraw.com"}}""",
            part = samplePart,
            hostContext = ctx,
            callbacks = callbacks,
        ).single()
        assertEquals(listOf("https://excalidraw.com"), opened)
        assertTrue(Json.parseToJsonElement(ok).jsonObject["error"] == null)

        val bad = McpAppProtocol.handleMessage(
            raw = """{"jsonrpc":"2.0","id":4,"method":"ui/open-link","params":{"url":"javascript:alert(1)"}}""",
            part = samplePart,
            hostContext = ctx,
            callbacks = callbacks,
        ).single()
        assertEquals(1, opened.size)
        assertEquals("-32602", Json.parseToJsonElement(bad).jsonObject["error"]!!.jsonObject["code"]?.jsonPrimitive?.content)
    }

    @Test
    fun `宿主壳 HTML 内嵌独立跨源沙箱 iframe 并中继 mioMcpBridge`() {
        val html = McpAppProtocol.buildHostShellHtml()
        assertTrue(html.contains("""src="${McpAppProtocol.GUEST_URL}""""))
        assertTrue(html.contains("""sandbox="allow-scripts allow-same-origin allow-forms allow-popups""""))
        assertTrue(html.contains(McpAppProtocol.BRIDGE_OBJECT))
        assertFalse(McpAppProtocol.HOST_DOMAIN.equals(McpAppProtocol.GUEST_DOMAIN, ignoreCase = true))
    }

    private fun noopCallbacks() = object : McpAppProtocol.Callbacks {
        override suspend fun onCallTool(name: String, arguments: JsonObject) = JsonObject(emptyMap())
        override fun onOpenLink(url: String) {}
    }
}
