package com.mine.minechat.core.domain.task.agent

import com.mine.minechat.core.domain.task.FakeStreamRepository
import com.mine.minechat.core.domain.task.TEST_WIRE_ID
import com.mine.minechat.core.domain.task.testProvider
import com.mine.minechat.core.domain.tool.*
import com.mine.minechat.core.model.*
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class TaskAgentContextTest {
    @Test
    fun `isolated task tools retain authority and runtime configuration`() = runBlocking {
        val context = RunContext.user("root").copy(overrideConfig = SessionConfig(workenvId = "task"))
        var seen: ToolCallContext? = null
        val tool = object : Tool {
            override val definition = ToolDefinition("probe", "", JsonObject(emptyMap()), ToolSource.LOCAL)
            override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
                seen = call
                return ToolResultContent("ok")
            }
        }
        val repo = FakeStreamRepository { _, n -> if (n == 1)
            listOf(ChatStreamEvent.ToolCalls(listOf(ToolCall("c", "probe", JsonObject(emptyMap())))), ChatStreamEvent.Done())
            else listOf(ChatStreamEvent.TextDelta("done"), ChatStreamEvent.Done()) }
        val spec = TaskAgentSpec(listOf(PromptMessage("user", listOf("task"))),
            ModelInfo("model", TEST_WIRE_ID, "model", testProvider().id), testProvider(),
            tools = listOf(tool), maxSteps = 2, toolIdentity = TurnIdentity("child", replyId = "reply", context = context))
        TaskAgentRunner(repo).run(spec)
        assertEquals(context, checkNotNull(seen).context)
        assertEquals("task", seen?.runtimeConfig?.workenvId)
        assertEquals("reply", seen?.replyId)
    }
}
