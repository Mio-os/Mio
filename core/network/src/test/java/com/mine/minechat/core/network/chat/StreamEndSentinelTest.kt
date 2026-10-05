package com.mine.minechat.core.network.chat

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * 结束哨兵单测（[ChatStreamFormat.marksStreamEnd]，A 情况修复）：主干靠它区分「正常收尾」与「半路 EOF」——
 * OpenAI `finish_reason` / Gemini `finishReason` 非空即结束标记；`null`、usage chunk 与正文里转义的同名字样
 * （`\"finish_reason\":`，反斜杠挡在冒号前）都不得误判；Claude 不开这个口（`message_stop` 已直接发 Done）。
 */
class StreamEndSentinelTest {

    @Test
    fun `OpenAI finish_reason 非空即结束标记`() {
        assertTrue(OpenAiStreamFormat.marksStreamEnd("""{"choices":[{"delta":{},"finish_reason":"stop"}]}"""))
        assertTrue(OpenAiStreamFormat.marksStreamEnd("""{"choices":[{"delta":{},"finish_reason":"tool_calls"}]}"""))
        // 容忍美化空格（个别网关非紧凑输出）
        assertTrue(OpenAiStreamFormat.marksStreamEnd("""{"choices":[{"finish_reason": "length"}]}"""))
    }

    @Test
    fun `finish_reason 为 null 或正文同名字样不误判`() {
        assertFalse(OpenAiStreamFormat.marksStreamEnd("""{"choices":[{"delta":{"content":"你好"},"finish_reason":null}]}"""))
        // 模型正文里出现 `"finish_reason":"stop"` 字样：JSON 转义后引号前多了反斜杠，不得命中
        assertFalse(OpenAiStreamFormat.marksStreamEnd("""{"choices":[{"delta":{"content":"\"finish_reason\":\"stop\""}}]}"""))
        // 普通增量 chunk / usage chunk / 非 JSON 片段
        assertFalse(OpenAiStreamFormat.marksStreamEnd("""{"choices":[{"delta":{"content":"hi"}}]}"""))
        assertFalse(OpenAiStreamFormat.marksStreamEnd("""{"usage":{"prompt_tokens":1}}"""))
        assertFalse(OpenAiStreamFormat.marksStreamEnd("[DONE]"))
    }

    @Test
    fun `Gemini finishReason 即结束标记`() {
        assertTrue(GeminiStreamFormat.marksStreamEnd("""{"candidates":[{"content":{"parts":[{"text":"完"}]},"finishReason":"STOP"}]}"""))
        assertTrue(GeminiStreamFormat.marksStreamEnd("""{"candidates":[{"finishReason":"MAX_TOKENS"}]}"""))
        assertFalse(GeminiStreamFormat.marksStreamEnd("""{"candidates":[{"content":{"parts":[{"text":"hi"}]}}]}"""))
        assertFalse(GeminiStreamFormat.marksStreamEnd("""{"usageMetadata":{"promptTokenCount":3}}"""))
    }

    @Test
    fun `Claude 不走结束标记（message_stop 直接发 Done）`() {
        assertFalse(ClaudeStreamFormat.marksStreamEnd("""{"type":"message_stop"}"""))
        assertFalse(ClaudeStreamFormat.marksStreamEnd("""{"type":"content_block_delta","delta":{"text":"hi"}}"""))
    }
}