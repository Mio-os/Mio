package com.mine.minechat.core.domain.toolloop

import com.mine.minechat.core.model.PromptMessage
import com.mine.minechat.core.model.TokenUsage

/**
 * 工具循环预算（`design/功能/工具循环预算/方案.md` D5/D6）：轮间估算 + 触发线 + 上下文超限判别。
 * 纯函数零 IO，JVM 可测；**动作编排不在本类**——两段式（清旧 → 仍越线 → 压缩）由 feature:chat
 * ChatGenerationRunner 串联。
 *
 * 估算口径（方案 §3）：
 *  - **增量优先**：上轮 `Done` 回报的真实 `promptTokens + completionTokens` + 本轮新增工具结果折算——
 *    不论中英文都准（provider 自己的 tokenizer 数出来的）；
 *  - **字符兜底**（provider 不回报 usage 时）：全消息 + 工具定义按 [CHARS_PER_TOKEN] 折算。
 */
object ToolLoopBudget {
    /** 触发线 = 窗口 × 80%（Claude Code 实效 ~83% / Codex 90% 公认偏晚 / Hermes 50% 偏早的折中，方案 D5）。 */
    const val TRIGGER_RATIO = 0.8

    /** 轮间清旧保留的最近调用/结果对数（Anthropic `clear_tool_uses_20250919` 官方默认 keep=3，方案 D3）。 */
    const val KEEP_PAIRS = 3

    /** 前缀压缩保留的尾部消息条数（Claude Code compact 同量级，方案 D4）。 */
    const val TAIL_MESSAGES = 8

    /**
     * 兜底折算的字符/token 比：中文 ≈1.5~2.5 字符/token、英文 ≈4——取 3 两头兼顾，
     * 宁可把估算抬高（提前清/压，便宜且安全）也不压低（直接撞溢出，走恢复路径重烧一次请求）。
     */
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

    /** 字符折 token（供清后减算等场合与兜底口径共用同一把尺子）。 */
    fun charsToTokens(chars: Int): Int = chars / CHARS_PER_TOKEN

    /**
     * 上下文超限错误判别（D6 溢出恢复）：OpenAI「maximum context length / request too large」、
     * Claude「prompt is too long」、Gemini「exceeds the maximum number of tokens」各家文案不同——
     * 关键词并集；漏认只是少一次自动恢复（照常走失败路径），不产生误行为。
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
