package com.mine.mio.core.tools

import com.mine.mio.core.domain.tool.PermissionEnvironment
import com.mine.mio.core.domain.tool.PermissionEnvironmentSource
import com.mine.mio.core.domain.tool.SessionPermissionStore
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.model.ChatSession
import com.mine.mio.core.model.RunSource
import com.mine.mio.core.model.SessionPermission
import com.mine.mio.core.model.SessionPermissionRecords
import com.mine.mio.core.model.SessionStorageAccess
import com.mine.mio.core.model.ToolAccess
import com.mine.mio.core.model.ToolApprovalPolicy
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.ToolSource
import com.mine.mio.core.tools.local.FakeSessionRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SessionPermissionTest {
    @Test
    fun `read only and autonomous preserve operation approval boundaries`() {
        val policy = SessionToolPolicy
        val read = definition(ToolAccess.READ)
        val shell = definition(ToolAccess.SHELL, approval = ToolApprovalPolicy.ASK)
        val write = definition(ToolAccess.WRITE)
        val unknown = definition(ToolAccess.READ, source = ToolSource.MCP)
        assertEquals(ToolAdmission.ALLOW, policy.decide(SessionPermission.PLAN, read))
        assertEquals(ToolAdmission.DENY, policy.decide(SessionPermission.PLAN, write))
        assertEquals(ToolAdmission.DENY, policy.decide(SessionPermission.PLAN, shell))
        assertEquals(ToolAdmission.DENY, policy.decide(SessionPermission.PLAN, unknown))
        assertEquals(ToolAdmission.ALLOW, policy.decide(SessionPermission.GUARDED, write))
        assertEquals(ToolAdmission.ASK, policy.decide(SessionPermission.GUARDED, shell))
        assertEquals(ToolAdmission.ASK, policy.decide(SessionPermission.GUARDED, unknown))
        assertEquals(ToolAdmission.ASK, policy.decide(SessionPermission.GUARDED, definition(ToolAccess.NATIVE)))
    }

    @Test
    fun `full access runs every offered eligible tool without another approval except ALWAYS_ASK`() = fixture {
        controller.attachApprovalHost("a").use {
            grant("a")
            val autoTools = ToolAccess.entries
                .filter { it != ToolAccess.ALWAYS_ASK }
                .map { definition(it, ToolApprovalPolicy.ASK) } +
                listOf(definition(ToolAccess.READ, source = ToolSource.MCP), definition(ToolAccess.READ, source = ToolSource.PLUGIN))
            val alwaysAskDef = definition(ToolAccess.ALWAYS_ASK, ToolApprovalPolicy.ASK)
            val allTools = autoTools + alwaysAskDef
            val identity = com.mine.mio.core.domain.tool.TurnIdentity("a", runSource = RunSource.USER, context = com.mine.mio.core.model.RunContext.user("a"))
            assertEquals(allTools, controller.filterOffers(identity, allTools))
            for (definition in autoTools) {
                val tool = object : Tool {
                    override val definition = definition
                    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext) = error("stub")
                }
                val call = ToolCallContext(tool, definition.name, JsonObject(emptyMap()), "a", runSource = RunSource.USER, context = com.mine.mio.core.model.RunContext.user("a"))
                assertFalse(controller.execute(call) { ToolResultContent("ok") }.isError)
            }
            assertTrue(controller.pending("a").first().isEmpty())

            // 反例：即使处于 FULL 模式，ALWAYS_ASK 工具也绝不得免审放行
            val alwaysAskTool = object : Tool {
                override val definition = alwaysAskDef
                override suspend fun invoke(arguments: JsonObject, call: ToolCallContext) = error("stub")
            }
            val askCall = ToolCallContext(alwaysAskTool, alwaysAskDef.name, JsonObject(emptyMap()), "a", runSource = RunSource.USER, context = com.mine.mio.core.model.RunContext.user("a"))
            val pendingRun = async { controller.execute(askCall) { ToolResultContent("approved-ok") } }
            val card = controller.pending("a").first { it.isNotEmpty() }.single()
            controller.resolve("a", card.id, true)
            assertFalse(pendingRun.await().isError)
        }
    }

    @Test
    fun `only current host can confirm and full access is scoped to a session`() = fixture {
        val a = controller.attachApprovalHost("a")
        controller.requestChange("a", SessionPermission.FULL)
        val challenge = requireNotNull(controller.observe("a").first().challengeId)
        controller.confirmChange("b", challenge)
        assertEquals(SessionPermission.GUARDED, controller.observe("b").first().mode)
        a.close()
        controller.attachApprovalHost("a").use {
            controller.confirmChange("a", challenge)
            assertEquals(SessionPermission.GUARDED, controller.observe("a").first().mode)
            grant("a")
            assertEquals(SessionPermission.FULL, controller.observe("a").first().mode)
            assertEquals(SessionPermission.GUARDED, controller.observe("b").first().mode)
            assertNull(controller.observe("a").first().challengeId)
        }
    }

    @Test
    fun `headless and background calls cannot use an interactive grant`() = fixture {
        controller.attachApprovalHost("a").use {
            grant("a")
            for (source in listOf(RunSource.SCHEDULE, RunSource.JOB, RunSource.SUBAGENT, RunSource.EXTERNAL)) {
                val result = controller.execute(call(ToolAccess.SHELL, source)) { error("background call ran") }
                assertTrue(result.isError)
            }
            assertFalse(controller.execute(call(ToolAccess.SHELL)) { ToolResultContent("ok") }.isError)
        }
    }

    @Test
    fun `revoking full access cancels an admitted call and switches to plan`() = fixture {
        controller.attachApprovalHost("a").use {
            grant("a")
            val started = CompletableDeferred<Unit>()
            val running = async {
                controller.execute(call(ToolAccess.SHELL)) {
                    started.complete(Unit)
                    awaitCancellation()
                }
            }
            started.await()
            controller.requestChange("a", SessionPermission.PLAN)
            assertTrue(running.await().isError)
            val state = controller.observe("a").first()
            assertEquals(SessionPermission.PLAN, state.mode)
            assertFalse(state.stopping)
        }
    }

    @Test
    fun `changing the work environment keeps the selected execution mode`() = fixture {
        controller.attachApprovalHost("a").use {
            grant("a")
            environment.value = PermissionEnvironment(workspaceId = "other", storage = SessionStorageAccess.SHARED)
            assertEquals(SessionPermission.FULL, controller.observe("a").first().mode)
            assertFalse(controller.execute(call(ToolAccess.NATIVE)) { ToolResultContent("ok") }.isError)
        }
    }

    @Test
    fun `full access does not ask again for a cross session configuration call`() = fixture {
        controller.attachApprovalHost("a").use {
            controller.requestChange("b", SessionPermission.PLAN)
            grant("a")
            val update = call(ToolAccess.CHANGE).copy(
                name = "config_patch",
                arguments = JsonObject(
                    mapOf(
                        "domain" to JsonPrimitive("session_config"),
                        "id" to JsonPrimitive("b"),
                    ),
                ),
            )
            assertFalse(controller.execute(update) { ToolResultContent("ok") }.isError)
        }
    }

    @Test
    fun `a pending approval is scoped to its host and removed on downgrade`() = fixture {
        controller.attachApprovalHost("a").use {
            val pending = async {
                controller.execute(call(ToolAccess.CHANGE)) { error("stale approval ran") }
            }
            val card = controller.pending("a").first { it.isNotEmpty() }.single()
            controller.resolve("b", card.id, true)
            assertFalse(pending.isCompleted)
            controller.requestChange("a", SessionPermission.PLAN)
            controller.resolve("a", card.id, true)
            assertTrue(pending.await().isError)
            assertTrue(controller.pending("a").first().isEmpty())
        }
    }

    @Test
    fun `only a child delegated by the current grant can use full permissions`() = fixture {
        controller.attachApprovalHost("a").use {
            grant("a")
            var grant: String? = null
            controller.execute(call(ToolAccess.READ)) {
                grant = it.context.authority?.grantId
                ToolResultContent("ok")
            }
            val child = call(ToolAccess.WRITE, RunSource.SUBAGENT).copy(
                sessionId = "child", context = com.mine.mio.core.model.RunContext(com.mine.mio.core.model.RunAuthority("a", "chain", com.mine.mio.core.model.RunAuthority.Role.DELEGATED, requireNotNull(grant))),
            )
            controller.execute(child) {
                assertEquals(SessionPermission.FULL, it.permission)
                ToolResultContent("ok")
            }
            controller.requestChange("a", SessionPermission.GUARDED)
            grant("a")
            controller.execute(child) {
                assertEquals(SessionPermission.GUARDED, it.permission)
                ToolResultContent("ok")
            }
        }
    }

    @Test
    fun `dispatcher rejects a stale declaration even when the tool exists`() = fixture {
        val call = call(ToolAccess.WRITE)
        val catalog = object : com.mine.mio.core.domain.tool.ToolCatalog {
            override fun all() = listOf(call.tool)
            override fun findByName(name: String) = all().singleOrNull { it.definition.name == name }
            override suspend fun refreshMCP(serverIds: List<String>) = Unit
        }
        val dispatcher = ToolDispatcherImpl(catalog, permissions = controller)
        val identity = com.mine.mio.core.domain.tool.TurnIdentity(
            "a", runSource = RunSource.USER, context = com.mine.mio.core.model.RunContext.user("a"), offeredToolNames = emptySet(),
        )
        assertTrue(dispatcher.dispatch(call.name, call.arguments, identity).isError)
        controller.requestChange("a", SessionPermission.PLAN)
        assertTrue(dispatcher.filterOffers(identity, listOf(call.tool.definition)).isEmpty())
        assertTrue(dispatcher.dispatch(call.name, call.arguments, identity.copy(offeredToolNames = setOf(call.name))).isError)
    }

    @Test
    fun `dispatcher delegates hard denial to the session policy when installed`() = fixture {
        val tool = object : Tool {
            override val definition = definition(ToolAccess.READ, ToolApprovalPolicy.DENY)
            override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent =
                ToolResultContent("unexpected invocation")
        }
        val catalog = object : com.mine.mio.core.domain.tool.ToolCatalog {
            override fun all() = listOf(tool)
            override fun findByName(name: String) = tool.takeIf { it.definition.name == name }
            override suspend fun refreshMCP(serverIds: List<String>) = Unit
        }
        val dispatcher = ToolDispatcherImpl(catalog, permissions = controller)
        val name = tool.definition.name
        val identity = com.mine.mio.core.domain.tool.TurnIdentity(
            "a", runSource = RunSource.USER, context = com.mine.mio.core.model.RunContext.user("a"), offeredToolNames = setOf(name),
        )

        controller.attachApprovalHost("a").use {
            grant("a")
            assertTrue(dispatcher.filterOffers(identity, listOf(tool.definition)).isEmpty())
            val result = dispatcher.dispatch(name, JsonObject(emptyMap()), identity)
            assertTrue(result.isError)
            assertEquals("PERMISSION_DENIED: 当前会话权限禁止此操作。", result.text)
        }
    }

    @Test
    fun `approving a call does not approve the next one`() = fixture {
        controller.attachApprovalHost("a").use {
            repeat(2) {
                val running = async { controller.execute(call(ToolAccess.CHANGE)) { ToolResultContent("ok") } }
                val card = controller.pending("a").first { it.isNotEmpty() }.single()
                controller.resolve("a", card.id, it == 0)
                assertEquals(it != 0, running.await().isError)
            }
        }
    }

    @Test
    fun `full access persists across controller restarts and clears on downgrade`() = fixture {
        controller.attachApprovalHost("a").use { grant("a") }
        val restarted = newController()
        restarted.attachApprovalHost("a").use {
            assertEquals(SessionPermission.FULL, restarted.observe("a").first().mode)
            restarted.requestChange("a", SessionPermission.FULL)
            assertNull(restarted.observe("a").first().challengeId)
            assertFalse(restarted.execute(call(ToolAccess.SHELL)) { ToolResultContent("ok") }.isError)
            restarted.requestChange("a", SessionPermission.GUARDED)
            assertEquals(SessionPermission.GUARDED, restarted.observe("a").first().mode)
        }
        val afterDowngrade = newController()
        assertEquals(SessionPermission.GUARDED, afterDowngrade.observe("a").first().mode)
    }

    @Test
    fun `plan mode allows readonly shell and process queries while rejecting writes`() = fixture {
        controller.requestChange("a", SessionPermission.PLAN)
        val shellDef = ToolDefinition(
            "workenv_shell", "", JsonObject(emptyMap()), ToolSource.LOCAL,
            group = com.mine.mio.core.domain.tool.WORKENV_TOOL_ID,
            approval = ToolApprovalPolicy.ASK, access = ToolAccess.SHELL,
        )
        val procDef = ToolDefinition(
            "workenv_process", "", JsonObject(emptyMap()), ToolSource.LOCAL,
            group = com.mine.mio.core.domain.tool.WORKENV_TOOL_ID,
            approval = ToolApprovalPolicy.ALLOW, access = ToolAccess.WRITE,
        )
        val identity = com.mine.mio.core.domain.tool.TurnIdentity(
            "a", runSource = RunSource.USER, context = com.mine.mio.core.model.RunContext.user("a"),
        )
        val offered = controller.filterOffers(identity, listOf(shellDef, procDef))
        assertEquals(listOf(shellDef, procDef), offered)

        assertFalse(controller.execute(namedCall(shellDef, mapOf("command" to "git status"))) { ToolResultContent("ok") }.isError)
        assertTrue(controller.execute(namedCall(shellDef, mapOf("command" to "npm run build"))) { error("must deny") }.isError)
        assertTrue(controller.execute(namedCall(shellDef, mapOf("command" to "ls $(touch x)"))) { error("must deny") }.isError)

        assertFalse(controller.execute(namedCall(procDef, mapOf("action" to "read"))) { ToolResultContent("ok") }.isError)
        assertFalse(controller.execute(namedCall(procDef, mapOf("action" to "list"))) { ToolResultContent("ok") }.isError)
        assertTrue(controller.execute(namedCall(procDef, mapOf("action" to "stop"))) { error("must deny") }.isError)
    }

    @Test
    fun `guarded mode auto-allows readonly shell, remembers approved prefix, blocks smuggling, and clears on rebind or downgrade`() = fixture {
        val shellDef = ToolDefinition(
            "workenv_shell", "", JsonObject(emptyMap()), ToolSource.LOCAL,
            group = com.mine.mio.core.domain.tool.WORKENV_TOOL_ID,
            approval = ToolApprovalPolicy.ASK, access = ToolAccess.SHELL,
        )
        controller.attachApprovalHost("a").use {
            // 1. 只读命令免弹窗直通
            assertFalse(controller.execute(namedCall(shellDef, mapOf("command" to "ls -la && git diff"))) { ToolResultContent("ok") }.isError)
            assertTrue(controller.pending("a").first().isEmpty())

            // 2. 构建命令首次弹窗带 rememberOption；记住前缀后同类免弹窗
            val first = async {
                controller.execute(namedCall(shellDef, mapOf("command" to "./gradlew :core:tools:test"))) { ToolResultContent("ok") }
            }
            val card = controller.pending("a").first { it.isNotEmpty() }.single()
            assertEquals("./gradlew:*", card.rememberOption?.pattern)
            assertNull(card.riskWarning)
            controller.resolve("a", card.id, allow = true, rememberPattern = "./gradlew:*")
            assertFalse(first.await().isError)

            assertFalse(controller.execute(namedCall(shellDef, mapOf("command" to "./gradlew :app:compileDebugKotlin"))) { ToolResultContent("ok") }.isError)
            assertTrue(controller.pending("a").first().isEmpty())

            // 3. 拼接高危尾段仍被拦截，且带 riskWarning 且无 rememberOption（伪造 pattern 亦不生效）
            val smuggled = async {
                controller.execute(namedCall(shellDef, mapOf("command" to "./gradlew test && rm -rf build"))) { ToolResultContent("ok") }
            }
            val dangerCard = controller.pending("a").first { it.isNotEmpty() }.single()
            assertNull(dangerCard.rememberOption)
            assertTrue(!dangerCard.riskWarning.isNullOrBlank())
            controller.resolve("a", dangerCard.id, allow = true, rememberPattern = "rm:*")
            assertFalse(smuggled.await().isError)

            // 伪造的 rm:* 未被记住，下条 rm 仍必须弹窗
            val rmCall = async {
                controller.execute(namedCall(shellDef, mapOf("command" to "rm -rf tmp"))) { ToolResultContent("ok") }
            }
            val rmCard = controller.pending("a").first { it.isNotEmpty() }.single()
            controller.resolve("a", rmCard.id, allow = false)
            assertTrue(rmCall.await().isError)

            // 4. 工作区换绑（bindingId 变化）自动清空已记忆前缀
            environment.value = PermissionEnvironment(workspaceId = "w2", bindingId = "bind-2")
            val afterRebind = async {
                controller.execute(namedCall(shellDef, mapOf("command" to "./gradlew check"))) { ToolResultContent("ok") }
            }
            val rebindCard = controller.pending("a").first { it.isNotEmpty() }.single()
            controller.resolve("a", rebindCard.id, allow = true, rememberPattern = "./gradlew:*")
            assertFalse(afterRebind.await().isError)

            // 5. 切回 PLAN 再回 GUARDED 同样清空已记忆前缀
            controller.requestChange("a", SessionPermission.PLAN)
            controller.requestChange("a", SessionPermission.GUARDED)
            val afterDowngradeCall = async {
                controller.execute(namedCall(shellDef, mapOf("command" to "./gradlew check"))) { ToolResultContent("ok") }
            }
            val downgradeCard = controller.pending("a").first { it.isNotEmpty() }.single()
            controller.resolve("a", downgradeCard.id, allow = false)
            assertTrue(afterDowngradeCall.await().isError)
        }
    }

    private fun namedCall(def: ToolDefinition, args: Map<String, String>): ToolCallContext {
        val json = JsonObject(args.mapValues { JsonPrimitive(it.value) })
        val tool = object : Tool {
            override val definition = def
            override suspend fun invoke(arguments: JsonObject, call: ToolCallContext) = error("stub")
        }
        return ToolCallContext(tool, def.name, json, "a", runSource = RunSource.USER, context = com.mine.mio.core.model.RunContext.user("a"))
    }

    private fun fixture(block: suspend Fixture.() -> Unit) = runBlocking {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        try {
            withTimeout(5_000) { Fixture(this, scope).block() }
        } finally {
            scope.cancel()
        }
    }

    private class Fixture(calls: CoroutineScope, private val worker: CoroutineScope) : CoroutineScope by calls {
        val environment = MutableStateFlow(PermissionEnvironment())
        private val records = MutableStateFlow(SessionPermissionRecords())
        private val store = object : SessionPermissionStore {
            override val records = this@Fixture.records
            override suspend fun setPlanned(sessionId: String, planned: Boolean) {
                this@Fixture.records.value = this@Fixture.records.value.let {
                    it.copy(
                        planned = if (planned) it.planned + sessionId else it.planned - sessionId,
                        fullGrants = it.fullGrants - sessionId,
                    )
                }
            }
            override suspend fun setFull(sessionId: String, grantId: String) {
                this@Fixture.records.value = this@Fixture.records.value.let {
                    it.copy(planned = it.planned - sessionId, fullGrants = it.fullGrants + (sessionId to grantId))
                }
            }
            override suspend fun retainSessions(sessionIds: Set<String>) {
                this@Fixture.records.value = this@Fixture.records.value.let {
                    it.copy(
                        planned = it.planned.intersect(sessionIds),
                        fullGrants = it.fullGrants.filterKeys { id -> id in sessionIds },
                    )
                }
            }
        }
        private val sessions = FakeSessionRepository().apply {
            add(ChatSession("a", "A"))
            add(ChatSession("b", "B"))
            add(ChatSession("child", "Child", parentSessionId = "a", sessionType = com.mine.mio.core.model.SessionType.SUBAGENT))
        }
        private val envSource = object : PermissionEnvironmentSource {
            override fun observe(sessionId: String) = environment
            override suspend fun get(sessionId: String) = environment.value
        }
        val controller = newController()

        fun newController() = SessionPermissionController(store, envSource, sessions, worker)

        suspend fun grant(sessionId: String) {
            controller.requestChange(sessionId, SessionPermission.FULL)
            controller.confirmChange(sessionId, requireNotNull(controller.observe(sessionId).first().challengeId))
        }
    }

    private fun call(access: ToolAccess, source: RunSource = RunSource.USER): ToolCallContext {
        val arguments = JsonObject(emptyMap())
        val tool = object : Tool {
            override val definition = definition(access)
            override suspend fun invoke(arguments: JsonObject, call: ToolCallContext) = error("stub")
        }
        return ToolCallContext(tool, tool.definition.name, arguments, "a", runSource = source, context = if (source == RunSource.USER) com.mine.mio.core.model.RunContext.user("a") else com.mine.mio.core.model.RunContext())
    }

    private fun definition(
        access: ToolAccess,
        approval: ToolApprovalPolicy = ToolApprovalPolicy.ALLOW,
        source: ToolSource = ToolSource.LOCAL,
    ) = ToolDefinition("test_tool", "", JsonObject(emptyMap()), source, approval = approval, access = access)
}
