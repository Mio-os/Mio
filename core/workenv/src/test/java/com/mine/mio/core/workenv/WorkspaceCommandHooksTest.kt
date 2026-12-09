package com.mine.mio.core.workenv

import com.mine.mio.core.domain.lifecycle.HookScope
import com.mine.mio.core.domain.lifecycle.TurnLifecycleContext
import com.mine.mio.core.domain.lifecycle.TurnPipelineRegistry
import com.mine.mio.core.domain.lifecycle.TurnStoppingInput
import com.mine.mio.core.domain.lifecycle.TurnStoppingResult
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.domain.tool.TurnIdentity
import com.mine.mio.core.domain.workspace.WorkspaceTrustEntry
import com.mine.mio.core.domain.workspace.WorkspaceTrustState
import com.mine.mio.core.domain.workspace.WorkspaceTrustStore
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatSession
import com.mine.mio.core.model.DEFAULT_WORKSPACE_CWD
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.ToolSource
import com.mine.mio.core.model.WorkEnvKind
import com.mine.mio.core.workenv.env.HostWorkEnvFactory
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.lang.reflect.Proxy

// 跨平台工作区命令钩子（.mio/hooks.json）全链路验证：
// 1. 零信任门：首次发现 PENDING 阻断 → /trust allow 放行 → 文件篡改（SHA-256 变化）自动回落 PENDING；
// 2. 真实原生 Shell 执行：turn.before 纯文本注入、tool.before exit=2 拦截、tool.after JSON 追加上下文、
//    turn.stopping exit=2 强制续跑、onError=deny 异常 fail-closed、MIO_HOOK_* 环境变量透传；
// 3. 动态切换工作区安全：Run 1 挂工作区 A → clearScope(Run 1) → Run 2 切工作区 B，零残留不串钩子。
class WorkspaceCommandHooksTest {

    private val isWindows: Boolean =
        System.getProperty("os.name").orEmpty().lowercase().contains("win")

    private fun cmdEcho(text: String): String =
        if (isWindows) "Write-Output '$text'" else "printf '%s\\n' '$text'"

    private fun cmdEchoEventEnv(): String =
        if (isWindows) "Write-Output \"evt=\$env:MIO_HOOK_EVENT\"" else "printf 'evt=%s\\n' \"\$MIO_HOOK_EVENT\""

    private fun cmdExitWithText(code: Int, text: String): String =
        if (isWindows) "Write-Output '$text'; exit $code" else "printf '%s\\n' '$text'; exit $code"

    private fun cmdEchoAdditionalContext(ctx: String): String =
        if (isWindows) "@{ additionalContexts = @('$ctx') } | ConvertTo-Json -Compress"
        else "printf '{\"additionalContexts\":[\"%s\"]}\\n' '$ctx'"

