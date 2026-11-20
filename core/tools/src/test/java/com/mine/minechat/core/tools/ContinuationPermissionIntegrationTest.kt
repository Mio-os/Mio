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
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ContinuationPermissionIntegrationTest {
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
