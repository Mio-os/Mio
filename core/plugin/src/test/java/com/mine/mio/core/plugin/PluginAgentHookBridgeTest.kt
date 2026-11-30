package com.mine.mio.core.plugin

import com.mine.mio.core.domain.lifecycle.FlowNodeAfterContext
import com.mine.mio.core.domain.lifecycle.SessionLifecycleInput
import com.mine.mio.core.domain.lifecycle.SessionLifecycleSource
import com.mine.mio.core.domain.lifecycle.TurnLifecycleContext
import com.mine.mio.core.domain.lifecycle.TurnPipelineRegistry
import com.mine.mio.core.domain.lifecycle.TurnStoppingInput
import com.mine.mio.core.domain.lifecycle.TurnStoppingResult
import com.mine.mio.core.domain.tool.PluginPermission
import com.mine.mio.core.domain.tool.PluginPermissionTier
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.domain.tool.TurnIdentity
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.FlowGraph
import com.mine.mio.core.model.FlowNode
import com.mine.mio.core.model.RunContext
import com.mine.mio.core.model.RunMode
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.ToolSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.assertFailsWith

class PluginAgentHookBridgeTest {

    @TempDir
    lateinit var tempDir: File

    private fun installPlugin(manager: PluginManager, id: String, manifestJson: String, script: String) {
        val stage = File(tempDir, "stage-$id").apply { mkdirs() }
        File(stage, PluginManager.MANIFEST_FILE).writeText(manifestJson)
        File(stage, PluginManager.SCRIPT_FILE).writeText(script)
        kotlinx.coroutines.runBlocking { manager.installFrom(stage, existingToolNames = emptySet(), removeSource = true) }
    }

    private fun fakeTool(name: String): Tool = object : Tool {
        override val definition = ToolDefinition(
            name = name,
            description = name,
            inputSchema = JsonObject(emptyMap()),
            source = ToolSource.LOCAL,
        )

        override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent = ToolResultContent("ok")
    }

    private fun turnContext(input: String = "你好") = TurnLifecycleContext(
        runId = "r1",
        sessionId = "s1",
        replyId = "m1",
        identity = TurnIdentity(sessionId = "s1", replyId = "m1"),
        assistant = Assistant(id = "a1", name = "Mio", avatar = "M", modelId = "m1"),
        config = SessionConfig(),
        runMode = RunMode.FREE,
        input = listOf(ChatMessagePart.Text(input)),
    )

    @Test
    fun `manifest hooks 缺少高敏权限或声明非法时拒绝安装`() {
        assertEquals(PluginPermissionTier.HIGH_RISK, PluginPermission.AGENT_HOOKS.tier)

        val noPerm = assertFailsWith<PluginException> {
            PluginManifestParser.parse(
                """
                {
                  "id": "p_hook",
                  "name": "Hook",
                  "version": "1.0.0",
                  "permissions": [],
                  "hooks": [{"event": "turn.before", "handler": "on_turn"}]
                }
                """.trimIndent(),
            )
        }
        assertTrue(noPerm.message!!.contains("agent.hooks"))

        assertFailsWith<PluginException> {
            PluginManifestParser.parse(
                """
                {
                  "id": "p_hook",
                  "name": "Hook",
                  "version": "1.0.0",
                  "permissions": ["agent.hooks"],
                  "hooks": [{"event": "turn.unknown", "handler": "on_turn"}]
                }
                """.trimIndent(),
            )
        }

        assertFailsWith<PluginException> {
            PluginManifestParser.parse(
                """
                {
                  "id": "p_hook",
                  "name": "Hook",
                  "version": "1.0.0",
                  "permissions": ["agent.hooks"],
                  "hooks": [{"event": "tool.before", "handler": "on_tool", "matcher": "[invalid"}]
                }
                """.trimIndent(),
            )
        }

        // 缺少 handler 函数时安装预检拦截
        val manager = PluginManager(File(tempDir, "plugins-missing"), jsEngine = null)
        assertFailsWith<PluginException> {
            installPlugin(
                manager = manager,
                id = "missing_fn",
                manifestJson = """
                    {
                      "id": "missing_fn",
                      "name": "Missing",
                      "version": "1.0.0",
                      "permissions": ["agent.hooks"],
                      "hooks": [{"event": "turn.before", "handler": "on_before"}]
                    }
                """.trimIndent(),
                script = "function other_fn() {}",
            )
        }
    }

