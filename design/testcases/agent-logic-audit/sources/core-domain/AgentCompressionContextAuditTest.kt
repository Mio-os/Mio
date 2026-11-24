package com.mine.mio.core.domain.task

import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.TokenUsage
import kotlin.test.Test
import kotlin.test.assertTrue

/** Audit contracts for the context consumed by the next agent request. */
class AgentCompressionContextAuditTest {
    @Test
    fun `next turn budget includes the last completed assistant output`() {
        val chain = listOf(
            ChatMessage("question", ChatRole.User, listOf(ChatMessagePart.Text("Explain the project"))),
            ChatMessage("answer", ChatRole.Assistant, listOf(ChatMessagePart.Text("字".repeat(1500))),
                lastUsage = TokenUsage(promptTokens = 700, completionTokens = 1500)),
        )
        val budget = CompressionBudget.historyTokens(chain, "Continue")
        assertTrue(budget >= 2200,
            "The next request replays both the previous 700 input tokens and 1500 output tokens; actual=$budget")
    }

    @Test
    fun `compression input retains the execution result needed to continue a task`() {
        val chain = listOf(
            ChatMessage("request", ChatRole.User, listOf(ChatMessagePart.Text("Create the report and remember its path"))),
            ChatMessage("execution", ChatRole.Assistant, listOf(
                ChatMessagePart.Text("I will create the report."),
                ChatMessagePart.Tool(name = "workenv_shell", arguments = "{\"command\":\"generate-report\"}",
                    content = "Created /workspace/reports/receipt-417.csv; transaction_ref=tx-417", toolCallId = "call-1"),
            )),
        )
        val summaryInput = renderHistory(chain)
        assertTrue("/workspace/reports/receipt-417.csv" in summaryInput,
            "Compression must retain observed artifacts, rather than only the intention to run a tool: $summaryInput")
        assertTrue("transaction_ref=tx-417" in summaryInput)
    }
}
