package com.mine.mio.core.domain.toolloop

import com.mine.mio.core.model.PromptMessage
import com.mine.mio.core.model.TokenUsage

// 工具循环预算：轮间 token 估算 + 触发线 + 上下文超限判别。纯函数零 IO。
// 估算增量优先（provider 回报 usage），否则按字符折算兜底。
object ToolLoopBudget {
    // 默认触顶比例（与全局配置默认 75% 对齐；运行期优先取 sessionConfig.compressTriggerPercent 动态值）
    const val TRIGGER_RATIO = com.mine.mio.core.model.DEFAULT_COMPRESS_TRIGGER_PERCENT / 100.0

    // 压缩后逐字保留的尾部 token 预算 = 窗口 × 16%
    const val RETAIN_RATIO = 0.16

    // 清旧时永远保留的最近工具结果条数（协议安全底线）
    const val KEEP_LAST_TOOL_RESULT = 1

    // 兜底折算的字符/token 比（取 3 兼顾中英，宁估高不估低）
    private const val CHARS_PER_TOKEN = 3

    // 协议开销与折算误差的固定余量
    private const val GUARD_TOKENS = 768

    // 增量估算（需 provider 回报 usage）；无真实数返回 null 走兜底
    fun estimateIncremental(last: TokenUsage?, newResultChars: Int): Int? =
        last?.takeIf { it.promptTokens > 0 }
            ?.let { it.promptTokens + it.completionTokens + newResultChars / CHARS_PER_TOKEN + GUARD_TOKENS }

    // 兜底估算：全消息 + 工具定义 schema 折算
    fun estimateFallback(messages: List<PromptMessage>, toolDefsChars: Int): Int =
        (messages.sumOf(::promptChars) + toolDefsChars) / CHARS_PER_TOKEN + GUARD_TOKENS

    // 触发线 = 真实模型窗口 × 动态触顶百分比（0 = 关闭自动压缩，绝不硬编码截断窗口或锁死比例）
    fun triggerLine(
        windowTokens: Int,
        triggerPercent: Int = com.mine.mio.core.model.DEFAULT_COMPRESS_TRIGGER_PERCENT,
    ): Int = if (windowTokens <= 0 || triggerPercent <= 0) {
        Int.MAX_VALUE
    } else {
        com.mine.mio.core.domain.task.CompressionPlanner.rulerTokens(windowTokens, triggerPercent)
    }

    // 压缩后尾部逐字保留的 token 预算（按真实模型窗口计算）
    fun retainTokens(windowTokens: Int): Int =
        (windowTokens.coerceAtLeast(0) * RETAIN_RATIO).toInt()

    // 单条消息 token 估算（与兜底同一把尺子）
    fun messageTokens(m: PromptMessage): Int = promptChars(m) / CHARS_PER_TOKEN

    // 字符折 token（与兜底口径共用同一把尺子）
    fun charsToTokens(chars: Int): Int = chars / CHARS_PER_TOKEN

    // 上下文超限错误判别：取各家关键词并集，漏认只少一次自动恢复
    fun isContextOverflow(message: String?): Boolean {
        val m = message?.lowercase() ?: return false
        return OVERFLOW_HINTS.any { m.contains(it) }
    }

    private val OVERFLOW_HINTS = listOf(
        "context length", "context window", "maximum context",
        "prompt is too long", "request too large", "too many tokens",
        "exceeds the maximum", "input token count", "maximum number of tokens",
    )

    private fun promptChars(m: PromptMessage): Int =
        m.texts.sumOf { it.length } + m.toolCalls.sumOf { it.name.length + it.arguments.toString().length }
}