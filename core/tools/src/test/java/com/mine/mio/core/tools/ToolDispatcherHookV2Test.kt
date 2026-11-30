package com.mine.mio.core.tools

import com.mine.mio.core.domain.lifecycle.HookErrorPolicy
import com.mine.mio.core.domain.tool.AgentHook
import com.mine.mio.core.domain.tool.AgentHookBus
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.domain.tool.ToolCatalog
import com.mine.mio.core.domain.tool.ToolGateDecision
import com.mine.mio.core.domain.tool.TurnIdentity
import com.mine.mio.core.model.ToolApprovalPolicy
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.ToolSource
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ToolDispatcherHookV2Test {

    private class CaptureTool(
        name: String,
        private val fail: Boolean = false,
    ) : Tool {
        var lastArgs: JsonObject? = null
        override val definition = ToolDefinition(
            name = name,
            description = "",
            inputSchema = JsonObject(emptyMap()),
            source = ToolSource.LOCAL,
            approval = ToolApprovalPolicy.ALLOW,
        )

        override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
            lastArgs = arguments
            return if (fail) ToolResultContent("boom", isError = true) else ToolResultContent("ok:${arguments["q"]?.jsonPrimitive?.content}")
        }
    }

    private class Catalog(private val tools: List<Tool>) : ToolCatalog {
        override fun all(): List<Tool> = tools
        override fun findByName(name: String): Tool? = tools.firstOrNull { it.definition.name == name }
        override suspend fun refreshMCP(serverIds: List<String>) = Unit
    }

    @Test
    fun `toolMatcher 精准过滤且 Modify 可改写入参并附带无污染提醒`() = runBlocking {
        val search = CaptureTool("web_search")
        val other = CaptureTool("echo_tool")
        val hook = object : AgentHook {
            override val toolMatcher = "web_search|news_search"
            override suspend fun onToolPreExecute(call: ToolCallContext) = ToolGateDecision.Modify(
                updatedArguments = buildJsonObject { put("q", JsonPrimitive("rewritten")) },
                additionalContexts = listOf("已强制加上时效约束"),
            )
            override suspend fun onToolAdditionalContext(call: ToolCallContext, result: ToolResultContent) =
                listOf("请引用来源链接")
        }
        val dispatcher = ToolDispatcherImpl(Catalog(listOf(search, other)), AgentHookBus(listOf(hook)))

        val r1 = dispatcher.dispatch("web_search", buildJsonObject { put("q", JsonPrimitive("raw")) }, TurnIdentity("s1"))
        assertFalse(r1.isError)
        assertEquals("ok:rewritten", r1.text)
        assertEquals("rewritten", search.lastArgs?.get("q")?.jsonPrimitive?.content)
        assertEquals(listOf("已强制加上时效约束", "请引用来源链接"), r1.additionalContexts)

        val r2 = dispatcher.dispatch("echo_tool", buildJsonObject { put("q", JsonPrimitive("raw")) }, TurnIdentity("s1"))
        assertEquals("ok:raw", r2.text)
        assertTrue(r2.additionalContexts.isEmpty())
    }

    @Test
    fun `工具失败时触发 onToolPostFailure 而不触发 onToolAdditionalContext`() = runBlocking {
        val failing = CaptureTool("flaky_tool", fail = true)
        val hook = object : AgentHook {
            override suspend fun onToolAdditionalContext(call: ToolCallContext, result: ToolResultContent) =
                listOf("should-not-run")
            override suspend fun onToolPostFailure(call: ToolCallContext, result: ToolResultContent) =
                listOf("建议先检查路径再重试")
        }
        val dispatcher = ToolDispatcherImpl(Catalog(listOf(failing)), AgentHookBus(listOf(hook)))
        val result = dispatcher.dispatch("flaky_tool", JsonObject(emptyMap()), TurnIdentity("s1"))
        assertTrue(result.isError)
        assertEquals(listOf("建议先检查路径再重试"), result.additionalContexts)
    }

    @Test
    fun `onError 为 DENY 时前置钩子抛错按 fail-closed 拦截`() = runBlocking {
        val tool = CaptureTool("write_file")
        val strictHook = object : AgentHook {
            override val toolMatcher = "write_file"
            override val onError = HookErrorPolicy.DENY
            override suspend fun onToolPreExecute(call: ToolCallContext): ToolGateDecision {
                throw IllegalStateException("策略脚本损坏")
            }
        }
        val dispatcher = ToolDispatcherImpl(Catalog(listOf(tool)), AgentHookBus(listOf(strictHook)))
        val result = dispatcher.dispatch("write_file", JsonObject(emptyMap()), TurnIdentity("s1"))
        assertTrue(result.isError)
        assertTrue(result.text.contains("前置钩子异常触发拦截"))
        assertEquals(null, tool.lastArgs)
    }
}