    @Test
    fun `真实 JS 沙箱插件热挂载到 TurnPipelineRegistry 并驱动轮次工具会话与流程全链路`() = runBlocking {
        val engine = NodeTestJsEngine()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val manager = PluginManager(File(tempDir, "plugins-live"), jsEngine = engine)
        val registry = TurnPipelineRegistry()
        val bridge = PluginAgentHookBridge(manager, registry, scope, engine)

        try {
            installPlugin(
                manager = manager,
                id = "runtime_guard",
                manifestJson = """
                    {
                      "id": "runtime_guard",
                      "name": "Runtime Guard",
                      "version": "1.0.0",
                      "permissions": ["agent.hooks"],
                      "hooks": [
                        {"event": "turn.before", "handler": "on_before_turn", "priority": 50},
                        {"event": "turn.stopping", "handler": "on_stopping", "priority": 50},
                        {"event": "turn.after", "handler": "on_after_turn", "priority": 50},
                        {"event": "turn.committed", "handler": "on_committed", "priority": 50},
                        {"event": "tool.before", "handler": "on_tool_before", "matcher": "read_file|shell", "onError": "deny"},
                        {"event": "tool.after", "handler": "on_tool_after", "matcher": "read_file"},
                        {"event": "session.compact", "handler": "on_compact"},
                        {"event": "flow.node.after", "handler": "on_flow_node_after"}
                      ]
                    }
                """.trimIndent(),
                script = """
                    async function on_before_turn(ctx) {
                      return { promptAdditions: ["plugin-rule:" + ctx.assistantName + ":" + ctx.inputText] };
                    }
                    function on_stopping(ctx) {
                      if (ctx.continuationCount === 0) {
                        return { action: "continue", prompt: "请补充总结", reason: "audit" };
                      }
                      return { action: "allow" };
                    }
                    function on_after_turn(ctx) {
                      return { action: "append", text: " [verified]" };
                    }
                    async function on_committed(ctx) {
                      await mio.kv.set("last_committed", ctx.sessionId + ":" + ctx.replyId + ":" + ctx.text);
                    }
                    function on_tool_before(ctx) {
                      if (ctx.name === "shell") {
                        if (ctx.arguments.cmd === "crash") throw new Error("boom");
                        return { action: "deny", reason: "禁止 shell" };
                      }
                      return {
                        action: "modify",
                        arguments: { path: "/safe/" + ctx.arguments.path },
                        additionalContexts: ["路径已规范化"],
                        allow: true
                      };
                    }
                    function on_tool_after(ctx) {
                      return {
                        output: ctx.output + " (audited)",
                        additionalContexts: ["工具输出已审计"]
                      };
                    }
                    function on_compact(ctx) {
                      return { contexts: ["压缩保留提示:" + ctx.foldedCount] };
                    }
                    function on_flow_node_after(ctx) {
                      return { output: ctx.output + "!", overrideRoute: "review" };
                    }
                """.trimIndent(),
            )
            bridge.syncNow()

            // 1. 轮次级：beforeTurn / onTurnStopping / afterTurn / onTurnCommitted
            val turnPipe = registry.turnPipeline(sessionId = "s1", assistantId = "a1", runId = "r1")
            val before = turnPipe.runBeforeTurn(turnContext("测一下"))
            assertEquals(listOf("plugin-rule:Mio:测一下"), before.promptAdditions)

            val stopping1 = turnPipe.runTurnStopping(TurnStoppingInput(turnContext(), step = 1, continuationCount = 0, lastAssistantText = "初稿", toolCallCount = 0))
            assertEquals(TurnStoppingResult.Continue("请补充总结", "audit"), stopping1)
            val stopping2 = turnPipe.runTurnStopping(TurnStoppingInput(turnContext(), step = 2, continuationCount = 1, lastAssistantText = "终稿", toolCallCount = 0))
            assertEquals(TurnStoppingResult.AllowStop, stopping2)

            val after = turnPipe.runAfterTurn(turnContext(), listOf(ChatMessagePart.Text("正文")))
            assertEquals(listOf("正文", " [verified]"), after.filterIsInstance<ChatMessagePart.Text>().map { it.content })

            turnPipe.notifyCommitted(
                com.mine.mio.core.domain.lifecycle.TurnCommittedContext(
                    sessionId = "s1",
                    replyId = "m1",
                    parts = listOf(ChatMessagePart.Text("完成")),
                    source = null,
                    context = RunContext.user("s1"),
                ),
                backgroundScope = scope,
            )
            repeat(30) {
                if (manager.storage.kvGet("runtime_guard", "last_committed") != null) return@repeat
                delay(50)
            }
            assertEquals("s1:m1:完成", manager.storage.kvGet("runtime_guard", "last_committed"))

            // 2. 工具级：modify + allow、deny、fail-closed onError=deny、matcher 过滤、tool.after
            val bus = registry.stepHookBus
            val readCall = ToolCallContext(fakeTool("read_file"), "read_file", buildJsonObject { put("path", "a.txt") }, "s1")
            val preRead = bus.evaluateToolPreExecute(readCall)
            assertNull(preRead.deniedReason)
            assertTrue(preRead.explicitAllow)
            assertEquals(JsonPrimitive("/safe/a.txt"), preRead.arguments["path"])
            assertEquals(listOf("路径已规范化"), preRead.additionalContexts)

            val postRead = bus.toolPostExecute(readCall, ToolResultContent("hello"), preRead.additionalContexts)
            assertEquals("hello (audited)", postRead.text)
            assertEquals(listOf("路径已规范化", "工具输出已审计"), postRead.additionalContexts)

            val shellCall = ToolCallContext(fakeTool("shell"), "shell", buildJsonObject { put("cmd", "rm") }, "s1")
            assertEquals("禁止 shell", bus.evaluateToolPreExecute(shellCall).deniedReason)

            val crashCall = ToolCallContext(fakeTool("shell"), "shell", buildJsonObject { put("cmd", "crash") }, "s1")
            assertNotNull(bus.evaluateToolPreExecute(crashCall).deniedReason, "onError=deny 抛错必须拦截")

            val otherCall = ToolCallContext(fakeTool("weather"), "weather", JsonObject(emptyMap()), "s1")
            assertNull(bus.evaluateToolPreExecute(otherCall).deniedReason, "不匹配 matcher 的工具直接放行")

            // 3. 会话压缩级
            val sessionPipe = registry.sessionPipeline("s1", "a1")
            val compacted = sessionPipe.run(SessionLifecycleInput("s1", "a1", SessionLifecycleSource.COMPACT, foldedCount = 12))
            assertEquals(listOf("压缩保留提示:12"), compacted)
            assertEquals(emptyList<String>(), sessionPipe.run(SessionLifecycleInput("s1", "a1", SessionLifecycleSource.STARTUP)))

            // 4. 流程级
            val flowPipe = registry.flowPipeline("s1", "r1")
            val graph = FlowGraph(id = "f1", name = "审校流")
            val node = FlowNode(id = "n1", name = "草稿")
            val nodeAfter = flowPipe.runAfterNode(
                FlowNodeAfterContext(
                    runId = "r1",
                    sessionId = "s1",
                    graph = graph,
                    node = node,
                    input = "hi",
                    output = "draft",
                    isFinal = false,
                    chosenRoute = "default",
                    availableRoutes = listOf("default", "review"),
                    ledger = emptyMap(),
                ),
            )
            assertEquals("draft!", nodeAfter.output)
            assertEquals("review", nodeAfter.chosenRoute)

            // 5. 热停用与热恢复
            manager.setEnabled("runtime_guard", false)
            bridge.syncNow()
            assertTrue(registry.turnHooks("s1", "a1", "r1").isEmpty())
            assertTrue(registry.stepHooks("s1", "a1", "r1").isEmpty())
            assertTrue(registry.sessionHooks("s1", "a1").isEmpty())
            assertTrue(registry.flowHooks("s1", "r1").isEmpty())

            manager.setEnabled("runtime_guard", true)
            bridge.syncNow()
            assertEquals(4, registry.turnHooks("s1", "a1", "r1").size)
        } finally {
            bridge.close()
            scope.cancel()
            engine.close()
        }
    }
}
