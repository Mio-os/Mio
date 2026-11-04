package com.mine.minechat.core.tools

import com.mine.minechat.core.domain.tool.AgentHook
import com.mine.minechat.core.domain.tool.AgentHookBus
import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.domain.tool.ToolCallContext
import com.mine.minechat.core.domain.tool.ToolCatalog
import com.mine.minechat.core.domain.tool.ToolGateDecision
import com.mine.minechat.core.model.ToolApprovalPolicy
import com.mine.minechat.core.model.ToolDefinition
import com.mine.minechat.core.model.ToolResultContent
import com.mine.minechat.core.model.ToolSource
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** P3·T3.2：分发管道 fail-closed + 审批监听器。 */
class ToolDispatcherPolicyTest {

    private class FakeTool(
        name: String,
        private val approval: ToolApprovalPolicy,
        private val result: ToolResultContent = ToolResultContent("ok"),
        group: String = "default",
    ) : Tool {
        var calls = 0
        override val definition = ToolDefinition(
            name = name,
            description = "",
            inputSchema = JsonObject(emptyMap()),
            source = ToolSource.LOCAL,
            group = group,
            approval = approval,
        )

        override suspend fun invoke(arguments: JsonObject): ToolResultContent {
            calls++
            return result
        }
    }

    private class FakeCatalog(private val tools: List<Tool>) : ToolCatalog {
        override fun all(): List<Tool> = tools
        override fun findByName(name: String): Tool? = tools.firstOrNull { it.definition.name == name }
        override suspend fun refreshMCP(serverIds: List<String>) = Unit
    }

    private class Hook(
        private val decision: ToolGateDecision? = null,
        private val replace: ToolResultContent? = null,
    ) : AgentHook {
        override suspend fun onToolPreExecute(call: ToolCallContext): ToolGateDecision? = decision
        override suspend fun onToolPostExecute(call: ToolCallContext, result: ToolResultContent): ToolResultContent? = replace
    }

    private fun dispatcher(vararg hooks: AgentHook): ToolDispatcherImpl {
        val tools = listOf(
            FakeTool("allow_tool", ToolApprovalPolicy.ALLOW),
            FakeTool("ask_tool", ToolApprovalPolicy.ASK),
            FakeTool("deny_tool", ToolApprovalPolicy.DENY),
        )
        return ToolDispatcherImpl(FakeCatalog(tools), AgentHookBus(hooks.toList()))
    }

    @Test
    fun `未注册工具 fail-closed 拒绝`() = runBlocking {
        val result = dispatcher().dispatch("ghost", JsonObject(emptyMap()))
        assertTrue(result.isError)
        assertTrue(result.text.contains("未注册"))
    }

    @Test
    fun `ASK 无裁决一律拒绝且不执行`() = runBlocking {
        val tool = FakeTool("ask_tool", ToolApprovalPolicy.ASK)
        val d = ToolDispatcherImpl(FakeCatalog(listOf(tool)), AgentHookBus.EMPTY)
        val result = d.dispatch("ask_tool", JsonObject(emptyMap()))
        assertTrue(result.isError)
        assertTrue(result.text.contains("fail-closed"))
        assertEquals(0, tool.calls)
    }

    @Test
    fun `ASK 被监听器放行后执行`() = runBlocking {
        val tool = FakeTool("ask_tool", ToolApprovalPolicy.ASK)
        val d = ToolDispatcherImpl(FakeCatalog(listOf(tool)), AgentHookBus(listOf(Hook(ToolGateDecision.Allow))))
        val result = d.dispatch("ask_tool", JsonObject(emptyMap()))
        assertFalse(result.isError)
        assertEquals("ok", result.text)
        assertEquals(1, tool.calls)
    }

