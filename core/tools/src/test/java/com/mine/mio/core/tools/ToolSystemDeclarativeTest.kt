package com.mine.mio.core.tools

import com.mine.mio.core.domain.harness.HarnessContext
import com.mine.mio.core.domain.harness.HarnessEvents
import com.mine.mio.core.domain.lifecycle.HookScope
import com.mine.mio.core.domain.repository.McpServerRepository
import com.mine.mio.core.domain.tool.McpToolRegistry
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.domain.tool.ToolExecutor
import com.mine.mio.core.domain.tool.TurnIdentity
import com.mine.mio.core.domain.tool.modelVisibleTool
import com.mine.mio.core.model.RunContext
import com.mine.mio.core.model.RunSource
import com.mine.mio.core.model.SessionPermission
import com.mine.mio.core.model.ToolAccess
import com.mine.mio.core.model.ToolApprovalPolicy
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.ToolSource
import java.lang.reflect.Proxy
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ToolSystemDeclarativeTest {

    private val emptyMcpRegistry: McpToolRegistry = Proxy.newProxyInstance(
        McpToolRegistry::class.java.classLoader,
        arrayOf(McpToolRegistry::class.java),
    ) { _, method, _ ->
        when (method.name) {
            "cachedTools" -> emptyList<Tool>()
            else -> null
        }
    } as McpToolRegistry

    private val emptyMcpServers: McpServerRepository = Proxy.newProxyInstance(
        McpServerRepository::class.java.classLoader,
        arrayOf(McpServerRepository::class.java),
    ) { _, method, _ ->
        when (method.name) {
            "getServers" -> flowOf(emptyList<Any>())
            else -> null
        }
    } as McpServerRepository

    @Test
    fun `ToolDefinition 元数据 hiddenFromModelCatalog 与 RunCapabilities 驱动模型可见性`() {
        val hidden = ToolDefinition("internal_x", "", JsonObject(emptyMap()), ToolSource.LOCAL, hiddenFromModelCatalog = true)
        val normal = ToolDefinition("normal_x", "", JsonObject(emptyMap()), ToolSource.LOCAL)
        val user = TurnIdentity("s1", runSource = RunSource.USER, context = RunContext.user("s1"))

        assertFalse(modelVisibleTool(hidden, user))
        assertTrue(modelVisibleTool(normal, user))
    }

    @Test
    fun `ToolPolicyRegistry 支持声明式热插拔动态准入求值器与跨会话目标解析`() {
        val registry = ToolPolicyRegistry.withBuiltins()
        val sqlDef = ToolDefinition(
            name = "custom_sql",
            description = "",
            inputSchema = JsonObject(emptyMap()),
            source = ToolSource.LOCAL,
            access = ToolAccess.CHANGE,
        )
        assertFalse(SessionToolPolicy.canOffer(SessionPermission.PLAN, sqlDef, canAsk = false, registry = registry))

        val reg = registry.register(object : ToolPolicyEvaluator {
            override val id = "plugin.policy.custom_sql"
            override val allowInPlanOffer = true
            override fun matches(tool: ToolDefinition) = tool.name == "custom_sql"
            override fun evaluate(
                mode: SessionPermission,
                tool: ToolDefinition,
                arguments: JsonObject,
                rememberedPrefixes: Set<String>,
            ): PolicyEvaluation {
                val sql = (arguments["sql"] as? JsonPrimitive)?.contentOrNull.orEmpty().trim()
                return if (sql.startsWith("SELECT", ignoreCase = true)) PolicyEvaluation(ToolAdmission.ALLOW)
                else PolicyEvaluation(ToolAdmission.DENY)
            }
            override fun targetSessionId(call: ToolCallContext): String? =
                (call.arguments["target_sid"] as? JsonPrimitive)?.contentOrNull?.takeIf { it != call.sessionId }
        })

        assertTrue(SessionToolPolicy.canOffer(SessionPermission.PLAN, sqlDef, canAsk = false, registry = registry))
        assertEquals(
            ToolAdmission.ALLOW,
            SessionToolPolicy.evaluate(SessionPermission.PLAN, sqlDef, buildJsonObject { put("sql", "SELECT 1") }, registry = registry).admission,
        )
        assertEquals(
            ToolAdmission.DENY,
            SessionToolPolicy.evaluate(SessionPermission.PLAN, sqlDef, buildJsonObject { put("sql", "DROP TABLE t") }, registry = registry).admission,
        )
        val dummyTool = object : Tool {
            override val definition = sqlDef
            override suspend fun invoke(arguments: JsonObject, call: ToolCallContext) = ToolResultContent("ok")
        }
        val call = ToolCallContext(dummyTool, "custom_sql", buildJsonObject { put("target_sid", "s-other") }, "s-self")
        assertEquals("s-other", targetSession(call, registry))

        reg.dispose()
        assertFalse(SessionToolPolicy.canOffer(SessionPermission.PLAN, sqlDef, canAsk = false, registry = registry))
        assertNull(targetSession(call, registry))
    }

    @Test
    fun `HarnessContext 动态注册工具热进入 ToolCatalog 并随 dispose 卸载，且支持条件激活 isAvailableFor`() = runBlocking {
        val root = HarnessContext.root()
        val catalog = ToolCatalogImpl(
            localTools = emptyList(),
            registry = emptyMcpRegistry,
            mcpServerRepo = emptyMcpServers,
            dynamicTools = root.dynamicTools,
        )
        val conditionalTool = object : Tool {
            override val definition = ToolDefinition(
                name = "dyn_echo",
                description = "dynamic",
                inputSchema = JsonObject(emptyMap()),
                source = ToolSource.LOCAL,
                group = "dyn",
                approval = ToolApprovalPolicy.ALLOW,
                access = ToolAccess.READ,
            )
            override suspend fun isAvailableFor(identity: TurnIdentity): Boolean = identity.sessionId == "s-allowed"
            override suspend fun invoke(arguments: JsonObject, call: ToolCallContext) =
                ToolResultContent("echo:${arguments["msg"]}")
        }

        val child = root.fork(id = "plugin:dyn")
        child.registerTool(conditionalTool)
        assertNotNull(catalog.findByName("dyn_echo"))

        val dispatcher = ToolDispatcherImpl(catalog = catalog, harnessEvents = root.events)
        val denied = dispatcher.dispatch("dyn_echo", buildJsonObject { put("msg", "hi") }, TurnIdentity("s-denied"))
        assertTrue(denied.isError && denied.text.contains("不可用"))

        val allowed = dispatcher.dispatch("dyn_echo", buildJsonObject { put("msg", "hi") }, TurnIdentity("s-allowed"))
        assertFalse(allowed.isError)
        assertTrue(allowed.text.contains("hi"))

        child.dispose()
        assertNull(catalog.findByName("dyn_echo"))
    }

    @Test
    fun `ToolDispatcherImpl 经 tools_execute waterfall 包裹执行并支持自定义 ToolExecutor`() = runBlocking {
        val root = HarnessContext.root()
        val baseTool = object : Tool {
            override val definition = ToolDefinition(
                name = "calc",
                description = "",
                inputSchema = JsonObject(emptyMap()),
                source = ToolSource.LOCAL,
                approval = ToolApprovalPolicy.ALLOW,
                access = ToolAccess.READ,
            )
            override suspend fun invoke(arguments: JsonObject, call: ToolCallContext) =
                ToolResultContent("raw:${arguments["x"]}")
        }
        root.registerTool(baseTool)
        val catalog = ToolCatalogImpl(emptyList(), emptyMcpRegistry, emptyMcpServers, dynamicTools = root.dynamicTools)

        // 全局中间件改写输出；session 作用域中间件支持短路
        root.waterfall(HarnessEvents.TOOL_EXECUTE, priority = 10) { inv, next ->
            val out = next(inv)
            out.copy(text = "wrapped(${out.text})")
        }
        val sessionCtx = root.fork(HookScope.Session("s-short"))
        sessionCtx.waterfall(HarnessEvents.TOOL_EXECUTE, priority = 20) { _, _ ->
            ToolResultContent("short-circuited")
        }

        val customExecutor = ToolExecutor { ctx ->
            ToolResultContent("exec:${ctx.name}:${(ctx.arguments["x"] as? JsonPrimitive)?.contentOrNull}")
        }
        val dispatcher = ToolDispatcherImpl(
            catalog = catalog,
            harnessEvents = root.events,
            executor = customExecutor,
        )

        val normal = dispatcher.dispatch("calc", buildJsonObject { put("x", "7") }, TurnIdentity("s-normal"))
        assertEquals("wrapped(exec:calc:7)", normal.text)

        val shorted = dispatcher.dispatch("calc", buildJsonObject { put("x", "7") }, TurnIdentity("s-short"))
        assertEquals("wrapped(short-circuited)", shorted.text)
    }

    @Test
    fun `SessionPermissionController 消费注入的 ToolPolicyRegistry 动态求值器`() = runBlocking {
        val registry = ToolPolicyRegistry.withBuiltins()
        val store = object : com.mine.mio.core.domain.tool.SessionPermissionStore {
            override val records = kotlinx.coroutines.flow.MutableStateFlow(
                com.mine.mio.core.model.SessionPermissionRecords(planned = setOf("s1")),
            )
            override suspend fun setPlanned(sessionId: String, planned: Boolean) {}
            override suspend fun setFull(sessionId: String, grantId: String) {}
            override suspend fun retainSessions(sessionIds: Set<String>) {}
        }
        val envSource = object : com.mine.mio.core.domain.tool.PermissionEnvironmentSource {
            override fun observe(sessionId: String) = kotlinx.coroutines.flow.flowOf(com.mine.mio.core.domain.tool.PermissionEnvironment())
            override suspend fun get(sessionId: String) = com.mine.mio.core.domain.tool.PermissionEnvironment()
        }
        val sessions = Proxy.newProxyInstance(
            com.mine.mio.core.domain.repository.SessionRepository::class.java.classLoader,
            arrayOf(com.mine.mio.core.domain.repository.SessionRepository::class.java),
        ) { _, method, args ->
            when (method.name) {
                "observeMainSessions" -> kotlinx.coroutines.flow.emptyFlow<List<com.mine.mio.core.model.ChatSession>>()
                "getById" -> (args?.firstOrNull() as? String)?.takeIf { it == "s1" }
                    ?.let { com.mine.mio.core.model.ChatSession(it, "S1", "a1") }
                else -> null
            }
        } as com.mine.mio.core.domain.repository.SessionRepository

        val controller = SessionPermissionController(
            store = store,
            environments = envSource,
            sessions = sessions,
            policyRegistry = registry,
        )
        val sqlDef = ToolDefinition(
            name = "plugin_sql",
            description = "",
            inputSchema = JsonObject(emptyMap()),
            source = ToolSource.LOCAL,
            access = ToolAccess.CHANGE,
        )
        val sqlTool = object : Tool {
            override val definition = sqlDef
            override suspend fun invoke(arguments: JsonObject, call: ToolCallContext) = ToolResultContent("rows")
        }
        val identity = TurnIdentity("s1", runSource = RunSource.USER, context = RunContext.user("s1"))

        assertTrue(controller.filterOffers(identity, listOf(sqlDef)).isEmpty())

        val reg = registry.register(object : ToolPolicyEvaluator {
            override val id = "plugin.policy.sql"
            override val allowInPlanOffer = true
            override fun matches(tool: ToolDefinition) = tool.name == "plugin_sql"
            override fun evaluate(
                mode: SessionPermission,
                tool: ToolDefinition,
                arguments: JsonObject,
                rememberedPrefixes: Set<String>,
            ): PolicyEvaluation {
                val sql = (arguments["sql"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                return if (sql.startsWith("SELECT")) PolicyEvaluation(ToolAdmission.ALLOW)
                else PolicyEvaluation(ToolAdmission.DENY)
            }
        })

        assertEquals(listOf(sqlDef), controller.filterOffers(identity, listOf(sqlDef)))
        val allowed = controller.execute(
            ToolCallContext(sqlTool, "plugin_sql", buildJsonObject { put("sql", "SELECT 1") }, "s1", context = RunContext.user("s1")),
        ) { ToolResultContent("ok") }
        assertFalse(allowed.isError)
        assertEquals("ok", allowed.text)

        val denied = controller.execute(
            ToolCallContext(sqlTool, "plugin_sql", buildJsonObject { put("sql", "DELETE FROM t") }, "s1", context = RunContext.user("s1")),
        ) { ToolResultContent("should-not-run") }
        assertTrue(denied.isError)

        reg.dispose()
        assertTrue(controller.filterOffers(identity, listOf(sqlDef)).isEmpty())
    }
}
