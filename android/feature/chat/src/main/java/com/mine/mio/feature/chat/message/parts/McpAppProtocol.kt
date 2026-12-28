package com.mine.mio.feature.chat.message.parts

import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.log.MineLog
import java.net.URI
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

// MCP Apps（SEP-1865 / @modelcontextprotocol/ext-apps）纯 JVM JSON-RPC 2.0 宿主协议引擎与宿主 iframe 壳生成。
internal object McpAppProtocol {

    private const val TAG = "McpAppProtocol"
    const val PROTOCOL_VERSION = "2026-01-26"
    const val HOST_NAME = "Mio"
    const val HOST_VERSION = "1.0"
    const val BRIDGE_OBJECT = "mioMcpBridge"
    const val HOST_DOMAIN = "mcp-app.mio.local"
    const val GUEST_DOMAIN = "mcp-app-guest.mio.local"
    const val HOST_ORIGIN = "https://$HOST_DOMAIN"
    const val HOST_URL = "$HOST_ORIGIN/host.html"
    const val GUEST_URL = "https://$GUEST_DOMAIN/app.html"

    data class HostContext(
        val dark: Boolean,
        val cssVariables: Map<String, String> = emptyMap(),
    )

    interface Callbacks {
        suspend fun onCallTool(name: String, arguments: JsonObject): JsonElement
        fun onOpenLink(url: String)
        fun onMessage(text: String) {}
    }

    // 处理来自 guest iframe 的一条 JSON-RPC 2.0 消息；返回 0~N 条要发回 guest 的 JSON-RPC 消息字符串。
    suspend fun handleMessage(
        raw: String,
        part: ChatMessagePart.McpApp,
        hostContext: HostContext,
        callbacks: Callbacks,
    ): List<String> {
        val root = runCatching { Json.parseToJsonElement(raw) }.getOrNull() as? JsonObject ?: return emptyList()
        val method = (root["method"] as? JsonPrimitive)?.contentOrNull ?: return emptyList()
        val id = root["id"]
        val params = root["params"] as? JsonObject ?: JsonObject(emptyMap())

        return when (method) {
            "ui/initialize" -> if (id != null) listOf(encodeResult(id, buildInitializeResult(hostContext))) else emptyList()
            "ui/notifications/initialized" -> buildInitialNotifications(part)
            "tools/call" -> if (id != null) listOf(handleToolCall(id, params, callbacks)) else emptyList()
            "ui/open-link" -> if (id != null) listOf(handleOpenLink(id, params, callbacks)) else emptyList()
            "ui/request-display-mode" -> if (id != null) listOf(encodeResult(id, buildJsonObject { put("mode", "fullscreen") })) else emptyList()
            "ui/message" -> if (id != null) listOf(handleUiMessage(id, params, callbacks)) else emptyList()
            "ping" -> if (id != null) listOf(encodeResult(id, JsonObject(emptyMap()))) else emptyList()
            "ui/notifications/size-changed", "notifications/message", "ui/notifications/tool-cancelled" -> emptyList()
            else -> if (id != null) listOf(encodeError(id, -32601, "Method not found: $method")) else emptyList()
        }
    }

    // 宿主薄壳 HTML：驻留于独立宿主虚拟域，通过跨源 iframe 装载 guest 页面并在 postMessage ⇄ mioMcpBridge 间中继。
    fun buildHostShellHtml(guestUrl: String = GUEST_URL): String = """<!doctype html>
<html>
<head>
<meta charset="utf-8"/>
<meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=5"/>
<style>html,body,iframe{margin:0;padding:0;width:100%;height:100%;border:0;overflow:hidden;background:transparent;display:block;}</style>
</head>
<body>
<iframe id="mcp-app-frame" src="$guestUrl" sandbox="allow-scripts allow-same-origin allow-forms allow-popups"></iframe>
<script>
(function(){
  var frame=document.getElementById('mcp-app-frame');
  window.addEventListener('message',function(ev){
    if(ev.source!==frame.contentWindow)return;
    if(!window.$BRIDGE_OBJECT)return;
    var data=(typeof ev.data==='string')?ev.data:JSON.stringify(ev.data);
    window.$BRIDGE_OBJECT.postMessage(data);
  });
  if(window.$BRIDGE_OBJECT){
    window.$BRIDGE_OBJECT.onmessage=function(ev){
      try{
        var msg=JSON.parse(ev.data);
        if(frame.contentWindow)frame.contentWindow.postMessage(msg,'*');
      }catch(_){}
    };
  }
})();
</script>
</body>
</html>"""