    @Test
    fun `监听器拒绝则不执行`() = runBlocking {
        val tool = FakeTool("allow_tool", ToolApprovalPolicy.ALLOW)
        val d = ToolDispatcherImpl(
            FakeCatalog(listOf(tool)),
            AgentHookBus(listOf(Hook(ToolGateDecision.Deny("测试拒绝")))),
        )
        val result = d.dispatch("allow_tool", JsonObject(emptyMap()))
        assertTrue(result.isError)
        assertTrue(result.text.contains("测试拒绝"))
        assertEquals(0, tool.calls)
    }

    @Test
    fun `post-execute 可替换出口内容`() = runBlocking {
        val d = dispatcher(Hook(replace = ToolResultContent("已脱敏")))
        val result = d.dispatch("allow_tool", JsonObject(emptyMap()))
        assertEquals("已脱敏", result.text)
    }

    @Test
    fun `DENY 策略一律拒绝`() = runBlocking {
        val result = dispatcher().dispatch("deny_tool", JsonObject(emptyMap()))
        assertTrue(result.isError)
        assertTrue(result.text.contains("策略禁止"))
    }

    // ---- #67 准入闸：本地组入池判定（null = 缺省全组放行；MCP 不查——靠 invalidate 清缓存兜底） ----

    private class FakeToolAccess(
        var pooled: Set<String>? = null,
    ) : com.mine.minechat.core.domain.repository.ToolSettingsRepository {
        override val hanimeCookie = kotlinx.coroutines.flow.MutableStateFlow("")
        override suspend fun setHanimeCookie(cookie: String) = Unit
        override val mcpLongTaskServerIds = kotlinx.coroutines.flow.MutableStateFlow<Set<String>>(emptySet())
        override suspend fun setMcpLongTask(serverId: String, enabled: Boolean) = Unit
        override val pooledLocalGroups = kotlinx.coroutines.flow.MutableStateFlow<Set<String>?>(pooled)
        override suspend fun setPooledLocalGroups(groups: Set<String>) { pooled = groups }
        override val residentToolNames = kotlinx.coroutines.flow.MutableStateFlow<Set<String>?>(null)
        override suspend fun setResidentToolNames(names: Set<String>) = Unit
    }

    @Test
    fun `本地组未入池拒绝执行`() = runBlocking {
        val tool = FakeTool("memory_write", ToolApprovalPolicy.ALLOW, group = "memory")
        val access = FakeToolAccess(pooled = emptySet()) // 显式全关
        val d = ToolDispatcherImpl(FakeCatalog(listOf(tool)), AgentHookBus.EMPTY, access)
        val result = d.dispatch("memory_write", JsonObject(emptyMap()))
        assertTrue(result.isError)
        assertTrue(result.text.contains("未入池"))
        assertEquals(0, tool.calls)
    }

    @Test
    fun `入池集合含其组则放行`() = runBlocking {
        val tool = FakeTool("memory_write", ToolApprovalPolicy.ALLOW, group = "memory")
        val access = FakeToolAccess(pooled = setOf("memory"))
        val d = ToolDispatcherImpl(FakeCatalog(listOf(tool)), AgentHookBus.EMPTY, access)
        val result = d.dispatch("memory_write", JsonObject(emptyMap()))
        assertFalse(result.isError)
        assertEquals(1, tool.calls)
    }

    @Test
    fun `缺省null集合全组放行且无闸时不设访问口也放行`() = runBlocking {
        val tool = FakeTool("memory_write", ToolApprovalPolicy.ALLOW, group = "memory")
        // null = 用户从未动开关 = 全组入池
        val access = FakeToolAccess(pooled = null)
        val withGate = ToolDispatcherImpl(FakeCatalog(listOf(tool)), AgentHookBus.EMPTY, access)
        assertFalse(withGate.dispatch("memory_write", JsonObject(emptyMap())).isError)
        // 旧装配（toolAccess 缺省 null）= 闸不启用
        val legacy = ToolDispatcherImpl(FakeCatalog(listOf(tool)), AgentHookBus.EMPTY)
        assertFalse(legacy.dispatch("memory_write", JsonObject(emptyMap())).isError)
        assertEquals(2, tool.calls)
    }
}
