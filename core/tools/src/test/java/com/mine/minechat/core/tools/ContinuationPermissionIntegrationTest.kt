package com.mine.minechat.core.tools

import com.mine.minechat.core.agent.TurnExecutor
import com.mine.minechat.core.agent.TurnRequest
import com.mine.minechat.core.domain.tool.AgentEvent
import com.mine.minechat.core.model.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ContinuationPermissionIntegrationTest {
    @Test
    fun `主轮请求带清单保存说明 下一次请求收到冲突项与整表重提指引`() = runTest {
        val f = ContinuationRuntimeFixture(backgroundScope)
        fun submit(secondStatus: String) = Json.parseToJsonElement(
            """{"items":[{"text":"A","status":"IN_PROGRESS"},{"text":"B","status":"$secondStatus"}]}""",
        ).jsonObject
        f.stream.reply = { _, step ->
            when (step) {
                1 -> listOf(ChatStreamEvent.ToolCalls(listOf(ToolCall("conflict", "todo_write", submit("IN_PROGRESS")))))
                2 -> listOf(ChatStreamEvent.ToolCalls(listOf(ToolCall("retry", "todo_write", submit("PENDING")))))
                else -> listOf(ChatStreamEvent.TextDelta("done"))
            } + ChatStreamEvent.Done()
        }
        f.kernel.submit(TurnRequest.Send("s", listOf(ChatMessagePart.Text("维护清单")), context = RunContext.user("s")))
        runCurrent()

        val requests = f.stream.requests
        assertEquals(3, requests.size)
        val declaration = requests.first().tools.single { it.name == "todo_write" }.description
        for (fact in listOf("按会话保存", "重启", "未完成", "5 分钟", "立即清空")) {
            assertTrue(fact in declaration, declaration)
        }
        val feedback = requests[1].messages.single { it.toolCallId == "conflict" }.texts.joinToString()
        for (detail in listOf("第 1 项「A」、第 2 项「B」", "清单未更新", "提交完整清单")) {
            assertTrue(detail in feedback, feedback)
        }
        assertTrue(requests[2].messages.single { it.toolCallId == "retry" }.texts.any { "1 进行中" in it })
        assertEquals(listOf(TodoStatus.IN_PROGRESS, TodoStatus.PENDING), f.todos.list("s").value.map { it.status })
    }

    @Test
    fun `six receipts retain parent tools and execute todo in one followup run`() = runTest {
        val f = ContinuationRuntimeFixture(backgroundScope)
        f.permissions.attachApprovalHost("s").use {
            f.permissions.requestChange("s", SessionPermission.FULL)
            f.permissions.confirmChange("s", requireNotNull(f.permissions.observe("s").first().challengeId))
            f.stream.reply = { _, count -> when (count) {
                2 -> listOf(ChatStreamEvent.ToolCalls(listOf(ToolCall("todo", "todo_write", kotlinx.serialization.json.Json.parseToJsonElement("""{"items":[{"content":"checked","status":"COMPLETED"}]}""") as JsonObject))), ChatStreamEvent.Done())
                else -> listOf(ChatStreamEvent.TextDelta("done"), ChatStreamEvent.Done())
            } }
            val context = RunContext.user("s")
            val gate = CompletableDeferred<Unit>()
            val execute = checkNotNull(f.kernel.executor)
            f.kernel.executor = TurnExecutor { request, listener ->
                if (request.source == RunSource.USER) gate.await()
                execute.execute(request, listener)
            }
            f.kernel.submit(TurnRequest.Send("s", listOf(ChatMessagePart.Text("run")), context = context))
            runCurrent()
            (1..6).forEach { n -> f.kernel.postSubagentReceipt(AgentEvent("c$n", "s", AgentEvent.Kind.FINISHED,
                "result $n", AgentEvent.Source.SUBAGENT, context = context.continuation()), "execution$n") }
            gate.complete(Unit)
            runCurrent()
            assertEquals(2, f.kernel.runs().size)
            val reports = f.rows.filter { it.source == MessageSource.SUBAGENT }
            assertEquals(List(6) { ReceiptPlacement.NEW_RUN }, reports.map { it.receiptPlacement })
            assertEquals(listOf("result 1", "result 2", "result 3", "result 4", "result 5", "result 6"),
                f.stream.requests[1].messages.flatMap { it.texts }.filter { it.startsWith("result ") })
            assertTrue(f.stream.requests[1].tools.map { it.name }.containsAll(listOf("todo_write", "agent_run")))
            assertEquals(listOf("todo_write"), f.called)
            assertEquals(TodoStatus.COMPLETED, f.todos.list("s").value.single().status)
        }
    }
}
