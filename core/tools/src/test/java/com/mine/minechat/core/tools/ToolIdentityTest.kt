package com.mine.minechat.core.tools

import com.mine.minechat.core.domain.tool.GoalAccess
import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.domain.tool.ToolCallContext
import com.mine.minechat.core.domain.tool.ToolCatalog
import com.mine.minechat.core.domain.tool.TurnIdentity
import com.mine.minechat.core.model.Goal
import com.mine.minechat.core.model.RunSource
import com.mine.minechat.core.model.ToolDefinition
import com.mine.minechat.core.model.ToolResultContent
import com.mine.minechat.core.model.ToolSource
import com.mine.minechat.core.tools.local.GoalSetTool
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// 身份即数据回归（#71 M1）：派发链把 TurnIdentity 快照进 ToolCallContext 随实参进工具，
// 工具体不读协程环境；无会话直调 = 空串哨兵，会话级工具给可读错误。
class ToolIdentityTest {

    private class CapturingTool : Tool {
        var captured: ToolCallContext? = null
        override val definition = ToolDefinition(
            name = "capture",
            description = "",
            inputSchema = JsonObject(emptyMap()),
            source = ToolSource.LOCAL,
        )

        override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
            captured = call
            return ToolResultContent("ok")
        }
    }

    private class FakeCatalog(private val tool: Tool) : ToolCatalog {
        override fun all(): List<Tool> = listOf(tool)
        override fun findByName(name: String): Tool? = tool.takeIf { it.definition.name == name }
        override suspend fun refreshMCP(serverIds: List<String>) = Unit
    }

    private class MapGoalAccess : GoalAccess {
        val goals = mutableMapOf<String, Goal>()
        override fun get(sessionId: String): Goal? = goals[sessionId]
        override fun set(sessionId: String, goal: Goal?) {
            if (goal == null) goals.remove(sessionId) else goals[sessionId] = goal
        }
    }

    private fun ctx(tool: Tool, sessionId: String) = ToolCallContext(
        tool = tool,
        name = tool.definition.name,
        arguments = JsonObject(emptyMap()),
        sessionId = sessionId,
    )

    @Test
    fun `dispatch 把身份快照进 ToolCallContext`() = runBlocking {
        val tool = CapturingTool()
        val identity = TurnIdentity(
            sessionId = "s1",
            replyId = "r1",
            runSource = RunSource.USER,
            rootSessionId = "s1",
            userMessageId = "user", replyParentId = "segment-parent", regenerateId = "old-version",
        )
        ToolDispatcherImpl(FakeCatalog(tool)).dispatch("capture", JsonObject(emptyMap()), identity, callId = "call-9")

        val captured = tool.captured
        assertNotNull(captured, "工具收到的调用身份非空")
        assertEquals("s1", captured!!.sessionId)
        assertEquals("r1", captured!!.replyId)
        assertEquals(RunSource.USER, captured!!.runSource)
        assertEquals("s1", captured!!.rootSessionId)
        assertEquals("call-9", captured!!.callId)
        assertEquals("segment-parent", captured.replyParentId)
        assertEquals("old-version", captured.regenerateId)
        assertEquals("user", captured.userMessageId)
    }

    @Test
    fun `无会话直调 = 空串哨兵照常进工具`() = runBlocking {
        val tool = CapturingTool()
        ToolDispatcherImpl(FakeCatalog(tool)).dispatch(
            "capture",
            JsonObject(emptyMap()),
            TurnIdentity(sessionId = ""),
        )
        assertEquals("", tool.captured!!.sessionId, "空串哨兵原样到达工具体，不由派发层拦截")
    }

    @Test
    fun `goal 工具对空串哨兵给可读错误`() = runBlocking {
        val access = MapGoalAccess()
        val tool = GoalSetTool(access)
        val result = tool.invoke(
            buildJsonObject { put("text", "完成迁移") },
            ctx(tool, sessionId = ""),
        )
        assertTrue(result.isError, "无会话直调必须可读拒绝")
        assertTrue("缺少会话上下文" in result.text)
        assertTrue(access.goals.isEmpty(), "拒绝路径不落 goal")
    }

    @Test
    fun `goal 工具按身份会话落库`() = runBlocking {
        val access = MapGoalAccess()
        val tool = GoalSetTool(access)
        val result = tool.invoke(
            buildJsonObject { put("text", "完成迁移") },
            ctx(tool, sessionId = "s9"),
        )
        assertTrue(!result.isError, result.text)
        assertNotNull(access.goals["s9"], "goal 落在身份声明的会话上")
        assertEquals("完成迁移", access.goals["s9"]!!.text)
    }
}
