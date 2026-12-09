package com.mine.mio.core.runtime

import com.mine.mio.core.domain.session.AgentRunView
import com.mine.mio.core.domain.session.NewChat
import com.mine.mio.core.domain.session.SendChat
import com.mine.mio.core.domain.session.SendChatResult
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.ChatStreamEvent
import com.mine.mio.core.model.ChatStreamRequest
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.TokenUsage
import com.mine.mio.core.runtime.AgentRuntimeFactoryTest.Companion.parts
import com.mine.mio.core.runtime.AgentRuntimeFactoryTest.Fixture
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class RuntimeAutoCompressionTest {
    private fun answer(text: String, promptTokens: Int, completionTokens: Int = 0) =
        listOf(ChatStreamEvent.TextDelta(text), ChatStreamEvent.Done(TokenUsage(promptTokens = promptTokens, completionTokens = completionTokens)))

    // 上轮总用量 749（prompt 700 + completion 49），触发线 750。每条历史有独立标记，可在两个模型的请求里逐条核对。
    private fun Fixture.withHistory(): List<String> {
        val chat = models.rows.getValue("m")
        models.rows["m"] = chat.copy(contextTokens = 1000)
        models.rows["summary"] = chat.copy(id = "summary", wireId = "summary-wire")
        sessions.rows["s"] = sessions.rows.getValue("s").copy(config = SessionConfig(
            chatModelId = "m", compressModelId = "summary", compressTriggerPercent = 75,
            compressKeepPercent = 40, compressRatio = 30,
        ))
        return (0 until 8).map { index ->
            val text = "记录[$index]" + "文".repeat(90)
            val role = if (index % 2 == 0) ChatRole.User else ChatRole.Assistant
            messages.rows += ChatMessage("old-$index", role, parts(text), slotId = "old-$index", slotOrder = (index + 1).toLong() * 10_000L,
                lastUsage = if (index == 7) TokenUsage(promptTokens = 700, completionTokens = 49) else null)
            text
        }
    }

    private suspend fun Fixture.sendAndCheck(id: String, input: String, reply: String) {
        val result = send.send(SendChat("s", NewChat("a", "m"), parts(input), id)) as SendChatResult.Accepted
        val run = requireNotNull(queries.awaitRun(result.runId))
        assertEquals(AgentRunView.State.COMPLETED, run.state)
        val timeline = queries.timeline("s")
        val idx = timeline.indexOfFirst { it.id == run.resultMessageId }
        val message = timeline[idx]
        assertEquals(parts(reply), message.parts)
        assertEquals("user_$id", timeline[idx - 1].id)
    }

    private fun ChatStreamRequest.text() = messages.flatMap { it.texts }.joinToString("\n")

    @Test
    fun `人工发送等于阈值时直发 越线时生成摘要 本轮和下一轮都用折叠后的历史`() = runTest {
        val f = Fixture(backgroundScope, listOf(
            answer("边界回复", 745, 4), answer("压缩后的摘要", 50), answer("越线回复", 300), answer("后续回复", 310),
        ))
        val history = f.withHistory()
        f.sendAndCheck("at-line", "甲", "边界回复")
        assertEquals(listOf("test"), f.stream.requests.map { it.modelId })
        assertTrue(history.all { it in f.stream.requests.single().text() })

        f.sendAndCheck("over-line", "继续", "越线回复")
        f.sendAndCheck("follow-up", "接着说", "后续回复")
        assertEquals(listOf("test", "summary-wire", "test", "test"), f.stream.requests.map { it.modelId })
        val timeline = f.queries.timeline("s")
        val summary = timeline.flatMap { it.parts }.filterIsInstance<ChatMessagePart.Summary>().single()
        assertEquals("压缩后的摘要", summary.content)
        assertEquals("old-0", summary.foldedFromId)
        val foldedCount = history.indices.single { "old-$it" == summary.foldedToId } + 1
        assertTrue(foldedCount in 1 until history.size)
        val folded = history.take(foldedCount)
        val kept = history.drop(foldedCount)
        val compression = f.stream.requests[1].text()
        assertTrue(folded.all { it in compression } && kept.none { it in compression })
        assertFalse("继续" in f.stream.requests[1].messages.last().texts.joinToString())
        for (chat in f.stream.requests.drop(2)) {
            val prompt = chat.text()
            assertTrue(summary.content in prompt && kept.all { it in prompt })
            assertTrue(folded.none { it in prompt })
            assertTrue("边界回复" in prompt && "继续" in prompt)
        }
        assertTrue("越线回复" in f.stream.requests.last().text())
        assertTrue("接着说" in f.stream.requests.last().text())
        assertEquals(history, timeline.filter { it.id.startsWith("old-") }.map { (it.parts.single() as ChatMessagePart.Text).content })
    }

    @Test
    fun `触顶压缩报错时直接失败停下且不向聊天模型发送超限请求`() = runTest {
        val f = Fixture(backgroundScope, listOf(
            listOf(ChatStreamEvent.Failed("压缩模型不可用", 503)),
        ))
        f.withHistory()
        val result = f.send.send(SendChat("s", NewChat("a", "m"), parts("继续"), "fail-stop")) as SendChatResult.Accepted
        val run = requireNotNull(f.queries.awaitRun(result.runId))
        assertEquals(AgentRunView.State.FAILED, run.state)
        assertEquals("TURN_FAILED", run.failureCode)
        assertEquals(listOf("summary-wire"), f.stream.requests.map { it.modelId }, "压缩失败后不得再强发聊天请求")
        assertTrue(f.queries.timeline("s").flatMap { it.parts }.none { it is ChatMessagePart.Summary })
    }
}
