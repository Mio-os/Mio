package com.mine.mio.core.plugin

import com.mine.mio.core.domain.tool.PluginDirectedEvent
import com.mine.mio.core.domain.tool.PluginPermission
import com.mine.mio.core.domain.tool.PluginPermissionTier
import com.mine.mio.core.domain.tool.PluginRuntimeEventTypes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import java.nio.file.Files

// 通用 WebSocket 宿主能力单测：
// 1) 权限门禁（未声明 ws 则 mio.ws 为 undefined、订阅 ws.* 缺 ws 权限拒装）；
// 2) URL 协议校验（仅允许 ws/wss）与单插件连接数上限；
// 3) 代次令牌防旧连接关断串扰新连接；
// 4) 插件停用/卸载/RuntimeBridge.stop 自动断开所有长连接。
class PluginWebSocketTest {

    private fun tempDir(prefix: String): File = Files.createTempDirectory(prefix).toFile()

    @Test
    fun `ws 权限分级与 manifest 校验准确`() {
        assertEquals(PluginPermissionTier.STANDARD, PluginPermission.WEBSOCKET.tier)
        assertThrows(PluginException::class.java) {
            PluginManifestParser.parse(
                """
                {
                  "id": "bad_ws",
                  "name": "缺少 ws 权限",
                  "version": "1.0.0",
                  "permissions": ["runtime"],
                  "runtime": { "onEvent": "on_event", "events": ["ws.message"] }
                }
                """.trimIndent(),
            )
        }
    }

    @Test
    fun `未声明 ws 权限时沙箱内 mio_ws 为 undefined`() {
        val manager = PluginManager(tempDir("ws-gate"), jsEngine = NodeTestJsEngine())
        val staging = tempDir("ws-gate-stage")
        File(staging, "manifest.json").writeText(
            """
            {
              "id": "no_ws",
              "name": "无 WS 权限",
              "version": "1.0.0",
              "permissions": ["http"],
              "tools": [{ "name": "probe", "description": "检查 mio.ws" }]
            }
            """.trimIndent(),
        )
        File(staging, "main.js").writeText("""async function probe() { return typeof mio.ws; }""")
        runBlocking { manager.installFrom(staging, emptySet()) }
        val tool = manager.pluginTools().single()
        val res = runBlocking {
            tool.invoke(
                kotlinx.serialization.json.JsonObject(emptyMap()),
                com.mine.mio.core.domain.tool.ToolCallContext(tool, tool.definition.name, kotlinx.serialization.json.JsonObject(emptyMap()), "s1"),
            )
        }
        assertEquals("undefined", res.text)
    }

    @Test
    fun `连接收发、代次隔离、上限限制与停用释放全绿`() = runBlocking {
        val fakeClient = FakeWsClient()
        val manager = PluginManager(tempDir("ws-hub"), webSocketClient = fakeClient, jsEngine = NodeTestJsEngine())
        val staging = tempDir("ws-hub-stage")
        File(staging, "manifest.json").writeText(
            """
            {
              "id": "ws_demo",
              "name": "WS 示例",
              "version": "1.0.0",
              "permissions": ["ws", "runtime"],
              "runtime": {
                "onStart": "on_start",
                "onEvent": "on_event",
                "events": ["ws.open", "ws.message", "ws.closed", "ws.error"]
              }
            }
            """.trimIndent(),
        )
        File(staging, "main.js").writeText(
            """
            async function on_start() {
              await mio.ws.connect("wss://example.test/gw", { connectionId: "main", headers: { "X-Test": "1" } });
            }
            async function on_event(ev) {
              if (ev.type === "ws.open") {
                await mio.ws.send({ ping: 1 }, ev.connectionId);
              } else if (ev.type === "ws.message") {
                await mio.kv.set("last_msg", ev.text);
              }
            }
            """.trimIndent(),
        )
        runBlocking { manager.installFrom(staging, emptySet()) }

        val events = mutableListOf<PluginDirectedEvent>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val collector = scope.launch {
            manager.webSocketHub.events.collect { events += it }
        }
        try {
            val bridge = PluginRuntimeBridge(manager, scope)
            bridge.start("ws_demo")
            assertEquals(1, fakeClient.sessions.size)
            val s1 = fakeClient.sessions[0]
            assertEquals("wss://example.test/gw", s1.request.url)
            assertEquals("1", s1.request.headers["X-Test"])

            // 打开并模拟推送，走 bridge.dispatchEvent 验证 mio.ws.send 与 mio.kv 回写
            s1.listener.onOpen()
            assertEquals("open", manager.webSocketHub.status("ws_demo", "main").state)
            assertEquals(PluginRuntimeEventTypes.WS_OPEN, events.last().event.type)
            bridge.dispatchEvent("ws_demo", events.last().event)
            assertEquals(listOf("""{"ping":1}"""), s1.sent)

            s1.listener.onMessage("hello-ws")
            assertEquals(PluginRuntimeEventTypes.WS_MESSAGE, events.last().event.type)
            bridge.dispatchEvent("ws_demo", events.last().event)
            assertEquals("hello-ws", manager.storage.kvGet("ws_demo", "last_msg"))

            // 同 connectionId 重连：旧句柄关闭，且旧句柄晚到的 onClosed 绝不污染新连接状态
            bridge.start("ws_demo")
            assertEquals(2, fakeClient.sessions.size)
            assertTrue(s1.closed)
            val s2 = fakeClient.sessions[1]
            s2.listener.onOpen()
            val eventCountBeforeStale = events.size
            s1.listener.onClosed(1006, "stale")
            assertEquals("open", manager.webSocketHub.status("ws_demo", "main").state)
            assertEquals(eventCountBeforeStale, events.size)

            // 非 ws/wss URL 拒绝 + 单插件连接数上限（4 条）
            assertThrows(PluginException::class.java) {
                manager.webSocketHub.connect("ws_demo", PluginWsConnectRequest("https://not-ws.test"))
            }
            for (idx in 2..PluginWebSocketHub.MAX_CONNECTIONS_PER_PLUGIN) {
                manager.webSocketHub.connect("ws_demo", PluginWsConnectRequest("wss://example.test/$idx", connectionId = "c$idx"))
            }
            assertThrows(PluginException::class.java) {
                manager.webSocketHub.connect("ws_demo", PluginWsConnectRequest("wss://example.test/overflow", connectionId = "overflow"))
            }

            // stop(pluginId) 自动关闭全部长连接
            bridge.stop("ws_demo")
            assertTrue(s2.closed)
            assertEquals("disconnected", manager.webSocketHub.status("ws_demo", "main").state)
            assertTrue(manager.webSocketHub.list("ws_demo").isEmpty())
            assertFalse(manager.webSocketHub.send("ws_demo", "main", "after-stop"))
        } finally {
            collector.cancel()
            scope.cancel()
        }
    }

    private class FakeWsSession(
        val request: PluginWsConnectRequest,
        val listener: PluginWebSocketListener,
    ) : PluginWebSocketHandle {
        val sent = mutableListOf<String>()
        var closed = false
        override fun send(text: String): Boolean {
            if (closed) return false
            sent += text
            return true
        }
        override fun close(code: Int, reason: String) {
            closed = true
        }
    }

    private class FakeWsClient : PluginWebSocketClient {
        val sessions = mutableListOf<FakeWsSession>()
        override fun connect(request: PluginWsConnectRequest, listener: PluginWebSocketListener): PluginWebSocketHandle {
            val s = FakeWsSession(request, listener)
            sessions += s
            return s
        }
    }
}
