package com.mine.mio.core.domain.toolloop

import com.mine.mio.core.model.PromptMessage
import com.mine.mio.core.model.TokenUsage
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// 轮间预算估算器单测：增量/兜底估算口径、触发线、上下文超限判别。
internal class ToolLoopBudgetTest {

    @Test
    fun `增量估算 = 上轮输入 + 上轮输出 + 新增结果折算 + 护栏`() {
        val usage = TokenUsage(promptTokens = 10_000, completionTokens = 200, cachedTokens = 900)
        // 12_000 字符 / 3 = 4_000 token
        val est = ToolLoopBudget.estimateIncremental(usage, newResultChars = 12_000)
        assertEquals(10_000 + 200 + 4_000 + 768, est)
    }

    @Test
    fun `provider 未回报 usage（null 或 promptTokens=0）走兜底返回 null`() {
        assertNull(ToolLoopBudget.estimateIncremental(null, newResultChars = 100))
        assertNull(ToolLoopBudget.estimateIncremental(TokenUsage(), newResultChars = 100))
        assertNull(ToolLoopBudget.estimateIncremental(TokenUsage(completionTokens = 500), newResultChars = 100))
    }

    @Test
    fun `兜底估算 = 全消息字符（正文 + 工具入参）+ 工具定义折算 + 护栏`() {
        val messages = listOf(
            PromptMessage("user", listOf("12345")),
            PromptMessage("assistant", listOf("6789")),
        )
        // 9 字符 + 工具定义 6 字符 = 15 / 3 = 5，+ 768
        assertEquals(5 + 768, ToolLoopBudget.estimateFallback(messages, toolDefsChars = 6))
    }

    @Test
    fun `触发线按真实模型窗口与动态百分比计算_默认75_零关闭且不截断1M`() {
        assertEquals(75_000, ToolLoopBudget.triggerLine(100_000))
        assertEquals(1_500, ToolLoopBudget.triggerLine(2_000))
        assertEquals(85_000, ToolLoopBudget.triggerLine(100_000, triggerPercent = 85))
        assertEquals(750_000, ToolLoopBudget.triggerLine(1_000_000, triggerPercent = 75))
        assertEquals(Int.MAX_VALUE, ToolLoopBudget.triggerLine(100_000, triggerPercent = 0))
    }

    @Test
    fun `上下文超限判别 - 三家文案都认`() {
        assertTrue(ToolLoopBudget.isContextOverflow("This model's maximum context length is 4096 tokens"))
        assertTrue(ToolLoopBudget.isContextOverflow("prompt is too long: 105000 tokens > 100000 maximum"))
        assertTrue(ToolLoopBudget.isContextOverflow("request too large: max_tokens"))
        assertTrue(ToolLoopBudget.isContextOverflow("The input token count 20000 exceeds the maximum number of tokens allowed"))
    }

    @Test
    fun `普通失败不误认 - 断流 超时 空响应都放行`() {
        assertFalse(ToolLoopBudget.isContextOverflow("连接提前断开，未收到生成结束标记"))
        assertFalse(ToolLoopBudget.isContextOverflow("请求超时"))
        assertFalse(ToolLoopBudget.isContextOverflow("模型返回了空响应"))
        assertFalse(ToolLoopBudget.isContextOverflow(null))
        assertFalse(ToolLoopBudget.isContextOverflow(""))
    }

    @Test
    fun `字符折 token 与兜底同尺`() {
        assertEquals(3_000, ToolLoopBudget.charsToTokens(9_001))
    }
}
