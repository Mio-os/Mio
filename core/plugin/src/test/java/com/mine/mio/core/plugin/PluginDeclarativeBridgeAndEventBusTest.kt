package com.mine.mio.core.plugin

import com.mine.mio.core.domain.harness.HarnessContext
import com.mine.mio.core.domain.lifecycle.TurnPipelineRegistry
import com.mine.mio.core.domain.tool.PluginCustomEventPayload
import com.mine.mio.core.domain.tool.PluginPermission
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class PluginDeclarativeBridgeAndEventBusTest {

    @TempDir
    lateinit var tempDir: File

    @Test
    fun `PluginBridgeGroup 单源生成 Kotlin 桥表与 JS 异步代理并严格受权限门控`() = runBlocking {
        val engine = NodeJsSandboxEngine()
        try {
            val group = PluginBridgeGroup(
                namespace = "demo",
                methods = listOf(
                    PluginBridgeMethod(
                        method = "doubleIt",
                        bridgeName = "__mio_demo_double",
                        permission = "http",
                        argMode = PluginBridgeArgMode.JSON_OBJECT,
                        parseJsonResult = true,
                        handler = PluginBridge { args ->
                            val raw = args.firstOrNull().orEmpty()
                            val n = Regex("\"n\"\\s*:\\s*(\\d+)").find(raw)?.groupValues?.get(1)?.toInt() ?: 0
                            """{"out":${n * 2}}"""
                        },
                    ),
                ),
            )
            val preamble = "const mio = {};\n" + group.generateJsPreamble()

            // 无权限 → mio.demo undefined
            val denied = engine.execute(
                script = "",
                bridges = group.toBridges(emptyList()),
                preamble = preamble,
                entryExpression = "typeof mio.demo",
            )
            assertEquals("undefined", denied)

            // 持有权限 → mio.demo.doubleIt 可用并返回解析后的 JSON 对象
            val allowed = engine.execute(
                script = "",
                bridges = group.toBridges(listOf("http")),
                preamble = preamble,
                entryExpression = "mio.demo.doubleIt({ n: 21 }).then(r => String(r.out))",
            )
            assertEquals("42", allowed)
        } finally {
            engine.close()
        }
    }

    @Test
    fun `JS 插件经 mio_events_emit 与 custom 钩子跟 Kotlin 内置总线端到端双向互通`() = runBlocking {
        val engine = NodeJsSandboxEngine()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val root = HarnessContext.root(pipelineRegistry = TurnPipelineRegistry())
            val kotlinReceived = mutableListOf<PluginCustomEventPayload>()
            root.onRaw("custom.order") { payload ->
                if (payload is PluginCustomEventPayload) kotlinReceived += payload
            }

            val pluginsDir = File(tempDir, "plugins").apply { mkdirs() }
            val manager = PluginManager(
                pluginsDir = pluginsDir,
                jsEngine = engine,
                harnessEventsProvider = { root.events },
            )

            // 插件 A：通过命令调 mio.events.emit 发布 custom.order
            val stageA = File(tempDir, "stageA").apply { mkdirs() }
            File(stageA, "manifest.json").writeText(
                """
                {
                  "id": "emitter_a",
                  "name": "EmitterA",
                  "version": "1.0.0",
                  "permissions": ["${PluginPermission.AGENT_HOOKS.key}"],
                  "commands": [
                    { "name": "fire", "description": "发自定义事件", "handler": "cmd_fire" }
                  ]
                }
                """.trimIndent(),
            )
            File(stageA, "main.js").writeText(
                """
                async function cmd_fire(ctx) {
                  await mio.events.emit("custom.order", { item: ctx.args }, { sessionId: ctx.sessionId });
                  return "emitted:" + ctx.args;
                }
                """.trimIndent(),
            )
            manager.installFrom(stageA, setOf(PluginPermission.AGENT_HOOKS.key), removeSource = false, confirmHighRisk = true)
            manager.setEnabled("emitter_a", true)

            // 插件 B：订阅 session=s1 作用域下的 custom.order，并把收到的载荷写入自有 KV
            val stageB = File(tempDir, "stageB").apply { mkdirs() }
            File(stageB, "manifest.json").writeText(
                """
                {
                  "id": "listener_b",
                  "name": "ListenerB",
                  "version": "1.0.0",
                  "permissions": ["${PluginPermission.AGENT_HOOKS.key}"],
                  "hooks": [
                    { "event": "custom.order", "handler": "on_order", "scope": "session", "scopeId": "s1" }
                  ]
                }
                """.trimIndent(),
            )
            File(stageB, "main.js").writeText(
                """
                async function on_order(ev) {
                  await mio.kv.set("last", ev.sourcePluginId + ":" + ev.payload.item);
                }
                """.trimIndent(),
            )
            manager.installFrom(stageB, setOf(PluginPermission.AGENT_HOOKS.key), removeSource = false, confirmHighRisk = true)
            manager.setEnabled("listener_b", true)

            val bridge = PluginAgentHookBridge(
                pluginManager = manager,
                registry = root.pipelineRegistry,
                scope = scope,
                engine = engine,
                harnessEvents = root.events,
            )
            try {
                // s2 不命中 s1 作用域的插件 B，但 Kotlin 全局监听器能收到
                assertEquals("emitted:tea", manager.invokeCommand("/fire", "tea", sessionId = "s2"))
                assertEquals(1, kotlinReceived.size)
                assertEquals("emitter_a", kotlinReceived[0].sourcePluginId)
                assertEquals(null, manager.storage.kvGet("listener_b", "last"))

                // s1 命中插件 B：写入 KV
                assertEquals("emitted:coffee", manager.invokeCommand("/fire", "coffee", sessionId = "s1"))
                assertEquals(2, kotlinReceived.size)
                assertEquals("emitter_a:coffee", manager.storage.kvGet("listener_b", "last"))
                assertTrue(kotlinReceived[1].rawJson.contains("coffee"))
            } finally {
                bridge.close()
            }
        } finally {
            scope.cancel()
            engine.close()
        }
    }
}