    @Test
    fun `零信任门控与防篡改、真实原生Shell钩子执行与动态切换工作区隔离`(@TempDir temp: File) = runBlocking {
        val dataDir = File(temp, "data").apply { mkdirs() }
        val projA = File(temp, "projA").apply { mkdirs() }
        val projB = File(temp, "projB").apply { mkdirs() }

        val hooksFileA = File(projA, ".mio/hooks.json").apply { parentFile.mkdirs() }
        hooksFileA.writeText(
            """
            {
              "hooks": [
                {
                  "event": "turn.before",
                  "command": ${jsonStr(cmdEchoEventEnv())},
                  "priority": 10
                },
                {
                  "event": "tool.before",
                  "matcher": "shell_exec",
                  "command": ${jsonStr(cmdExitWithText(2, "blocked-dangerous-shell"))},
                  "priority": 10
                },
                {
                  "event": "tool.after",
                  "matcher": "read_file",
                  "command": ${jsonStr(cmdEchoAdditionalContext("lint-ok-from-hook"))},
                  "priority": 10
                },
                {
                  "event": "turn.stopping",
                  "command": ${jsonStr(cmdExitWithText(2, "please-run-tests-before-stop"))},
                  "priority": 10
                },
                {
                  "event": "tool.before",
                  "matcher": "fail_closed_tool",
                  "command": ${jsonStr(cmdExitWithText(1, "boom"))},
                  "onError": "deny",
                  "priority": 20
                }
              ]
            }
            """.trimIndent(),
        )

        val hooksFileB = File(projB, ".mio/hooks.json").apply { parentFile.mkdirs() }
        hooksFileB.writeText(
            """
            {
              "hooks": [
                {
                  "event": "turn.before",
                  "command": ${jsonStr(cmdEcho("from-workspace-B"))},
                  "priority": 10
                }
              ]
            }
            """.trimIndent(),
        )

        val engine = HostWorkEnvFactory.create(dataDir)
        val envA = engine.store.create("projA", WorkEnvKind.HOST_SANDBOX, projA.absolutePath)
        val envB = engine.store.create("projB", WorkEnvKind.HOST_SANDBOX, projB.absolutePath)
        val configA = SessionConfig(workenvId = envA.id, workspaceCwd = DEFAULT_WORKSPACE_CWD, workspaceContext = true)
        val configB = SessionConfig(workenvId = envB.id, workspaceCwd = DEFAULT_WORKSPACE_CWD, workspaceContext = true)
        var currentSession = ChatSession(id = "s1", title = "t", assistantId = "a1", config = configA)
        val wsSource = WorkEnvWorkspaceSource(engine, fakeSessionRepo { currentSession })
        val trustStore = InMemoryTrustStore()
        val loader = WorkEnvWorkspaceHookLoader(engine, trustStore)
        val registry = TurnPipelineRegistry()

        // 1. 首次挂载：零信任门应阻断并返回待放行通知
        val runA1 = wsSource.open("s1", configA)!!
        val pendingMount = loader.mountForRun("run-1", "s1", runA1, registry)
        assertEquals(0, pendingMount.mountedCount)
        assertNotNull(pendingMount.pendingTrustId)
        assertTrue(pendingMount.notice.orEmpty().contains("/trust allow ${pendingMount.pendingTrustId}"))

        // 2. 用户放行后重新挂载：5 条钩子全部挂入 HookScope.Run("run-1")
        trustStore.setState(pendingMount.pendingTrustId!!, WorkspaceTrustState.TRUSTED)
        val trustedMount = loader.mountForRun("run-1", "s1", runA1, registry)
        assertEquals(5, trustedMount.mountedCount)
        assertNull(trustedMount.pendingTrustId)

        // 2a. turn.before 注入环境变量回显
        val turnCtx = TurnLifecycleContext(
            runId = "run-1",
            sessionId = "s1",
            replyId = "rep-1",
            identity = TurnIdentity("s1", "rep-1"),
            assistant = Assistant("a1", "Mio", ""),
            config = configA,
            input = listOf(ChatMessagePart.Text("hello")),
        )
        val beforeRes = registry.turnPipeline("s1", "a1", "run-1").runBeforeTurn(turnCtx)
        assertTrue(beforeRes.promptAdditions.any { it.contains("evt=turn.before") }) {
            "Expected evt=turn.before in ${beforeRes.promptAdditions}"
        }

        // 2b. tool.before 命中 matcher 且 exit=2 阻断
        val stepBus = registry.stepHookBusFor("s1", "a1", "run-1")
        val shellDecision = stepBus.evaluateToolPreExecute(fakeToolCall("shell_exec", "s1", "run-1"))
        assertNotNull(shellDecision.deniedReason)
        assertTrue(shellDecision.deniedReason.orEmpty().contains("blocked-dangerous-shell"))

        // 2c. tool.before 未命中 matcher 直接放行
        val readDecision = stepBus.evaluateToolPreExecute(fakeToolCall("read_file", "s1", "run-1"))
        assertNull(readDecision.deniedReason)

        // 2d. tool.before onError=deny 遇到非 0/2 退出码 fail-closed
        val failClosed = stepBus.evaluateToolPreExecute(fakeToolCall("fail_closed_tool", "s1", "run-1"))
        assertNotNull(failClosed.deniedReason)

        // 2e. tool.after JSON 输出追加 additionalContexts
        val afterContent = stepBus.toolPostExecute(
            fakeToolCall("read_file", "s1", "run-1"),
            ToolResultContent(text = "file body"),
        )
        assertTrue(afterContent.additionalContexts.contains("lint-ok-from-hook")) {
            "Expected lint-ok-from-hook in ${afterContent.additionalContexts}"
        }

        // 2f. turn.stopping exit=2 强制续跑
        val stopRes = registry.turnPipeline("s1", "a1", "run-1").runTurnStopping(
            TurnStoppingInput(
                turn = turnCtx,
                step = 1,
                continuationCount = 0,
                lastAssistantText = "done",
                toolCallCount = 1,
            ),
        )
        assertTrue(stopRes is TurnStoppingResult.Continue)
        assertTrue((stopRes as TurnStoppingResult.Continue).prompt.contains("please-run-tests-before-stop"))

        // 3. 篡改 projA/.mio/hooks.json：SHA-256 改变必须立即回落 PENDING，拒绝自动挂载
        hooksFileA.writeText(hooksFileA.readText() + "\n ")
        registry.clearScope(HookScope.Run("run-1"))
        val tamperedMount = loader.mountForRun("run-1b", "s1", runA1, registry)
        assertEquals(0, tamperedMount.mountedCount)
        assertNotNull(tamperedMount.pendingTrustId)

        // 4. 动态切换工作区到 projB（Run 2）：仅运行 projB 钩子，projA 零残留
        currentSession = currentSession.copy(config = configB)
        val runB = wsSource.open("s1", configB)!!
        val pendingB = loader.mountForRun("run-2", "s1", runB, registry)
        assertNotNull(pendingB.pendingTrustId)
        trustStore.setState(pendingB.pendingTrustId!!, WorkspaceTrustState.TRUSTED)
        val mountedB = loader.mountForRun("run-2", "s1", runB, registry)
        assertEquals(1, mountedB.mountedCount)

        val beforeB = registry.turnPipeline("s1", "a1", "run-2").runBeforeTurn(turnCtx.copy(runId = "run-2", config = configB))
        assertTrue(beforeB.promptAdditions.any { it.contains("from-workspace-B") })
        assertTrue(beforeB.promptAdditions.none { it.contains("evt=turn.before") })
        assertNull(registry.stepHookBusFor("s1", "a1", "run-2").evaluateToolPreExecute(fakeToolCall("shell_exec", "s1", "run-2")).deniedReason)
        registry.clearScope(HookScope.Run("run-2"))
    }

