package com.mine.mio.core.network.chat

import com.mine.mio.core.model.ChatStreamEvent
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class StreamEndSentinelTest {
    @Test
    fun `OpenAI 区分成功与异常终止原因`() {
        for (reason in listOf("stop", "tool_calls", "function_call")) {
            assertTrue(openAi(reason).single() is ChatStreamEvent.Done)
        }
        for (reason in listOf("length", "content_filter", "unknown_reason")) {
            assertTrue(openAi(reason).single() is ChatStreamEvent.Failed)
        }
    }

    @Test
    fun `空终止原因和正文同名字样不产生终态`() {
        val frames = listOf(
            """{"choices":[{"delta":{"content":"你好"},"finish_reason":null}]}""",
            """{"choices":[{"delta":{"content":"\"finish_reason\":\"stop\""}}]}""",
            """{"usage":{"prompt_tokens":1}}""", "[DONE]",
        )
        for (frame in frames) {
            assertTrue(OpenAiStreamFormat.parseDelta(frame).none { it is ChatStreamEvent.Done || it is ChatStreamEvent.Failed })
        }
    }

    @Test
    fun `Gemini 只把 STOP 视为成功`() {
        assertTrue(gemini("STOP").single() is ChatStreamEvent.Done)
        for (reason in listOf("MAX_TOKENS", "SAFETY", "MALFORMED_FUNCTION_CALL")) {
            assertTrue(gemini(reason).single() is ChatStreamEvent.Failed)
        }
        assertTrue(GeminiStreamFormat.parseDelta("""{"usageMetadata":{"promptTokenCount":3}}""").isEmpty())
    }

    @Test
    fun `Claude 异常原因立即失败且成功原因等待 message_stop`() {
        for (reason in listOf("max_tokens", "model_context_window_exceeded", "refusal")) {
            assertTrue(claude(reason).single() is ChatStreamEvent.Failed)
        }
        for (reason in listOf("end_turn", "stop_sequence", "tool_use", "pause_turn")) {
            assertTrue(claude(reason).isEmpty())
        }
        assertTrue(ClaudeStreamFormat.parseDelta("""{"type":"message_stop"}""").single() is ChatStreamEvent.Done)
    }

    @Test
    fun `Responses 未完成事件不是成功`() {
        assertTrue(OpenAiResponsesStreamFormat.parseDelta(
            """{"type":"response.incomplete","response":{"incomplete_details":{"reason":"max_output_tokens"}}}""",
        ).single() is ChatStreamEvent.Failed)
    }

    private fun openAi(reason: String) = OpenAiStreamFormat.parseDelta(
        """{"choices":[{"delta":{},"finish_reason":"$reason"}]}""",
    )
    private fun gemini(reason: String) = GeminiStreamFormat.parseDelta(
        """{"candidates":[{"finishReason":"$reason"}]}""",
    )
    private fun claude(reason: String) = ClaudeStreamFormat.parseDelta(
        """{"type":"message_delta","delta":{"stop_reason":"$reason"}}""",
    )
}
