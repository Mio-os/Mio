package com.mine.mio.core.plugin

import com.mine.mio.core.domain.lifecycle.TurnPipelineRegistry
import com.mine.mio.core.domain.tool.CompactBeforeDecision
import com.mine.mio.core.domain.tool.PreStepDecision
import com.mine.mio.core.domain.tool.RequestErrorDecision
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.model.PromptMessage
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.ToolSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

// 插件钩子契约升级与 Slash 命令单测（P1-4）：
// 验证 step.before 消息视图与 rewriteMessages、request.error、tool.additional_context、compact.before、作用域绑定与 /command。
class PluginHookUpgradeTest {

    @TempDir
    lateinit var tempDir: File

    @Test
    fun `新钩子契约与作用域隔离和Slash命令端到端通过`() = runBlocking {
        val engine = NodeJsSandboxEngine()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val pluginsDir = File(tempDir, "plugins").apply { mkdirs() }
            val stagingDir = File(tempDir, "staging").apply { mkdirs() }
            val manifest = """
                {
                  "id": "p_upgrade",
                  "name": "UpgradeTest",
                  "version": "1.0.0",
                  "permissions": ["agent.hooks"],
                  "hooks": [
                    { "event": "step.before", "handler": "on_step", "scope": "session", "scopeId": "s-only" },
                    { "event": "request.error", "handler": "on_req_err" },
                    { "event": "tool.additional_context", "handler": "on_tool_note" },
                    { "event": "compact.before", "handler": "on_before_compact" }
                  ],
                  "commands": [
                    { "name": "ping", "description": "健康检查", "handler": "cmd_ping" }
                  ]
                }
            """.trimIndent()
            val script = """
                function on_step(ctx) {
                  if (ctx.messages && ctx.messages.length > 0) {
                    return { rewriteMessages: [{ role: "user", text: "rewritten:" + ctx.messages[0].text }] };
                  }
                  return {};
                }
                function on_req_err(ctx) {
                  return { action: "retry", delayMs: 25, reason: "plugin-retry:" + ctx.attempt };
                }
                function on_tool_note(ctx) {
                  return { additionalContexts: ["note-for:" + ctx.name] };
                }
                function on_before_compact(ctx) {
                  return { additionalInstruction: "保留全部报错行号(" + ctx.messageCount + ")" };
                }
                function cmd_ping(ctx) {
                  return "pong:" + ctx.args;
                }
            """.trimIndent()
            File(stagingDir, "manifest.json").writeText(manifest)
            File(stagingDir, "main.js").writeText(script)

            val manager = PluginManager(pluginsDir = pluginsDir, jsEngine = engine)
            manager.installFrom(stagingDir, emptySet(), removeSource = false, confirmHighRisk = true)
            manager.setEnabled("p_upgrade", true)

            val registry = TurnPipelineRegistry()
            val bridge = PluginAgentHookBridge(manager, registry, scope, engine)
            try {
                // 1. session 作用域隔离：s-other 不触发，s-only 触发 rewriteMessages
                val otherOut = registry.stepHookBusFor(sessionId = "s-other")
                    .evaluatePreStep(1, listOf(PromptMessage("user", listOf("hello"))), "s-other")
                assertEquals("hello", otherOut.messages.single().texts.single())

                val scopedOut = registry.stepHookBusFor(sessionId = "s-only")
                    .evaluatePreStep(1, listOf(PromptMessage("user", listOf("hello"))), "s-only")
                assertTrue(scopedOut.rewritten)
                assertEquals("rewritten:hello", scopedOut.messages.single().texts.single())

                // 2. request.error
                val bus = registry.stepHookBusFor(sessionId = "s-only")
                val errDec = bus.requestError(
                    com.mine.mio.core.domain.tool.RequestErrorContext(
                        step = 1,
                        modelId = "gpt-5",
                        error = IllegalStateException("503"),
                        attempt = 2,
                        sawContent = false,
                        sessionId = "s-only",
                    ),
                )
                assertEquals(RequestErrorDecision.Retry(delayMs = 25L, reason = "plugin-retry:2"), errDec)

                // 3. tool.additional_context
                val dummyTool = object : Tool {
                    override val definition = ToolDefinition("read_file", "", JsonObject(emptyMap()), ToolSource.LOCAL)
                    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext) = ToolResultContent("ok")
                }
                val post = bus.toolPostExecute(
                    ToolCallContext(dummyTool, "read_file", JsonObject(emptyMap()), "s-only"),
                    ToolResultContent("ok"),
                )
                assertEquals(listOf("note-for:read_file"), post.additionalContexts)

                // 4. compact.before
                val compact = bus.beforeCompact(step = 3, messageCount = 12, sessionId = "s-only")
                assertEquals("保留全部报错行号(12)", compact.additionalInstruction)

                // 5. Slash 命令
                assertEquals(listOf("ping"), manager.listCommands().map { it.spec.name })
                assertEquals("pong:hello", manager.invokeCommand("/ping", "hello", "s-only"))
            } finally {
                bridge.close()
            }
        } finally {
            scope.cancel()
            engine.close()
        }
    }

    @Test
    fun `prompt_contribute、request_error 完整上下文与无损消息改写端到端通过`() = runBlocking {
        val engine = NodeJsSandboxEngine()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val pluginsDir = File(tempDir, "plugins2").apply { mkdirs() }
            val stagingDir = File(tempDir, "staging2").apply { mkdirs() }
            val manifest = """
                {
                  "id": "p_lossless",
                  "name": "LosslessTest",
                  "version": "1.0.0",
                  "permissions": ["agent.hooks"],
                  "hooks": [
                    { "event": "prompt.contribute", "handler": "on_prompt" },
                    { "event": "step.before", "handler": "on_step_keep_media" },
                    { "event": "request.error", "handler": "on_req_err_rewrite" }
                  ]
                }
            """.trimIndent()
            val script = """
                function on_prompt(ctx) {
                  return {
                    sections: [
                      { key: "p_note", role: "system", content: "from-plugin:" + ctx.sessionId, slot: "dynamic_tail" }
                    ]
                  };
                }
                function on_step_keep_media(ctx) {
                  return {
                    rewriteMessages: ctx.messages.map(m => ({ index: m.index, role: m.role, text: m.text + "|tagged" }))
                  };
                }
                function on_req_err_rewrite(ctx) {
                  if (ctx.messages && ctx.messages.length > 0 && ctx.sessionId === "s1") {
                    return {
                      action: "retry",
                      delayMs: 10,
                      reason: "compact:" + ctx.runId,
                      consumeTransientAttempt: false,
                      rewriteMessages: [
                        { index: 0, role: ctx.messages[0].role, text: "trimmed" }
                      ]
                    };
                  }
                  return { action: "pass" };
                }
            """.trimIndent()
            File(stagingDir, "manifest.json").writeText(manifest)
            File(stagingDir, "main.js").writeText(script)

            val manager = PluginManager(pluginsDir = pluginsDir, jsEngine = engine)
            manager.installFrom(stagingDir, emptySet(), removeSource = false, confirmHighRisk = true)
            manager.setEnabled("p_lossless", true)

            val registry = TurnPipelineRegistry()
            val bridge = PluginAgentHookBridge(manager, registry, scope, engine)
            try {
                // 1. prompt.contribute 注册进 TurnPipelineRegistry
                val contribs = registry.promptContributors(sessionId = "s1")
                assertEquals(1, contribs.size)
                val sections = contribs.single().contribute(
                    com.mine.mio.core.domain.prompt.pipeline.PromptContributionContext(
                        sessionId = "s1",
                        assistant = com.mine.mio.core.model.Assistant("a1", "Bot", ""),
                        config = com.mine.mio.core.model.SessionConfig(),
                        modelWireId = "gpt-5",
                        history = emptyList(),
                        userInputText = "hi",
                        toolNames = emptySet(),
                        systemPromptOverride = "",
                    ),
                )
                assertEquals("from-plugin:s1", sections.single().content)

                // 2. step.before 通过 index 无损保留 images / toolCalls
                val original = PromptMessage(
                    role = "user",
                    texts = listOf("look"),
                    images = listOf(com.mine.mio.core.model.PromptImage("file:///a.png")),
                )
                val pre = registry.stepHookBusFor("s1").evaluatePreStep(1, listOf(original), "s1")
                assertTrue(pre.rewritten)
                assertEquals("look|tagged", pre.messages.single().texts.single())
                assertEquals(original.images, pre.messages.single().images, "改写文本后原有图片不得丢失")

                // 3. request.error 收到完整 messages / sessionId / runId 并支持无损 rewriteMessages
                val errDec = registry.stepHookBusFor("s1").requestError(
                    com.mine.mio.core.domain.tool.RequestErrorContext(
                        step = 1,
                        modelId = "gpt-5",
                        error = IllegalStateException("context too long"),
                        attempt = 1,
                        sawContent = false,
                        messages = listOf(original),
                        keepTailMessages = 1,
                        sessionId = "s1",
                        assistantId = "a1",
                        runId = "r-99",
                    ),
                )
                assertTrue(errDec is RequestErrorDecision.Retry)
                val retry = errDec as RequestErrorDecision.Retry
                assertEquals("compact:r-99", retry.reason)
                assertEquals(false, retry.consumeTransientAttempt)
                assertEquals("trimmed", retry.rewrittenMessages?.single()?.texts?.single())
                assertEquals(original.images, retry.rewrittenMessages?.single()?.images)
            } finally {
                bridge.close()
            }
        } finally {
            scope.cancel()
            engine.close()
        }
    }
}