    private fun jsonStr(value: String): String =
        buildJsonObject { put("v", value) }["v"].toString()

    private fun fakeToolCall(name: String, sessionId: String, runId: String): ToolCallContext {
        val tool = object : Tool {
            override val definition = ToolDefinition(
                name = name,
                description = name,
                inputSchema = buildJsonObject {},
                source = ToolSource.LOCAL,
            )
            override suspend fun invoke(arguments: JsonObject, call: ToolCallContext) = ToolResultContent("ok")
        }
        return ToolCallContext(
            tool = tool,
            name = name,
            arguments = buildJsonObject {},
            sessionId = sessionId,
            runId = runId,
        )
    }

    private fun fakeSessionRepo(sessionProvider: () -> ChatSession): SessionRepository =
        Proxy.newProxyInstance(
            SessionRepository::class.java.classLoader,
            arrayOf(SessionRepository::class.java),
        ) { _, method, _ ->
            when (method.name) {
                "getById", "get" -> sessionProvider()
                else -> null
            }
        } as SessionRepository

    private class InMemoryTrustStore : WorkspaceTrustStore {
        private val entries = LinkedHashMap<String, WorkspaceTrustEntry>()
        private var seq = 0

        override suspend fun checkOrRegister(
            workspaceRoot: String,
            relativePath: String,
            sha256: String,
            assetType: String,
        ): WorkspaceTrustState {
            val key = "$workspaceRoot|$relativePath|$assetType"
            val existing = entries[key]
            if (existing != null && existing.sha256 == sha256) return existing.state
            val id = existing?.id ?: "trust-${++seq}"
            entries[key] = WorkspaceTrustEntry(
                id = id,
                workspaceRoot = workspaceRoot,
                relativePath = relativePath,
                assetType = assetType,
                sha256 = sha256,
                state = WorkspaceTrustState.PENDING,
            )
            return WorkspaceTrustState.PENDING
        }

        override suspend fun setState(id: String, state: WorkspaceTrustState): WorkspaceTrustEntry? {
            val hit = entries.entries.firstOrNull { it.value.id == id } ?: return null
            val updated = hit.value.copy(state = state)
            entries[hit.key] = updated
            return updated
        }

        override suspend fun listAll(state: WorkspaceTrustState?): List<WorkspaceTrustEntry> =
            entries.values.filter { state == null || it.state == state }

        override suspend fun reset() = entries.clear()
    }
}
