package com.mine.mio.core.repository

import com.mine.mio.core.domain.task.CompressionBudget
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.GenerationStats
import com.mine.mio.core.model.ReplyContextBudget
import com.mine.mio.core.model.TokenUsage
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class ReplyBudgetRoundTripTest {
    private val tool = ChatMessagePart.Tool("read_file", "字".repeat(1500), "{}", toolCallId = "call")
    private val interrupted = ReplyContextBudget(700, 32, CompressionBudget.estimateTokens(tool.arguments))

    @Test
    fun `append persists budget in message stats_json independently from replay parts and restores interruption estimate`() = runTest {
        val f = Fixture()
        f.start()
        val result = f.repo.appendAssistant("s", "a", listOf(tool), "model", null,
            TokenUsage(promptTokens = 700, completionTokens = 32), GenerationStats(contextBudget = interrupted), 1, 2)
        val restored = requireNotNull(f.repo.messageVersion("a"))
        assertEquals(result.stats, restored.stats)
        assertEquals(listOf(tool), restored.parts)
        assertEquals(interrupted, restored.stats?.contextBudget)
        assertEquals(2232, CompressionBudget.historyTokens(listOf(restored)))
        // contextBudget 落盘在 message.stats_json，message_part 仅含纯内容分片
        assertNotNull(f.messages.getById("a")?.statsJson)
        assertEquals(1, f.parts.parts.count { it.messageId == "a" })
    }

    @Test
    fun `regeneration overwrites slot cleanly while in-place editing clears stale usage`() = runTest {
        val f = Fixture()
        f.start()
        f.repo.appendAssistant("s", "a", listOf(tool), "model", null,
            TokenUsage(promptTokens = 700, completionTokens = 32), GenerationStats(contextBudget = interrupted), 1, 2)
        val completedParts = listOf(tool, ChatMessagePart.Text("答复"))
        val completed = ReplyContextBudget(2232, 64, CompressionBudget.replayTokens(completedParts))
        val result = f.repo.regenerate("a", "a2", completedParts, "model", null,
            TokenUsage(promptTokens = 2232, completionTokens = 64), GenerationStats(contextBudget = completed), 3, 4)
        assertEquals(completed, result.stats?.contextBudget)
        val single = f.repo.versionsOf("a2").single()
        assertEquals("a2", single.id)
        assertEquals(0, single.versionIndex)
        assertEquals(2296, CompressionBudget.historyTokens(listOf(single)))
        val edited = f.repo.editMessage("a2", listOf(ChatMessagePart.Text("编辑内容")))
        assertEquals("a2", edited.id)
        val restored = requireNotNull(f.repo.messageVersion("a2"))
        assertNull(restored.stats)
        assertNull(restored.lastUsage)
        assertNull(restored.usage)
    }

    @Test
    fun `legacy messages remain readable and conservatively include untracked tool output`() = runTest {
        val f = Fixture()
        f.start()
        f.repo.appendAssistant("s", "a", listOf(tool), "model", null,
            TokenUsage(promptTokens = 700, completionTokens = 32), null, 1, 2)
        val restored = requireNotNull(f.repo.messageVersion("a"))
        assertNull(restored.stats)
        assertEquals(2232, CompressionBudget.historyTokens(listOf(restored)))
        assertEquals(1, f.parts.parts.count { it.messageId == "a" })
    }

    private class Fixture {
        val messages = FakeMessageDao()
        val parts = FakeMessagePartDao(messages)
        val repo = MessageRepositoryImpl(messages, parts, StubAttachmentRepository(), {}, object : TransactionRunner {
            override suspend fun <R> run(block: suspend () -> R): R = block()
        })

        suspend fun start() {
            repo.appendUser("s", "u", listOf(ChatMessagePart.Text("读文件")))
        }
    }
}
