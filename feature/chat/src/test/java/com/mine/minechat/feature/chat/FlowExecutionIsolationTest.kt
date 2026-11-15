package com.mine.minechat.feature.chat

import com.mine.minechat.core.agent.*
import com.mine.minechat.core.model.*
import com.mine.minechat.feature.chat.component.flowRunsByMessage
import com.mine.minechat.feature.chat.component.flowTaskMessages
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class FlowExecutionIsolationTest {
    @Test
    fun `task transcript receives its own live stream and reopens with typed archived parts`() = runTest {
        val bus = FlowTaskLive()
        val task = FlowTaskExecution("r/n/a", "n", "分析", "准备资料")
        val live = listOf(ChatMessagePart.Thinking("整理", createdAt = 1), ChatMessagePart.Tool("search", running = true))
        bus.listener(task.id).onPartsSnapshot(live)
        bus.listener("s/n/a").onPartsSnapshot(listOf(ChatMessagePart.Text("另一条流程")))

        assertEquals(live, flowTaskMessages(task, bus.observe(task.id).first().orEmpty()).last().parts)
        val archive = task.copy(status = FlowExecutionStatus.SUCCEEDED, parts = bus.settledParts(task.id))
        bus.clear("r")

        assertNull(bus.observe(task.id).first())
        assertNotNull(bus.observe("s/n/a").first())
        val replay = flowTaskMessages(archive, emptyList()).last().parts
        assertNotNull((replay[0] as ChatMessagePart.Thinking).finishedAt)
        assertFalse((replay[1] as ChatMessagePart.Tool).running)
        val legacy = archive.copy(parts = emptyList(), details = "旧记录")
        assertEquals(listOf(ChatMessagePart.Text("旧记录")), flowTaskMessages(legacy, emptyList()).last().parts)
    }

    @Test
    fun `process follows the live and settled reply and remains visible after a failure`() {
        val user = ChatMessage("user", ChatRole.User, listOf(ChatMessagePart.Text("开始")))
        val reply = ChatMessage("reply", ChatRole.Assistant, emptyList())
        val old = reply.copy(id = "old")
        val run = FlowExecution("run", "session", reply.id, FlowGraph(), "开始", 0, userMessageId = user.id)
        assertEquals(setOf(reply.id), flowRunsByMessage(listOf(run), listOf(user, reply)).keys)
        assertEquals(setOf(reply.id), flowRunsByMessage(listOf(run.copy(status = FlowExecutionStatus.SUCCEEDED)),
            listOf(user, reply.copy(parts = listOf(ChatMessagePart.Text("回答"))))).keys)
        val failed = run.copy(status = FlowExecutionStatus.FAILED)
        assertEquals(setOf(user.id), flowRunsByMessage(listOf(failed), listOf(user)).keys)
        assertEquals(setOf(old.id), flowRunsByMessage(listOf(run.copy(replacedReplyId = old.id)), listOf(user, old)).keys)
    }

    @Test
    fun `node terminal events cannot finish parent and intermediate text remains hidden`() {
        var terminals = 0
        var text = ""
        val parent = object : AgentLoopListener {
            override fun onCompleted(result: AgentRunResult) { terminals++ }
            override fun onTurnAborted() { terminals++ }
            override fun onTurnFailed(message: String) { terminals++ }
            override fun onTextDelta(value: String) { text += value }
        }
        val hidden = FlowMainListener(parent, false, "n1", FlowUsageTotals())
        hidden.onCompleted(AgentRunResult(AgentStatus.COMPLETED, 1))
        hidden.onTurnAborted()
        hidden.onTurnFailed("error")
        hidden.onTextDelta("private")
        assertEquals(0, terminals)
        assertEquals("", text)
        FlowMainListener(parent, true, "n2", FlowUsageTotals()).onTextDelta("answer")
        assertEquals("answer", text)
    }

    @Test
    fun `usage replaces partial snapshots and sums all child requests`() {
        val totals = FlowUsageTotals()
        totals.put("child", TokenUsage(10, 2, 3), GenerationStats(requestCount = 1))
        totals.put("child", TokenUsage(20, 4, 6), GenerationStats(requestCount = 2))
        totals.put("main", TokenUsage(30, 6, 9), GenerationStats(requestCount = 1))
        val (usage, stats) = totals.snapshot()
        assertEquals(TokenUsage(50, 10, 15), usage)
        assertEquals(3, stats.requestCount)
    }
}
