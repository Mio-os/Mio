package com.mine.mio.core.domain.tool

import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.ToolSource
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class DoomLoopGuardHookTest {

    private val dummyTool = object : Tool {
        override val definition = ToolDefinition(
            name = "search",
            description = "test",
            inputSchema = JsonObject(emptyMap()),
            source = ToolSource.LOCAL,
        )

        override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent =
            ToolResultContent("ok")
    }

    private fun call(
        name: String = "search",
        args: JsonObject,
        sessionId: String = "s1",
        runId: String = "r1",
    ) = ToolCallContext(
        tool = dummyTool,
        name = name,
        arguments = args,
        sessionId = sessionId,
        runId = runId,
    )

    @Test
    fun `规范化签名与键序无关且按 3-5-8 阶梯提醒并熔断`() = runBlocking {
        val guard = DoomLoopGuardHook()
        val argsA = buildJsonObject { put("a", 1); put("b", "x") }
        val argsB = buildJsonObject { put("b", "x"); put("a", 1) }

        assertNull(guard.onToolPreExecute(call(args = argsA))) // 1
        assertNull(guard.onToolPreExecute(call(args = argsB))) // 2

        val third = guard.onToolPreExecute(call(args = argsA)) // 3 -> 温和提醒
        assertTrue(third is ToolGateDecision.Modify)
        assertTrue((third as ToolGateDecision.Modify).additionalContexts.single().contains("连续 3 次"))

        assertNull(guard.onToolPreExecute(call(args = argsB))) // 4

        val fifth = guard.onToolPreExecute(call(args = argsA)) // 5 -> 点名强提醒
        assertTrue(fifth is ToolGateDecision.Modify)
        assertTrue((fifth as ToolGateDecision.Modify).additionalContexts.single().contains("重复调用警告"))

        assertNull(guard.onToolPreExecute(call(args = argsB))) // 6
        assertNull(guard.onToolPreExecute(call(args = argsA))) // 7

        val eighth = guard.onToolPreExecute(call(args = argsB)) // 8 -> 硬熔断
        assertTrue(eighth is ToolGateDecision.Deny)
        assertTrue((eighth as ToolGateDecision.Deny).reason.startsWith("DOOM_LOOP:"))
    }

    @Test
    fun `换参数或换工具立即重置连击且跨 runId 隔离`() = runBlocking {
        val guard = DoomLoopGuardHook()
        val a1 = buildJsonObject { put("q", JsonPrimitive("foo")) }
        val a2 = buildJsonObject { put("q", JsonPrimitive("bar")) }

        repeat(2) { assertNull(guard.onToolPreExecute(call(args = a1, runId = "run-1"))) }
        // 不同 runId 互不影响
        assertNull(guard.onToolPreExecute(call(args = a1, runId = "run-2")))
        // run-1 第 3 次命中软提醒
        assertTrue(guard.onToolPreExecute(call(args = a1, runId = "run-1")) is ToolGateDecision.Modify)
        // 换参数重置
        assertNull(guard.onToolPreExecute(call(args = a2, runId = "run-1")))
        assertNull(guard.onToolPreExecute(call(args = a1, runId = "run-1")))
        // 换工具重置
        assertNull(guard.onToolPreExecute(call(name = "other", args = a1, runId = "run-1")))
        assertEquals("{\"a\":1,\"b\":2}", DoomLoopGuardHook.canonicalJson(buildJsonObject { put("b", 2); put("a", 1) }))
    }
}
