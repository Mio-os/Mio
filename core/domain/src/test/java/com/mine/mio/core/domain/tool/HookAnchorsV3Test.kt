package com.mine.mio.core.domain.tool

import com.mine.mio.core.domain.lifecycle.SessionLifecycleHook
import com.mine.mio.core.domain.lifecycle.SessionLifecycleInput
import com.mine.mio.core.domain.lifecycle.SessionLifecyclePipeline
import com.mine.mio.core.domain.lifecycle.SessionLifecycleSource
import com.mine.mio.core.domain.lifecycle.TurnErrorContext
import com.mine.mio.core.domain.lifecycle.TurnLifecycleContext
import com.mine.mio.core.domain.lifecycle.TurnLifecycleHook
import com.mine.mio.core.domain.lifecycle.TurnLifecyclePipeline
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.PromptMessage
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.SessionPermission
import com.mine.mio.core.model.ToolAccess
import com.mine.mio.core.model.ToolApprovalPolicy
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.ToolSource
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// P2-1A 五级核心缺口锚点单测：request.before 链式改参、request.error 完整上下文、step.after、permission.request 硬门、turn.error、session.delete。
class HookAnchorsV3Test {

    private fun fakeTool(
        name: String,
        access: ToolAccess = ToolAccess.CHANGE,
        approval: ToolApprovalPolicy = ToolApprovalPolicy.ASK,
    ) = object : Tool {
        override val definition = ToolDefinition(name, name, JsonObject(emptyMap()), ToolSource.LOCAL, access = access, approval = approval)
        override suspend fun invoke(arguments: JsonObject, call: ToolCallContext) = ToolResultContent("ok")
    }

    @Test
    fun `evaluateRequest支持链式Modify合并且Block短路`() = runBlocking {
        val h1 = object : AgentHook {
            override suspend fun onRequest(step: Int, model: String?) = RequestDecision.Modify(
                modelId = "fallback-1",
                temperature = 0.2f,
                extraBodyPatch = buildJsonObject { put("a", 1) },
                extraHeaders = mapOf("X-Trace" to "t1"),
            )
        }
        val h2 = object : AgentHook {
            override suspend fun onRequest(step: Int, model: String?) = RequestDecision.Modify(
                maxTokens = 4096,
                extraBodyPatch = buildJsonObject { put("b", 2) },
                extraHeaders = mapOf("X-Env" to "dev"),
            )
        }
        val outcome = AgentHookBus(listOf(h1, h2)).evaluateRequest(1, "orig", "s1")
        assertNull(outcome.blockedReason)
        assertEquals("fallback-1", outcome.modelIdOverride)
        assertEquals(0.2f, outcome.temperatureOverride)
        assertEquals(4096, outcome.maxTokensOverride)
        assertEquals(mapOf("X-Trace" to "t1", "X-Env" to "dev"), outcome.extraHeaders)
        assertEquals(2, outcome.extraBodyPatch!!.size)

        val blocker = object : AgentHook {
            override suspend fun onRequest(step: Int, model: String?) = RequestDecision.Block("quota")
        }
        val blocked = AgentHookBus(listOf(h1, blocker, h2)).evaluateRequest(1, "orig", "s1")
        assertEquals("quota", blocked.blockedReason)
    }

    @Test
    fun `evaluatePermissionRequest硬守ALWAYS_ASK与DENY不可被Allow绕过且Deny优先`() = runBlocking {
        val allowAll = object : AgentHook {
            override suspend fun onPermissionRequest(context: PermissionRequestContext) = PermissionHookDecision.Allow
        }
        val normalCall = ToolCallContext(fakeTool("write_file", ToolAccess.CHANGE, ToolApprovalPolicy.ASK), "write_file", JsonObject(emptyMap()), "s1")
        assertEquals(
            PermissionHookDecision.Allow,
            AgentHookBus(listOf(allowAll)).evaluatePermissionRequest(PermissionRequestContext(normalCall, SessionPermission.GUARDED)),
        )

        val alwaysAskCall = ToolCallContext(fakeTool("danger_op", ToolAccess.ALWAYS_ASK, ToolApprovalPolicy.ASK), "danger_op", JsonObject(emptyMap()), "s1")
        assertEquals(
            PermissionHookDecision.Pass,
            AgentHookBus(listOf(allowAll)).evaluatePermissionRequest(PermissionRequestContext(alwaysAskCall, SessionPermission.GUARDED)),
            "ALWAYS_ASK 工具绝不可被审批钩子 Allow 绕过",
        )

        val denyHook = object : AgentHook {
            override suspend fun onPermissionRequest(context: PermissionRequestContext) = PermissionHookDecision.Deny("blocked by policy")
        }
        assertEquals(
            PermissionHookDecision.Deny("blocked by policy"),
            AgentHookBus(listOf(allowAll, denyHook)).evaluatePermissionRequest(PermissionRequestContext(alwaysAskCall, SessionPermission.GUARDED)),
            "Deny 始终生效且优先",
        )
    }

    @Test
    fun `requestError支持改写消息与切备用模型，turnError与sessionDelete正常广播`() = runBlocking {
        val errHook = object : AgentHook {
            override suspend fun onRequestError(context: RequestErrorContext): RequestErrorDecision =
                RequestErrorDecision.Retry(
                    delayMs = 10L,
                    reason = "fallback",
                    rewrittenMessages = context.messages.drop(1),
                    fallbackModelId = "backup-model",
                    consumeTransientAttempt = false,
                )
        }
        val dec = AgentHookBus(listOf(errHook)).requestError(
            RequestErrorContext(
                step = 1,
                modelId = "m1",
                error = IllegalStateException("503"),
                attempt = 1,
                sawContent = false,
                messages = listOf(PromptMessage("user", listOf("a")), PromptMessage("user", listOf("b"))),
                sessionId = "s1",
            ),
        ) as RequestErrorDecision.Retry
        assertEquals("backup-model", dec.fallbackModelId)
        assertEquals(1, dec.rewrittenMessages!!.size)
        assertTrue(!dec.consumeTransientAttempt)

        val seenErrors = mutableListOf<String>()
        val turnPipe = TurnLifecyclePipeline(
            listOf(
                object : TurnLifecycleHook {
                    override val id = "err-observer"
                    override suspend fun onTurnError(context: TurnErrorContext) {
                        seenErrors += "${context.aborted}:${context.error.message}"
                    }
                },
            ),
        )
        val turnCtx = TurnLifecycleContext(
            runId = "r1",
            sessionId = "s1",
            replyId = "m1",
            identity = TurnIdentity("s1"),
            assistant = Assistant("a1", "Mio", ""),
            config = SessionConfig(),
            input = emptyList(),
        )
        turnPipe.runTurnError(TurnErrorContext(turnCtx, IllegalStateException("boom"), aborted = false))
        assertEquals(listOf("false:boom"), seenErrors)

        val deleted = mutableListOf<String>()
        val sessPipe = SessionLifecyclePipeline(
            listOf(
                object : SessionLifecycleHook {
                    override val id = "cleanup"
                    override fun appliesTo(input: SessionLifecycleInput) = input.source == SessionLifecycleSource.DELETE
                    override suspend fun onSessionEvent(input: SessionLifecycleInput): List<String> {
                        deleted += input.sessionId
                        return emptyList()
                    }
                },
            ),
        )
        sessPipe.run(SessionLifecycleInput("s-del", source = SessionLifecycleSource.DELETE))
        assertEquals(listOf("s-del"), deleted)
    }
}
