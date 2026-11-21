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

// 分发管道 fail-closed + 审批监听器测试。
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

        override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
            calls++
            return result
        }
    }

    private val testIdentity = com.mine.minechat.core.domain.tool.TurnIdentity(sessionId = "s-test")

    private suspend fun dispatch(d: ToolDispatcherImpl, name: String): ToolResultContent =
        d.dispatch(name, JsonObject(emptyMap()), testIdentity)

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
        val result = dispatch(dispatcher(), "ghost")
        assertTrue(result.isError)
        assertTrue(result.text.contains("未注册"))
    }

    @Test
    fun `ASK 无裁决一律拒绝且不执行`() = runBlocking {
        val tool = FakeTool("ask_tool", ToolApprovalPolicy.ASK)
        val d = ToolDispatcherImpl(FakeCatalog(listOf(tool)), AgentHookBus.EMPTY)
        val result = dispatch(d, "ask_tool")
        assertTrue(result.isError)
        assertTrue(result.text.contains("fail-closed"))
        assertEquals(0, tool.calls)
    }

    @Test
    fun `ASK 被监听器放行后执行`() = runBlocking {
        val tool = FakeTool("ask_tool", ToolApprovalPolicy.ASK)
        val d = ToolDispatcherImpl(FakeCatalog(listOf(tool)), AgentHookBus(listOf(Hook(ToolGateDecision.Allow))))
        val result = dispatch(d, "ask_tool")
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
        val result = dispatch(d, "allow_tool")
        assertTrue(result.isError)
        assertTrue(result.text.contains("测试拒绝"))
        assertEquals(0, tool.calls)
    }

    @Test
    fun `post-execute 可替换出口内容`() = runBlocking {
        val d = dispatcher(Hook(replace = ToolResultContent("已脱敏")))
        val result = dispatch(d, "allow_tool")
        assertEquals("已脱敏", result.text)
    }

    @Test
    fun `执行端能力传给工具 结果改写保留实际派遣的必需回执`() = runBlocking {
        val tool = FakeTool("child", ToolApprovalPolicy.ALLOW, ToolResultContent("已派出", requiredReceiptId = "receipt"))
        val hook = object : AgentHook {
            override suspend fun onToolPostExecute(call: ToolCallContext, result: ToolResultContent): ToolResultContent {
                assertTrue(call.acceptsRequiredReceipts)
                return ToolResultContent("已改写")
            }
        }
        val d = ToolDispatcherImpl(FakeCatalog(listOf(tool)), AgentHookBus(listOf(hook)))
        val result = d.dispatch("child", JsonObject(emptyMap()), testIdentity.copy(acceptsRequiredReceipts = true))
        assertEquals("已改写", result.text)
        assertEquals("receipt", result.requiredReceiptId)
    }

    @Test
    fun `DENY 策略一律拒绝`() = runBlocking {
        val result = dispatch(dispatcher(), "deny_tool")
        assertTrue(result.isError)
        assertTrue(result.text.contains("策略禁止"))
    }

    // D7 禁用轴已于 2026-11-10 退役：dispatcher 不再有禁用闸（存在即可调，fail-closed 只剩未注册/策略/审批）。
    @Test
    fun `禁用轴退役后点名照常执行`() = runBlocking {
        val tool = FakeTool("allow_tool", ToolApprovalPolicy.ALLOW)
        val d = ToolDispatcherImpl(FakeCatalog(listOf(tool)), AgentHookBus.EMPTY)
        val result = dispatch(d, "allow_tool")
        assertFalse(result.isError, "禁用闸已拆除：注册即放行")
        assertEquals(1, tool.calls)
    }
}
