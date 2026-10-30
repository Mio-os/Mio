package com.mine.minechat.core.domain.toolloop

import com.mine.minechat.core.model.PromptMessage
import com.mine.minechat.core.model.TokenUsage

/**
 * 工具循环预算：轮间估算 + 触发线 + 上下文超限判别。纯函数零 IO，JVM 可测。
 *
 * 动作编排不在本类——两段式（清旧 → 仍越线 → 压缩）由 feature:chat 的 ChatGenerationRunner 串联。
 *
 * 估算口径：
 *  - **增量优先**：上轮 `Done` 回报的真实 `promptTokens + completionTokens` + 本轮新增工具结果折算，
 *    不论中英文都准（provider 自己的 tokenizer 数出来的）；
 *  - **字符兜底**（provider 不回报 usage 时）：全消息 + 工具定义按 [CHARS_PER_TOKEN] 折算。
 */
object ToolLoopBudget {
    /** 触发线 = 窗口 × 80%。 */
    const val TRIGGER_RATIO = 0.8

    /** 压缩后逐字保留的尾部预算 = 窗口的 16%。量纲是 token，不存在「保留 N 条」。 */
    const val RETAIN_RATIO = 0.16

    /**
     * 清旧时永远保留的最近工具结果条数：这是协议安全底线，不是内容预算。
     * 最末一条结果若被清成占位符，模型看到「刚调完工具、结果没了」，工具回环当场断裂。
     */
    const val KEEP_LAST_TOOL_RESULT = 1

    /** 兜底折算的字符/token 比：取 3 兼顾中英；宁可估高（提前清 / 压）也不估低（撞溢出后重烧一次请求）。 */
    private const val CHARS_PER_TOKEN = 3

    /** 护栏：协议开销 + 工具定义漂移 + 折算误差的固定余量。 */
    private const val GUARD_TOKENS = 768

    /** 有真实数（provider 回报了 usage）时的增量估算；无真实数返回 null 交调用方走兜底。 */
    fun estimateIncremental(last: TokenUsage?, newResultChars: Int): Int? =
        last?.takeIf { it.promptTokens > 0 }
            ?.let { it.promptTokens + it.completionTokens + newResultChars / CHARS_PER_TOKEN + GUARD_TOKENS }

    /** 兜底估算：全消息（正文 + 工具入参）+ 工具定义 schema 折算。 */
    fun estimateFallback(messages: List<PromptMessage>, toolDefsChars: Int): Int =
        (messages.sumOf(::promptChars) + toolDefsChars) / CHARS_PER_TOKEN + GUARD_TOKENS

    fun triggerLine(windowTokens: Int): Int = (windowTokens * TRIGGER_RATIO).toInt()

    /** 压缩后尾部逐字保留的 token 预算（窗口 × [RETAIN_RATIO]）。 */
    fun retainTokens(windowTokens: Int): Int = (windowTokens * RETAIN_RATIO).toInt()

    /** 单条消息的 token 估算（与兜底口径同一把尺子：字符 ÷ [CHARS_PER_TOKEN]）。 */
    fun messageTokens(m: PromptMessage): Int = promptChars(m) / CHARS_PER_TOKEN

    /** 字符折 token（供清后减算等场合与兜底口径共用同一把尺子）。 */
    fun charsToTokens(chars: Int): Int = chars / CHARS_PER_TOKEN

    /**
     * 上下文超限错误判别（溢出恢复）：各家文案不同，取关键词并集。
     * 漏认只是少一次自动恢复（照常走失败路径），不产生误行为。
     */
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