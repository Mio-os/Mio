package com.mine.mio.core.domain.task

import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart

// 压缩清理层（第一层，对齐 Codex elision）：只改「模型视图」，库与 UI 原文不动。
// 规则（Codex 默认档）：保留最近 5 次调用原文；调用龄 >10 次的结果 stub；
// 体积 >2000 token 且龄 >3 次的结果优先 stub；被 stub 调用的超长参数截前 400 字符。
// 纯函数、确定性（同链同策略同输出）、零模型调用、零 IO；只动 Tool part，不碰 thinking/text/summary/媒体。
data class PrunePolicy(
    val keepRecentCalls: Int = 5,
    val ageAfterCalls: Int = 10,
    val bigResultTokens: Int = 2_000,
    val bigAfterCalls: Int = 3,
    val argTruncateChars: Int = 2_000,
    val argKeepChars: Int = 400,
)

// 定位一条待清理的 Tool part（幂等；同一 part 重复 apply 不再变化）
data class PrunedEntry(val messageIndex: Int, val partIndex: Int)

// 清理计划：stubbedCalls = 本次清理的调用数；freedTokens = 估算释放量（≥0）
data class PrunePlan(
    val entries: List<PrunedEntry>,
    val stubbedCalls: Int,
    val freedTokens: Int,
)

object CompactionPrune {

    // 参数中段省略标记（与结果 stub 文案分离，便于回看）
    const val ARG_CUT_MARKER = " …[参数中段已省略]"

    // 结果 stub 固定文案（单测钉死；带体积信息，模型知道可以重跑工具取回数据）
    fun stubText(name: String, resultChars: Int, argChars: Int): String =
        "[旧工具输出已清理 | ${name.ifBlank { "tool" }} | 结果 $resultChars 字符 / 参数 $argChars 字符 | 需要数据时重新调用该工具]"

    // 生成清理计划：按链上 Tool part 出现顺序计算「龄」，从最新往回数。
    // 只清发送窗口（最新摘要行起）——摘要行之前的历史不进请求，清了只虚增计数。
    fun plan(
        chain: List<ChatMessage>,
        pinnedIds: Set<String> = emptySet(),
        policy: PrunePolicy = PrunePolicy(),
    ): PrunePlan {
        val windowStart = com.mine.mio.core.domain.chat.ChainWindow.foldStartIndex(chain)
        val calls = ArrayList<Triple<Int, Int, ChatMessagePart.Tool>>()
        chain.forEachIndexed { messageIndex, message ->
            if (messageIndex < windowStart) return@forEachIndexed
            if (message.id in pinnedIds) return@forEachIndexed
            message.parts.forEachIndexed { partIndex, part ->
                if (part is ChatMessagePart.Tool && !part.running &&
                    (part.content.isNotBlank() || part.arguments.isNotBlank())
                ) {
                    calls += Triple(messageIndex, partIndex, part)
                }
            }
        }
        if (calls.isEmpty()) return PrunePlan(emptyList(), 0, 0)
        val entries = ArrayList<PrunedEntry>()
        var freed = 0
        calls.forEachIndexed { callIndex, (messageIndex, partIndex, part) ->
            val age = calls.lastIndex - callIndex
            if (age < policy.keepRecentCalls) return@forEachIndexed
            val resultTokens = CompressionBudget.estimateTokens(part.content)
            val shrinkable = age > policy.ageAfterCalls ||
                (resultTokens > policy.bigResultTokens && age > policy.bigAfterCalls)
            if (!shrinkable) return@forEachIndexed
            val stubArgs = truncatedArguments(part.arguments, policy)
            // 净收益守卫：stub 文案比原文还长时不动（小结果的 stub 会反向膨胀上下文）
            val before = CompressionBudget.estimateTokens(part.content) + CompressionBudget.estimateTokens(part.arguments)
            val after = CompressionBudget.estimateTokens(stubText(part.name, part.content.length, part.arguments.length)) +
                CompressionBudget.estimateTokens(stubArgs)
            if (after >= before) return@forEachIndexed
            entries += PrunedEntry(messageIndex, partIndex)
            freed += before - after
        }
        return PrunePlan(entries = entries, stubbedCalls = entries.size, freedTokens = freed)
    }

    // 应用计划：只替换 Tool part 的 content/arguments；id / 类型 / name / toolCallId / running 全部保留
    fun apply(
        chain: List<ChatMessage>,
        plan: PrunePlan,
        policy: PrunePolicy = PrunePolicy(),
    ): List<ChatMessage> {
        if (plan.entries.isEmpty()) return chain
        val byMessage = plan.entries.groupBy { it.messageIndex }
        return chain.mapIndexed { messageIndex, message ->
            val targets = byMessage[messageIndex] ?: return@mapIndexed message
            val partIndexes = targets.mapTo(HashSet()) { it.partIndex }
            message.copy(
                parts = message.parts.mapIndexed { partIndex, part ->
                    if (partIndex !in partIndexes || part !is ChatMessagePart.Tool) part
                    else part.copy(
                        content = stubText(part.name, part.content.length, part.arguments.length),
                        arguments = truncatedArguments(part.arguments, policy),
                    )
                },
            )
        }
    }

    // 摘要前折叠区预处理（只动待压缩的前 60% 副本，绝不碰后 40% 保留段与数据库原文）：
    // 把待折叠区里的冗长工具输出精简为简短事实占位（保留工具名与截断入参），避免大输出撑爆摘要模型上下文。
    fun pruneFoldedForSummary(
        folded: List<ChatMessage>,
        resultMaxChars: Int = FOLDED_TOOL_RESULT_KEEP_CHARS,
        argMaxChars: Int = FOLDED_TOOL_ARG_KEEP_CHARS,
    ): List<ChatMessage> {
        if (folded.isEmpty()) return folded
        return folded.map { message ->
            if (message.parts.none { it is ChatMessagePart.Tool }) return@map message
            message.copy(
                parts = message.parts.map { part ->
                    if (part !is ChatMessagePart.Tool) return@map part
                    val nextArgs = if (part.arguments.length > argMaxChars) {
                        part.arguments.take(argMaxChars) + ARG_CUT_MARKER
                    } else {
                        part.arguments
                    }
                    val nextContent = if (part.content.length > resultMaxChars) {
                        val stub = stubText(part.name, part.content.length, part.arguments.length)
                        if (stub.length < part.content.length) stub else part.content
                    } else {
                        part.content
                    }
                    if (nextArgs == part.arguments && nextContent == part.content) part
                    else part.copy(arguments = nextArgs, content = nextContent)
                },
            )
        }
    }

    private const val FOLDED_TOOL_RESULT_KEEP_CHARS = 600
    private const val FOLDED_TOOL_ARG_KEEP_CHARS = 300

    private fun truncatedArguments(arguments: String, policy: PrunePolicy): String =
        if (arguments.length > policy.argTruncateChars) {
            arguments.take(policy.argKeepChars) + ARG_CUT_MARKER
        } else {
            arguments
        }
}
