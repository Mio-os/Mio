package com.mine.mio.core.tools

import com.mine.mio.core.domain.lifecycle.TurnPipelineRegistry
import com.mine.mio.core.domain.tool.AgentHook
import com.mine.mio.core.domain.tool.AgentHookBus
import com.mine.mio.core.domain.tool.PermissionEnvironmentSource
import com.mine.mio.core.domain.tool.PermissionHookDecision
import com.mine.mio.core.domain.tool.PermissionRequestContext
import com.mine.mio.core.domain.tool.SessionPermissionStore
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.domain.tool.ToolCatalog
import com.mine.mio.core.domain.tool.ToolRevealRegistry
import com.mine.mio.core.domain.tool.TurnIdentity
import com.mine.mio.core.model.ChatSession
import com.mine.mio.core.model.RunContext
import com.mine.mio.core.model.RunSource
import com.mine.mio.core.model.SessionPermissionRecords
import com.mine.mio.core.model.ToolAccess
import com.mine.mio.core.model.ToolApprovalPolicy
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.ToolSource
import com.mine.mio.core.tools.local.FakeSessionRepository
import com.mine.mio.core.tools.local.ReadToolOutputTool
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class ToolOutputSpillAndPermissionHookTest {

    private class FakeTool(
        override val definition: ToolDefinition,
        private val out: ToolResultContent,
    ) : Tool {
        override suspend fun invoke(arguments: JsonObject, call: ToolCallContext) = out
    }

    private class FakeCatalog(private vararg val tools: Tool) : ToolCatalog {
        override fun all(): List<Tool> = tools.toList()
        override fun findByName(name: String): Tool? = tools.firstOrNull { it.definition.name == name }
        override suspend fun refreshMCP(serverIds: List<String>) = Unit
    }

    private fun def(
        name: String,
        access: ToolAccess = ToolAccess.READ,
        approval: ToolApprovalPolicy = ToolApprovalPolicy.ALLOW,
    ) = ToolDefinition(
        name = name,
        description = "test",
        inputSchema = JsonObject(mapOf("type" to JsonPrimitive("object"))),
        source = ToolSource.LOCAL,
        access = access,
        approval = approval,
    )

    @Test
    fun `plugin tool after hook sees full untruncated output before ToolOutputSpillHook runs`(@TempDir tempDir: File) = runBlocking {
        val spillStore = ToolOutputSpillStore(File(tempDir, "spill"))
        val revealRegistry = ToolRevealRegistry()
        val registry = TurnPipelineRegistry().apply {
            registerStepHook(
                id = ToolOutputSpillHook.HOOK_ID,
                hook = ToolOutputSpillHook(spillStore, revealRegistry),
                priority = ToolOutputSpillHook.DEFAULT_PRIORITY,
            )
        }

        val huge = "A".repeat(30_000)
        var seenLen = -1
        registry.registerStepHook(
            id = "plugin.condenser",
            hook = object : AgentHook {
                override suspend fun onToolPostExecute(call: ToolCallContext, result: ToolResultContent): ToolResultContent {
                    seenLen = result.text.length
                    return result.copy(text = "condensed:${result.text.length}")
                }
            },
            priority = 200,
        )

        val dispatcher = ToolDispatcherImpl(
            catalog = FakeCatalog(FakeTool(def("dump"), ToolResultContent(huge))),
            hooks = registry.stepHookBus,
            spillStore = spillStore,
            revealRegistry = revealRegistry,
            includeDefaultSpillHook = !registry.hasStepHook(ToolOutputSpillHook.HOOK_ID),
        )
        val res = dispatcher.dispatch("dump", JsonObject(emptyMap()), TurnIdentity(sessionId = "s-1"), callId = "c-1")
        assertEquals(30_000, seenLen)
        assertEquals("condensed:30000", res.text)
        assertTrue(revealRegistry.revealed("s-1").isEmpty(), "精简后未超限不应触发落盘揭示")
    }

    @Test
    fun `ToolOutputSpillHook spills large output and reveals read_tool_output when plugin does not shrink`(@TempDir tempDir: File) = runBlocking {
        val spillStore = ToolOutputSpillStore(File(tempDir, "spill"))
        val revealRegistry = ToolRevealRegistry()
        val registry = TurnPipelineRegistry().apply {
            registerStepHook(
                id = ToolOutputSpillHook.HOOK_ID,
                hook = ToolOutputSpillHook(spillStore, revealRegistry),
                priority = ToolOutputSpillHook.DEFAULT_PRIORITY,
            )
        }
        val dispatcher = ToolDispatcherImpl(
            catalog = FakeCatalog(FakeTool(def("dump"), ToolResultContent("H".repeat(8_000) + "M".repeat(10_000) + "T".repeat(16_000)))),
            hooks = registry.stepHookBus,
            spillStore = spillStore,
            revealRegistry = revealRegistry,
            includeDefaultSpillHook = !registry.hasStepHook(ToolOutputSpillHook.HOOK_ID),
        )
        val res = dispatcher.dispatch("dump", JsonObject(emptyMap()), TurnIdentity(sessionId = "s-2"), callId = "c-2")
        assertTrue(res.text.contains("完整输出已落盘"))
        assertTrue(ReadToolOutputTool.TOOL_NAME in revealRegistry.revealed("s-2"))
    }

    @Test
    fun `permission hook can allow or deny normal ASK tool but cannot bypass ALWAYS_ASK`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob())
        try {
            val sessions = FakeSessionRepository().apply { add(ChatSession(id = "s-perm", title = "T")) }
            val store = object : SessionPermissionStore {
                override val records = MutableStateFlow(SessionPermissionRecords())
                override suspend fun setPlanned(sessionId: String, planned: Boolean) {}
                override suspend fun setFull(sessionId: String, grantId: String) {}
                override suspend fun retainSessions(sessionIds: Set<String>) {}
            }
            val envFlow = MutableStateFlow(com.mine.mio.core.domain.tool.PermissionEnvironment())
            val envSource = object : PermissionEnvironmentSource {
                override fun observe(sessionId: String) = envFlow
                override suspend fun get(sessionId: String) = envFlow.value
            }

            var decision: PermissionHookDecision = PermissionHookDecision.Allow
            val hooks = AgentHookBus(
                listOf(
                    object : AgentHook {
                        override suspend fun onPermissionRequest(context: PermissionRequestContext) = decision
                    },
                ),
            )
            val controller = SessionPermissionController(store, envSource, sessions, scope = scope, hooks = hooks)

            // 1. 普通 SHELL/ASK 工具：钩子 Allow 可跳过审批弹窗直接放行
            val shellTool = FakeTool(def("run_shell", ToolAccess.SHELL, ToolApprovalPolicy.ASK), ToolResultContent("ok"))
            val shellCall = ToolCallContext(
                tool = shellTool,
                name = "run_shell",
                arguments = JsonObject(emptyMap()),
                sessionId = "s-perm",
                runSource = RunSource.USER,
                context = RunContext.user("s-perm"),
            )
            val allowedRes = controller.execute(shellCall) { ToolResultContent("ran") }
            assertFalse(allowedRes.isError)
            assertEquals("ran", allowedRes.text)
            assertTrue(controller.pending("s-perm").first().isEmpty())

            // 2. 钩子 Deny：返回 PERMISSION_DENIED
            decision = PermissionHookDecision.Deny("策略禁止该命令")
            val deniedRes = controller.execute(shellCall) { ToolResultContent("ran") }
            assertTrue(deniedRes.isError)
            assertTrue(deniedRes.text.contains("PERMISSION_DENIED: 策略禁止该命令"))

            // 3. ALWAYS_ASK 硬阶：即使钩子返回 Allow 也绝不放行（非交互调用直接报 INTERACTION_UNAVAILABLE）
            decision = PermissionHookDecision.Allow
            val alwaysAskTool = FakeTool(def("danger", ToolAccess.ALWAYS_ASK, ToolApprovalPolicy.ASK), ToolResultContent("ok"))
            val nonInteractiveCall = ToolCallContext(
                tool = alwaysAskTool,
                name = "danger",
                arguments = JsonObject(emptyMap()),
                sessionId = "s-perm",
                runSource = RunSource.SCHEDULE,
                context = RunContext(),
            )
            val blockedRes = controller.execute(nonInteractiveCall) { ToolResultContent("ran") }
            assertTrue(blockedRes.isError)
            assertTrue(blockedRes.text.contains("INTERACTION_UNAVAILABLE"))
        } finally {
            scope.cancel()
        }
    }
}