    internal fun isAllowedExternalUrl(raw: String): Boolean {
        val uri = runCatching { URI(raw.trim()) }.getOrNull() ?: return false
        val scheme = uri.scheme?.lowercase() ?: return false
        return (scheme == "https" || scheme == "http") && !uri.host.isNullOrBlank()
    }

    private fun buildInitializeResult(ctx: HostContext): JsonObject = buildJsonObject {
        put("protocolVersion", PROTOCOL_VERSION)
        put("hostInfo", buildJsonObject {
            put("name", HOST_NAME)
            put("version", HOST_VERSION)
        })
        put("hostCapabilities", buildJsonObject {
            put("openLinks", buildJsonObject { })
            put("serverTools", buildJsonObject { })
            put("message", buildJsonObject { put("text", buildJsonObject { }) })
        })
        put("hostContext", buildJsonObject {
            put("theme", if (ctx.dark) "dark" else "light")
            put("displayMode", "fullscreen")
            put("availableDisplayModes", buildJsonArray { add(JsonPrimitive("fullscreen")) })
            if (ctx.cssVariables.isNotEmpty()) {
                put("styles", buildJsonObject {
                    put("variables", buildJsonObject {
                        ctx.cssVariables.forEach { (k, v) -> put(k, v) }
                    })
                })
            }
        })
    }

    private fun buildInitialNotifications(part: ChatMessagePart.McpApp): List<String> {
        val out = mutableListOf<String>()
        val argsObj = runCatching {
            if (part.arguments.isBlank()) JsonObject(emptyMap())
            else Json.parseToJsonElement(part.arguments) as? JsonObject ?: JsonObject(emptyMap())
        }.getOrDefault(JsonObject(emptyMap()))
        out += encodeNotification("ui/notifications/tool-input", buildJsonObject { put("arguments", argsObj) })

        val resultObj = runCatching {
            if (part.resultJson.isBlank()) null
            else Json.parseToJsonElement(part.resultJson) as? JsonObject
        }.getOrNull()
        if (resultObj != null) {
            out += encodeNotification("ui/notifications/tool-result", resultObj)
        }
        return out
    }

    private suspend fun handleToolCall(id: JsonElement, params: JsonObject, callbacks: Callbacks): String {
        val name = (params["name"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        if (name.isEmpty()) return encodeError(id, -32602, "Missing tool name")
        val args = params["arguments"] as? JsonObject ?: JsonObject(emptyMap())
        return try {
            encodeResult(id, callbacks.onCallTool(name, args))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            MineLog.w(TAG, "MCP App 工具调用失败: tool=$name", e)
            encodeError(id, -32000, e.message ?: e::class.simpleName ?: "Tool call failed")
        }
    }

    private fun handleOpenLink(id: JsonElement, params: JsonObject, callbacks: Callbacks): String {
        val url = (params["url"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        if (!isAllowedExternalUrl(url)) return encodeError(id, -32602, "Only http/https links are allowed")
        callbacks.onOpenLink(url)
        return encodeResult(id, JsonObject(emptyMap()))
    }

    private fun handleUiMessage(id: JsonElement, params: JsonObject, callbacks: Callbacks): String {
        val text = params["content"]?.toString().orEmpty()
        if (text.isNotBlank()) callbacks.onMessage(text)
        return encodeResult(id, buildJsonObject { put("isError", false) })
    }

    private fun encodeResult(id: JsonElement, result: JsonElement): String =
        Json.encodeToString(
            JsonElement.serializer(),
            buildJsonObject {
                put("jsonrpc", "2.0")
                put("id", id)
                put("result", result)
            },
        )

    private fun encodeError(id: JsonElement, code: Int, message: String): String =
        Json.encodeToString(
            JsonElement.serializer(),
            buildJsonObject {
                put("jsonrpc", "2.0")
                put("id", id)
                put("error", buildJsonObject {
                    put("code", code)
                    put("message", message)
                })
            },
        )

    private fun encodeNotification(method: String, params: JsonObject): String =
        Json.encodeToString(
            JsonElement.serializer(),
            buildJsonObject {
                put("jsonrpc", "2.0")
                put("method", method)
                put("params", params)
            },
        )
}
