package com.mine.mio.core.plugin

import com.mine.mio.core.domain.lifecycle.SessionLifecycleInput
import com.mine.mio.core.domain.lifecycle.SessionLifecycleSource
import com.mine.mio.core.domain.lifecycle.TurnErrorContext
import com.mine.mio.core.domain.lifecycle.TurnLifecycleContext
import com.mine.mio.core.domain.lifecycle.TurnPipelineRegistry
import com.mine.mio.core.domain.tool.PermissionHookDecision
import com.mine.mio.core.domain.tool.PermissionRequestContext
import com.mine.mio.core.domain.tool.RequestErrorContext
import com.mine.mio.core.domain.tool.RequestErrorDecision
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.domain.tool.TurnIdentity
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.PromptMessage
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.SessionPermission
import com.mine.mio.core.model.ToolAccess
import com.mine.mio.core.model.ToolApprovalPolicy
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.ToolSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

// P2-1D 真 Node 沙箱端到端单测：
// 全量验证 request.before 改参、request.error 切备用模型/改消息、step.after、permission.request（含 ALWAYS_ASK 硬门）、turn.error 与 session.delete。
class PluginHookAnchorsV3Test {

    @TempDir
    lateinit var tempDir: File

    @Test
    fun `all P2-1D plugin hook anchors execute end-to-end in real Node sandbox`() = runBlocking {
        val engine = NodeJsSandboxEngine()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val pluginsDir = File(tempDir, "plugins").apply { mkdirs() }
            val stagingDir = File(tempDir, "staging").apply { mkdirs() }
            File(stagingDir, "manifest.json").writeText(
                """
                {
                  "id": "p_anchors_v3",
                  "name": "AnchorsV3",
                  "version": "1.0.0",
                  "permissions": ["agent.hooks"],
                  "hooks": [
                    { "event": "request.before", "handler": "on_req_before" },
                    { "event": "request.error", "handler": "on_req_error" },
                    { "event": "step.after", "handler": "on_step_after" },
                    { "event": "permission.request", "handler": "on_perm_req" },
                    { "event": "turn.error", "handler": "on_turn_err" },
                    { "event": "session.deleted", "handler": "on_sess_del" }
                  ]
                }
                """.trimIndent(),
            )
            File(stagingDir, "main.js").writeText(
                """
                function on_req_before(ctx) {
                  return {
                    action: "modify",
                    modelId: "m-routed",
                    temperature: 0.25,
                    maxTokens: 2048,
                    extraHeaders: { "X-Plugin-Trace": "step-" + ctx.step },
                    extraBodyPatch: { reasoning_effort: "low" }
                  };
                }
                function on_req_error(ctx) {
                  return {
                    action: "retry",
                    delayMs: 10,
                    reason: "fallback-route",
                    fallbackModelId: "m-backup",
                    consumeTransientAttempt: false,
                    rewriteMessages: [{ role: "user", text: "trimmed-retry" }]
                  };
                }
                function on_step_after(ctx) {
                  return {
                    rewriteMessages: [{ role: "user", text: "post-step:" + ctx.messageCount }]
                  };
                }
                function on_perm_req(ctx) {
                  if (ctx.name === "blocked_tool") return { action: "deny", reason: "plugin-blocked" };
                  return { action: "allow" };
                }
                async function on_turn_err(ctx) {
                  await mio.kv.set("last_turn_err", ctx.sessionId + ":" + ctx.aborted + ":" + ctx.error);
                }
                async function on_sess_del(ctx) {
                  await mio.kv.set("last_deleted_session", ctx.sessionId + ":" + ctx.source);
                  return [];
                }
                """.trimIndent(),
            )

            val manager = PluginManager(pluginsDir = pluginsDir, jsEngine = engine)
            manager.installFrom(stagingDir, emptySet(), removeSource = false, confirmHighRisk = true)
            manager.setEnabled("p_anchors_v3", true)

            val registry = TurnPipelineRegistry()
            val bridge = PluginAgentHookBridge(manager, registry, scope, engine)
            try {
                val bus = registry.stepHookBusFor(sessionId = "s-v3")

                // 1. request.before 改参
                val gate = bus.evaluateRequest(step = 2, model = "m-orig", sessionId = "s-v3")
                assertEquals("m-routed", gate.modelIdOverride)
                assertEquals(0.25f, gate.temperatureOverride)
                assertEquals(2048, gate.maxTokensOverride)
                assertEquals(mapOf("X-Plugin-Trace" to "step-2"), gate.extraHeaders)
                assertEquals(buildJsonObject { put("reasoning_effort", JsonPrimitive("low")) }, gate.extraBodyPatch)

                // 2. request.error 切备用模型 + 改消息 + 不扣瞬态次数
                val errDec = bus.requestError(
                    RequestErrorContext(
                        step = 1,
                        modelId = "m-orig",
                        error = IllegalStateException("overloaded"),
                        attempt = 1,
                        sawContent = false,
                        sessionId = "s-v3",
                    ),
                )
                assertTrue(errDec is RequestErrorDecision.Retry)
                errDec as RequestErrorDecision.Retry
                assertEquals("m-backup", errDec.fallbackModelId)
                assertFalse(errDec.consumeTransientAttempt)
                assertEquals("trimmed-retry", errDec.rewrittenMessages?.single()?.texts?.single())

                // 3. step.after 改写消息
                val postStep = bus.evaluatePostStep(1, listOf(PromptMessage("user", listOf("raw"))), sessionId = "s-v3")
                assertTrue(postStep.rewritten)
                assertEquals("post-step:1", postStep.messages.single().texts.single())

                // 4. permission.request：普通 ASK 可 Allow/Deny，ALWAYS_ASK 不可被插件 Allow 绕过
                fun dummyCall(name: String, access: ToolAccess): ToolCallContext {
                    val tool = object : Tool {
                        override val definition = ToolDefinition(
                            name = name,
                            description = "",
                            inputSchema = JsonObject(emptyMap()),
                            source = ToolSource.LOCAL,
                            access = access,
                            approval = ToolApprovalPolicy.ASK,
                        )
                        override suspend fun invoke(arguments: JsonObject, call: ToolCallContext) = ToolResultContent("ok")
                    }
                    return ToolCallContext(tool, name, JsonObject(emptyMap()), "s-v3")
                }
                assertEquals(
                    PermissionHookDecision.Allow,
                    bus.evaluatePermissionRequest(PermissionRequestContext(dummyCall("shell_ok", ToolAccess.SHELL), SessionPermission.GUARDED)),
                )
                assertEquals(
                    PermissionHookDecision.Deny("plugin-blocked"),
                    bus.evaluatePermissionRequest(PermissionRequestContext(dummyCall("blocked_tool", ToolAccess.SHELL), SessionPermission.GUARDED)),
                )
                assertEquals(
                    PermissionHookDecision.Pass,
                    bus.evaluatePermissionRequest(PermissionRequestContext(dummyCall("danger_op", ToolAccess.ALWAYS_ASK), SessionPermission.GUARDED)),
                )

                // 5. turn.error 触发并落 KV
                val turnCtx = TurnLifecycleContext(
                    runId = "r-err",
                    sessionId = "s-v3",
                    replyId = "rep-1",
                    identity = TurnIdentity(sessionId = "s-v3"),
                    assistant = Assistant("a1", "A", ""),
                    config = SessionConfig(),
                    input = emptyList(),
                )
                registry.turnPipeline("s-v3").runTurnError(TurnErrorContext(turnCtx, RuntimeException("boom"), aborted = true))
                assertEquals("s-v3:true:boom", manager.storage.kvGet("p_anchors_v3", "last_turn_err"))

                // 6. session.delete 仅在 DELETE 时触发
                registry.sessionPipeline("s-v3").run(SessionLifecycleInput("s-v3", source = SessionLifecycleSource.STARTUP))
                assertEquals(null, manager.storage.kvGet("p_anchors_v3", "last_deleted_session"))
                registry.sessionPipeline("s-v3").run(SessionLifecycleInput("s-v3", source = SessionLifecycleSource.DELETE))
                assertEquals("s-v3:delete", manager.storage.kvGet("p_anchors_v3", "last_deleted_session"))
            } finally {
                bridge.close()
            }
        } finally {
            scope.cancel()
            engine.close()
        }
    }
}
