package com.mine.minechat.core.flow.execution

import com.mine.minechat.core.agent.*
import com.mine.minechat.core.model.*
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
}
