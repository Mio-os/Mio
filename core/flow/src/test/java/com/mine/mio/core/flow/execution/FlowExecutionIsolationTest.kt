package com.mine.mio.core.flow.execution

import com.mine.mio.core.agent.*
import com.mine.mio.core.model.*
import kotlinx.coroutines.flow.first
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class FlowExecutionIsolationTest {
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

    @Test
    fun `intermediate node still forwards model request phase transitions`() {
        val events = mutableListOf<String>()
        val parent = object : AgentLoopListener {
            override fun onStepStart(turn: Int, step: Int) { events += "step:$step" }
            override fun onFirstToken() { events += "first" }
            override fun onTools(turn: Int, step: Int, count: Int) { events += "tools" }
            override fun onRoundAwaiting() { events += "round" }
        }
        val hidden = FlowMainListener(parent, false, "n1", FlowUsageTotals())
        hidden.onStepStart(1, 1)
        hidden.onFirstToken()
        hidden.onTools(1, 1, 1)
        hidden.onRoundAwaiting()
        hidden.onStepStart(1, 2)
        hidden.onFirstToken()
        assertEquals(listOf("step:1", "first", "tools", "round", "step:2", "first"), events)
    }

    @Test
    fun `flow task awaiting state tracks each task request independently`() = kotlinx.coroutines.runBlocking {
        val live = FlowTaskLive()
        val taskA = live.listener("run1/a")
        val taskB = live.listener("run1/b")
        assertFalse(live.observeAwaiting("run1/a").first())
        taskA.onStepStart(1, 1)
        assertTrue(live.observeAwaiting("run1/a").first())
        assertFalse(live.observeAwaiting("run1/b").first())
        taskA.onFirstToken()
        assertFalse(live.observeAwaiting("run1/a").first())
        taskB.onStepStart(1, 1)
        assertTrue(live.observeAwaiting("run1/b").first())
        live.clear("run1")
        assertFalse(live.observeAwaiting("run1/b").first())
    }
}
