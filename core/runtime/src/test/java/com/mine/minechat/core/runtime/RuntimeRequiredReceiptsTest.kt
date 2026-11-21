package com.mine.minechat.core.runtime

import com.mine.minechat.core.domain.session.NewChat
import com.mine.minechat.core.domain.session.SendChat
import com.mine.minechat.core.domain.session.SendChatResult
import com.mine.minechat.core.domain.session.SessionTurnResult
import com.mine.minechat.core.domain.session.SubagentSettlement
import com.mine.minechat.core.domain.tool.AgentEvent
import com.mine.minechat.core.kernel.RunId
import com.mine.minechat.core.kernel.RunState
import com.mine.minechat.core.model.ChatStreamEvent
import com.mine.minechat.core.model.PromptMessage
import com.mine.minechat.core.model.ReceiptPlacement
import com.mine.minechat.core.model.RunContext
import com.mine.minechat.core.model.ToolCall
import com.mine.minechat.core.model.ToolResultContent
import com.mine.minechat.core.runtime.AgentRuntimeFactoryTest.Companion.answers
import com.mine.minechat.core.runtime.AgentRuntimeFactoryTest.Companion.parts
import com.mine.minechat.core.runtime.AgentRuntimeFactoryTest.Fixture
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RuntimeRequiredReceiptsTest {
    @Test
    fun `three required executions must reach the model before completion while a background child stays outstanding`() = runTest {
        val first = Child("child-a", "first")
        val second = Child("child-b", "first")
        val third = Child("child-a", "second")
        val required = listOf(first, second, third)
        val success = first.event(SessionTurnResult.Status.COMPLETED, "分支 A 检查通过")
        val failure = second.event(SessionTurnResult.Status.FAILED, error = "连接超时")
        val stopped = third.event(SessionTurnResult.Status.ABORTED)
        val scripts = listOf(tools("agent_run", "agent_run", "agent_run", "agent_run"), tools("workenv_read_file")) +
            answers("已读两份，等待余下一份。", "汇总成功、失败和停止结果。")
        lateinit var fixture: Fixture
        lateinit var context: RunContext
        var dispatches = 0
        var independentWork = 0
        fixture = Fixture(backgroundScope, scripts, dispatchTool = { name, identity ->
            if (name == "agent_run") {
                context = identity.context
                val child = required.getOrNull(dispatches++)
                // 第一个子执行甚至可在父工具批返回前结算。
                if (child == first) fixture.deliver(first, success, context)
                ToolResultContent("已派出", requiredReceiptId = child?.receiptId)
            } else {
                check(name == "workenv_read_file")
                independentWork++
                ToolResultContent("已完成独立工作")
            }
        })
        val requestOwners = mutableListOf<RunId?>()
        fixture.stream.onRequest = { step ->
            requestOwners += fixture.runtime.kernel.observe("s").value.activeRunId
            if (step == 2) fixture.deliver(second, failure, context)
        }
        val parent = fixture.start("请等三个依赖结束后汇总")
        runCurrent()

        assertEquals(4, dispatches)
        assertEquals(1, independentWork)
        assertEquals(3, fixture.stream.calls)
        val reports = listOf(success.text, failure.text, stopped.text)
        fun visible(step: Int) = fixture.stream.requests[step - 1].messages.flatMap { it.texts }.filter { it in reports }
        assertEquals(listOf(success.text), visible(2))
        assertEquals(listOf(success.text, failure.text), visible(3))
        val waiting = fixture.runtime.kernel.runs().single()
        assertEquals(parent, waiting.runId)
        assertEquals(RunState.RUNNING, waiting.state)
        assertNull(waiting.resultMessageId)
        assertTrue(fixture.completedSessions.isEmpty())
        advanceTimeBy(60_000)
        runCurrent()
        assertEquals(3, fixture.stream.calls)

        fixture.deliver(third, stopped, context)
        runCurrent()
        assertEquals(reports, visible(4))
        assertEquals(List(4) { parent }, requestOwners)
        val done = fixture.runtime.kernel.runs().single()
        assertEquals(RunState.COMPLETED, done.state)
        assertEquals(listOf("s"), fixture.completedSessions)
        val rows = fixture.queries.timeline("s")
        assertEquals(parts("汇总成功、失败和停止结果。"), rows.single { it.id == done.resultMessageId }.parts)
        assertEquals(List(3) { ReceiptPlacement.SAME_RUN }, rows.mapNotNull { it.receiptPlacement })
    }

    @Test
    fun `receipt from another task ahead of the required execution stays out of the parent request`() = runTest {
        val child = Child("shared-child", "needed")
        val stale = Child("shared-child", "other-execution")
        val target = child.event(SessionTurnResult.Status.COMPLETED, "当前任务的结果")
        val foreign = stale.event(SessionTurnResult.Status.COMPLETED, "其它任务的结果")
        lateinit var context: RunContext
        val f = Fixture(backgroundScope, listOf(tools("agent_run")) + answers("等待结果", "总结当前任务", "处理另一轮回执"),
            dispatchTool = { _, identity ->
                context = identity.context
                ToolResultContent("已派出", requiredReceiptId = child.receiptId)
            })
        val owners = mutableListOf<RunId?>()
        f.stream.onRequest = { owners += f.runtime.kernel.observe("s").value.activeRunId }
        val parent = f.start("等待指定的子执行")
        runCurrent()
        f.deliver(stale, foreign, RunContext.user("s"))
        runCurrent()
        assertEquals(listOf(parent, parent), owners)
        assertEquals(RunState.RUNNING, f.runtime.kernel.getRun(parent)?.state)

        f.deliver(child, target, context)
        runCurrent()
        assertEquals(RunState.COMPLETED, f.runtime.kernel.getRun(parent)?.state)
        val followup = f.runtime.kernel.runs().single { it.runId != parent }
        assertEquals(RunState.COMPLETED, followup.state)
        assertEquals(listOf(parent, parent, parent, followup.runId), owners)
        val reports = f.stream.requests[2].messages.flatMap { it.texts }.filter { it == target.text || it == foreign.text }
        assertEquals(listOf(target.text), reports)
        assertEquals(listOf(foreign.text), f.stream.requests.last().messages.last().texts)
    }

    @Test
    fun `a compatible guide and an early result can wake the same run while a new task guide waits for both results`() = runTest {
        val first = Child("first", "one")
        val second = Child("second", "two")
        val children = listOf(first, second).iterator()
        val firstResult = first.event(SessionTurnResult.Status.COMPLETED, "第一份材料")
        val secondResult = second.event(SessionTurnResult.Status.COMPLETED, "第二份材料")
        lateinit var parentContext: RunContext
        val scripts = listOf(tools("agent_run", "agent_run")) +
            answers("等待两份结果", "已收到说明", "已读一份，等第二份", "已读两份", "已处理新任务")
        val f = Fixture(backgroundScope, scripts, dispatchTool = { _, identity ->
            parentContext = identity.context
            ToolResultContent("已派出", requiredReceiptId = children.next().receiptId)
        })
        val owners = mutableListOf<RunId?>()
        f.stream.onRequest = { owners += f.runtime.kernel.observe("s").value.activeRunId }
        val parent = f.start("等两份材料")
        runCurrent()
        assertEquals(2, f.stream.calls)
        val inbox = f.runtime.kernel.inboxFor("s")
        fun promote(text: String, context: RunContext): String {
            val id = inbox.offerTurn(PromptMessage("user", listOf(text)), text, parts(text), context = context)
            assertTrue(f.commands.promote("s", id))
            return id
        }
        fun texts(step: Int) = f.stream.requests[step - 1].messages.flatMap { it.texts }

        val same = "补充同一任务的说明"
        val different = "切换到另一个任务"
        val behind = "排在切换请求之后的补充"
        promote(same, parentContext)
        runCurrent()
        assertEquals(same, texts(3).last())
        val queued = listOf(promote(different, RunContext.user("s")), promote(behind, parentContext))
        runCurrent()
        assertEquals(3, f.stream.calls)
        assertEquals(queued, inbox.steers.value.map { it.id })

        f.deliver(first, firstResult, parentContext)
        runCurrent()
        assertEquals(4, f.stream.calls)
        assertEquals(firstResult.text, texts(4).last())
        assertEquals(RunState.RUNNING, f.runtime.kernel.getRun(parent)?.state)
        assertEquals(queued, inbox.steers.value.map { it.id })
        f.deliver(second, secondResult, parentContext)
        runCurrent()
        assertEquals(secondResult.text, texts(5).last())
        assertTrue(f.stream.requests.take(5).none { request -> request.messages.any { different in it.texts || behind in it.texts } })
        assertEquals(listOf(different, behind), texts(6).takeLast(2))
        assertEquals(List(6) { parent }, owners)
        assertTrue(inbox.steers.value.isEmpty())
        assertEquals(RunState.COMPLETED, f.runtime.kernel.getRun(parent)?.state)
    }

    @Test
    fun `stop releases the waiting parent and the next user run can finish`() = runTest {
        val f = Fixture(backgroundScope, listOf(tools("agent_run")) + answers("正在等", "新任务完成"),
            dispatchTool = { _, _ -> ToolResultContent("已派出", requiredReceiptId = Child("child", "old").receiptId) })
        val interrupted = f.start("等待")
        runCurrent()
        assertEquals(RunState.RUNNING, f.runtime.kernel.getRun(interrupted)?.state)
        assertEquals(interrupted, f.runtime.kernel.cancelSessionAndHold("s"))
        runCurrent()
        assertNull(f.runtime.kernel.observe("s").value.activeRunId)
        assertEquals(RunState.CANCELLED, f.runtime.kernel.getRun(interrupted)?.state)

        val next = f.start("处理新任务")
        runCurrent()
        assertEquals(RunState.COMPLETED, f.runtime.kernel.getRun(next)?.state)
        assertEquals(3, f.stream.calls)
    }

    @Test
    fun `overflow recovery summarizes the old prefix and retries the unread reports intact`() = runTest {
        val children = listOf(Child("first", "one"), Child("second", "two"))
        val reports = children.map { child ->
            child.event(SessionTurnResult.Status.COMPLETED, child.session + "证据".repeat(1_200))
        }
        val scripts = listOf(tools("agent_run", "agent_run"), listOf(ChatStreamEvent.Failed("context length exceeded", 400))) +
            answers("旧任务摘要", "最终汇总")
        lateinit var f: Fixture
        var next = 0
        f = Fixture(backgroundScope, scripts, dispatchTool = { _, identity ->
            val i = next++
            f.deliver(children[i], reports[i], identity.context)
            ToolResultContent("派出记录".repeat(600), requiredReceiptId = children[i].receiptId)
        })
        val model = f.models.rows.getValue("m")
        f.models.rows["m"] = model.copy(contextTokens = 4096)
        val id = f.start("最早的任务要求")
        runCurrent()

        assertEquals(RunState.COMPLETED, f.runtime.kernel.getRun(id)?.state)
        val requests = f.stream.requests
        assertEquals(4, requests.size)
        val required = reports.map { it.text }
        assertEquals(required, requests[1].messages.takeLast(2).map { it.texts.single() })
        val compactedInput = requests[2].messages.flatMap { it.texts }.joinToString("\n")
        assertTrue("最早的任务要求" in compactedInput)
        assertTrue(required.none { it in compactedInput })
        val retry = requests[3].messages
        assertTrue(retry.any { m -> m.texts.any { "旧任务摘要" in it } })
        assertEquals(required, retry.takeLast(2).map { it.texts.single() })
        assertTrue(required.all { report -> retry.count { report in it.texts } == 1 })
    }

    private data class Child(val session: String, val execution: String) {
        val receiptId get() = SubagentSettlement.receiptId(session, execution)

        fun event(status: SessionTurnResult.Status, text: String = "", error: String? = null): AgentEvent {
            val reply = if (text.isEmpty()) emptyList() else parts(text)
            return SubagentSettlement.event(session, "s", SessionTurnResult(null, reply, null, status, error))
        }
    }

    private fun Fixture.deliver(child: Child, event: AgentEvent, parent: RunContext) =
        runtime.kernel.postSubagentReceipt(event.copy(context = parent.continuation()), child.execution)

    private suspend fun Fixture.start(text: String): RunId {
        val sent = send.send(SendChat("s", NewChat("a", "m"), parts(text), text, null)) as SendChatResult.Accepted
        return RunId(sent.runId)
    }

    private fun tools(vararg names: String) = listOf(
        ChatStreamEvent.ToolCalls(names.mapIndexed { index, name -> ToolCall("$name-$index", name, JsonObject(emptyMap())) }),
        ChatStreamEvent.Done(),
    )
}
