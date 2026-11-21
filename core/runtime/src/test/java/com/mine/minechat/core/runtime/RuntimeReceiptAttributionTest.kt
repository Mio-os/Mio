package com.mine.minechat.core.runtime

import com.mine.minechat.core.domain.session.NewChat
import com.mine.minechat.core.domain.session.SendChat
import com.mine.minechat.core.domain.session.SendChatResult
import com.mine.minechat.core.domain.tool.AgentEvent
import com.mine.minechat.core.kernel.RunState
import com.mine.minechat.core.model.ChatRole
import com.mine.minechat.core.model.ChatStreamEvent
import com.mine.minechat.core.model.MessageSource
import com.mine.minechat.core.model.ReceiptPlacement
import com.mine.minechat.core.model.RunContext
import com.mine.minechat.core.model.RunSource
import com.mine.minechat.core.model.ToolCall
import com.mine.minechat.core.model.ToolResultContent
import com.mine.minechat.core.runtime.AgentRuntimeFactoryTest.Companion.answers
import com.mine.minechat.core.runtime.AgentRuntimeFactoryTest.Companion.parts
import com.mine.minechat.core.runtime.AgentRuntimeFactoryTest.Fixture
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RuntimeReceiptAttributionTest {
    private val report = "子代理测试报告"

    @Test
    fun `第21次请求期间回执到达 工具结果后同一主run留下21加2段`() = runTest {
        // 取自真机记录的第 20–23 步；前 19 批只复现已经发生的请求数。
        val names = List(19) { "read_file" } + listOf("agent_run", "agent_list", "todo_write")
        val scripts = names.mapIndexed { index, name -> toolStep(index + 1, name) } + answers("完成")
        val events = mutableListOf<String>()
        val activeRunIds = mutableListOf<String?>()
        lateinit var parentContext: RunContext
        val f = Fixture(backgroundScope, scripts, dispatchTool = { name, identity ->
            events += "tool:$name"
            if (name == "agent_run") parentContext = identity.context
            ToolResultContent("$name 完成")
        })
        f.stream.onRequest = { step ->
            events += "request:$step"
            if (step >= 21) activeRunIds += f.runtime.kernel.observe("s").value.activeRunId?.value
            if (step == 21) {
                f.postReceipt(parentContext)
                events += "receipt"
            }
        }
        val parentId = f.startParent()
        runCurrent()

        val run = f.runtime.kernel.runs().single()
        assertEquals(listOf("request:20", "tool:agent_run", "request:21", "receipt", "tool:agent_list",
            "request:22", "tool:todo_write", "request:23"), events.takeLast(8))
        assertEquals(parentId, run.runId.value)
        assertEquals(List(3) { parentId }, activeRunIds)
        assertEquals(RunState.COMPLETED, run.state)
        assertEquals(RunSource.USER, run.source)
        assertEquals(23, run.step)
        val requests = f.stream.requests.map { it.messages }
        assertEquals(23, requests.size)
        assertFalse(requests.take(21).flatten().any { report in it.texts })
        assertEquals("call-21", requests[21].takeLast(2).first().toolCallId)
        assertEquals(listOf(report), requests[21].last().texts)
        assertEquals(listOf(1, 1), requests.takeLast(2).map { messages -> messages.count { report in it.texts } })
        assertEquals("call-22", requests[22].last().toolCallId)

        val rows = f.queries.timeline("s")
        assertEquals(listOf(ChatRole.User, ChatRole.Assistant, ChatRole.User, ChatRole.Assistant), rows.map { it.role })
        val (user, first, receipt, last) = rows
        assertEquals(listOf(21, 2), listOf(first.stats?.requestCount, last.stats?.requestCount))
        assertEquals(MessageSource.SUBAGENT, receipt.source)
        assertEquals(parts(report), receipt.parts)
        assertEquals(listOf(null, null, ReceiptPlacement.SAME_RUN, null), rows.map { it.receiptPlacement })
        assertEquals(listOf(null, user.id, first.id, receipt.id), rows.map { it.parentId })
        assertEquals(last.id, run.resultMessageId)
    }

    @Test
    fun `主run收口后才到达的回执归入一个新的run`() = runTest {
        lateinit var parentContext: RunContext
        val scripts = listOf(toolStep(1, "agent_run")) + answers("父任务已完成", "收到报告")
        val f = Fixture(backgroundScope, scripts, dispatchTool = { _, identity ->
            parentContext = identity.context
            ToolResultContent("已派出子代理")
        })
        val activeRunIds = mutableListOf<String?>()
        f.stream.onRequest = { activeRunIds += f.runtime.kernel.observe("s").value.activeRunId?.value }
        val parentId = f.startParent()
        runCurrent()
        val parent = f.runtime.kernel.runs().single()
        assertEquals(parentId, parent.runId.value)
        assertEquals(RunState.COMPLETED, parent.state)
        assertNull(f.runtime.kernel.observe("s").value.activeRunId)

        f.postReceipt(parentContext)
        runCurrent()

        val runs = f.runtime.kernel.runs()
        assertEquals(2, runs.size)
        assertEquals(parent, runs.single { it.source == RunSource.USER })
        val next = runs.single { it.source == RunSource.SUBAGENT }
        assertNotEquals(parent.runId, next.runId)
        assertEquals(listOf(parentId, parentId, next.runId.value), activeRunIds)
        assertEquals(RunState.COMPLETED, next.state)
        val requests = f.stream.requests.map { it.messages }
        assertEquals(3, requests.size)
        assertFalse(requests.take(2).flatten().any { report in it.texts })
        assertEquals(listOf(report), requests.last().last().texts)

        val rows = f.queries.timeline("s")
        assertEquals(listOf(ChatRole.User, ChatRole.Assistant, ChatRole.User, ChatRole.Assistant), rows.map { it.role })
        val (user, first, receipt, last) = rows
        assertEquals(listOf(2, 1), listOf(first.stats?.requestCount, last.stats?.requestCount))
        assertEquals(MessageSource.SUBAGENT, receipt.source)
        assertEquals(parts(report), receipt.parts)
        assertEquals(listOf(null, null, ReceiptPlacement.NEW_RUN, null), rows.map { it.receiptPlacement })
        assertEquals(listOf(null, user.id, first.id, receipt.id), rows.map { it.parentId })
        assertEquals(first.id, parent.resultMessageId)
        assertEquals(last.id, next.resultMessageId)
    }

    private suspend fun Fixture.startParent(): String {
        val result = send.send(SendChat("s", NewChat("a", "m"), parts("开始测试"), "parent-reply", null))
        return (result as SendChatResult.Accepted).runId
    }

    private fun Fixture.postReceipt(parent: RunContext) = runtime.kernel.postSubagentReceipt(
        AgentEvent("child", "s", AgentEvent.Kind.FINISHED, report, AgentEvent.Source.SUBAGENT,
            context = parent.continuation()), "child-execution",
    )

    private fun toolStep(step: Int, name: String) = listOf(
        ChatStreamEvent.ToolCalls(listOf(ToolCall("call-$step", name, JsonObject(emptyMap())))),
        ChatStreamEvent.Done(),
    )
}
