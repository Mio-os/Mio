package com.mine.mio.core.domain.task

import com.mine.mio.core.domain.prompt.pipeline.ChatInputMapper
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.TokenUsage
import kotlin.test.Test
import kotlin.test.assertTrue

/** A stopped turn persists the tool-calling round usage and the completed tool result. */
class InterruptedToolBudgetAuditTest {
    @Test
    fun `next turn budget includes a completed tool result that has not reached the next model request`() {
        val output = "字".repeat(1500)
        val answer = ChatMessage(
            "stopped-answer", ChatRole.Assistant,
            listOf(ChatMessagePart.Tool(
                name = "workenv_read_file",
                arguments = "{\"path\":\"notes.txt\"}",
                content = output,
                toolCallId = "read-1",
            )),
            lastUsage = TokenUsage(promptTokens = 700, completionTokens = 32),
        )
        val chain = listOf(
            ChatMessage("request", ChatRole.User, listOf(ChatMessagePart.Text("Read the project notes"))),
            answer,
        )
        val replay = ChatInputMapper.historyOf(chain).flatMap { it.segments }
        assertTrue(replay.any { it.role == "tool" && it.text == output },
            "The next prompt really replays the completed tool result")

        val budget = CompressionBudget.historyTokens(chain, "Continue")
        assertTrue(budget >= 700 + 32 + CompressionBudget.estimateTokens(output),
            "The last prompt and completion predate the tool result, so it must be counted too; actual=$budget")
    }
}
