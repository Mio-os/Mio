package com.mine.mio.core.domain.task

import com.mine.mio.core.domain.chat.ChainWindow
import com.mine.mio.core.model.COMPRESS_RATIO_MAX
import com.mine.mio.core.model.COMPRESS_RATIO_MIN
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole

// 压缩决策的全部输入（从会话 SessionConfig 摘出，纯函数不依赖配置对象）
data class CompressConfig(
    // 压缩模型库主键；"" = 未配置
    val modelId: String,
    // 触发线分母 = 聊天模型的上下文窗口；0 = 压缩不可用
    val windowTokens: Int,
    // 触发比例（窗口的百分之几）：0 = 关闭自动
    val triggerPercent: Int,
    // 保留比例（实际上下文的百分之几）
    val keepPercent: Int,
    // 压缩比：折叠区 ÷ 本值 = 摘要目标
    val ratio: Int,
)

// 折叠规划器：纯函数，历史 + 预算 → 折叠边界；所有门禁收在 decide 一处
object CompressionPlanner {

    // 有效上下文防腐软顶（400K tokens）：基于 Context Rot / RULER / NoLiMa 实证，
    // 标称 1M+ 窗口在 400K 后注意力退化，统一以 min(window, 400K) 作为 L2/L3 触发分母。
    const val EFFECTIVE_CONTEXT_CEILING_TOKENS = 400_000

    fun effectiveWindowTokens(windowTokens: Int): Int =
        if (windowTokens <= 0) 0 else minOf(windowTokens, EFFECTIVE_CONTEXT_CEILING_TOKENS)

    // 值 × 百分比 / 100，乘法在前避免整除丢精度
    fun rulerTokens(value: Int, percent: Int): Int = (value.toLong() * percent.toLong() / 100L).toInt()

    // 一次判定：chain = 完整链，函数自己找折叠缝；budgetTokens = CompressionBudget.historyTokens 的结果；
    // pinnedMessageIds = 被无损上下文视图钉选保护的消息 ID（折叠边界收缩至首个钉选消息之前，不吞掉关键约束）。
    fun decide(
        chain: List<ChatMessage>,
        config: CompressConfig,
        trigger: Trigger,
        budgetTokens: Int,
        pinnedMessageIds: Set<String> = emptySet(),
    ): Decision {
        if (config.modelId.isBlank()) return Decision.Skip(SkipReason.ModelNotConfigured)
        if (config.windowTokens <= 0) return Decision.Skip(SkipReason.WindowNotConfigured)

        val effectiveWindow = effectiveWindowTokens(config.windowTokens)
        val line = rulerTokens(effectiveWindow, config.triggerPercent)
        if (trigger == Trigger.Auto) {
            if (config.triggerPercent <= 0) return Decision.Skip(SkipReason.AutoOff)
            if (budgetTokens <= line) return Decision.Skip(SkipReason.BelowThreshold)
        }

        val foldStart = ChainWindow.foldStartIndex(chain)
        var boundary = resolveBoundary(chain, foldStart, rulerTokens(budgetTokens, config.keepPercent), pinnedMessageIds)
        // 若实测锚点含大体积系统提示/工具定义，导致按 budgetTokens 算出的保留预算吃光整个窗口，
        // 则回退以当前窗口内消息实际估算为分母重新划界，避免明明有多轮对话却误判 NothingToFold。
        if (chain.subList(foldStart, boundary).none { !isSummary(it) }) {
            val windowMsgEstimate = CompressionBudget.estimateMessagesTokens(chain.subList(foldStart, chain.size))
            if (windowMsgEstimate in 1 until budgetTokens) {
                boundary = resolveBoundary(chain, foldStart, rulerTokens(windowMsgEstimate, config.keepPercent), pinnedMessageIds)
            }
        }
        val folded = chain.subList(foldStart, boundary)

        // 门禁 ③：折叠区里必须有真消息（只折上一条摘要 = 摘要压摘要）
        if (folded.none { !isSummary(it) }) return Decision.Skip(SkipReason.NothingToFold)

        // 门禁 ④：折叠摘要目标必须严格小于折叠区本身（只要真能压短就允许压，不因链尾单条大消息而憋死整场会话）。
        // 摘要目标与引擎 `{{target_tokens}}` 必须是同一个数（见 FoldPlan.targetTokens）。
        val foldedTokens = CompressionBudget.estimateMessagesTokens(folded)
        val targetTokens = targetTokensFor(config.ratio, foldedTokens)
        if (foldedTokens <= targetTokens) return Decision.Skip(SkipReason.FoldNotWorthIt)

        return Decision.Compress(
            FoldPlan(
                foldedMessages = folded.toList(),
                foldedFromId = folded.first().id,
                foldedToId = folded.last().id,
                keepMessages = chain.subList(boundary, chain.size).toList(),
                modelId = config.modelId,
                targetTokens = targetTokens,
            ),
        )
    }

    // 压缩比生效值：夹进 [COMPRESS_RATIO_MIN, COMPRESS_RATIO_MAX]
    fun effectiveRatio(configured: Int): Int =
        configured.coerceIn(COMPRESS_RATIO_MIN, COMPRESS_RATIO_MAX)

    // 下发给引擎的摘要目标 = 折叠区 ÷ 生效压缩比，向上取整
    fun targetTokensFor(ratio: Int, foldedTokens: Int): Int {
        if (foldedTokens <= 0) return 0
        val r = effectiveRatio(ratio)
        return (foldedTokens + r - 1) / r
    }

    // 保留边界 = 自链尾向前累加，取离预算最近的一侧；链尾无条件进保留段，不够则返回折叠缝
    fun keepStartIndex(chain: List<ChatMessage>, keepBudgetTokens: Int, foldStartIndex: Int): Int {
        if (chain.isEmpty()) return foldStartIndex
        val last = chain.lastIndex
        if (last <= foldStartIndex) return foldStartIndex
        var acc = CompressionBudget.estimateMessagesTokens(listOf(chain[last]))
        var i = last - 1
        while (i > foldStartIndex) {
            val next = CompressionBudget.estimateMessagesTokens(listOf(chain[i]))
            if (acc + next >= keepBudgetTokens) {
                val keepIt = kotlin.math.abs(acc + next - keepBudgetTokens) <
                    kotlin.math.abs(acc - keepBudgetTokens)
                return if (keepIt) i else i + 1
            }
            acc += next
            i--
        }
        return foldStartIndex
    }

    // 把落点回退到安全边界：已执行 tool → 最近含未执行 tool call 的消息；未执行 tool call → 最近 user 消息；只向前、只看 [floor, 落点] 区间
    fun alignFoldStart(chain: List<ChatMessage>, boundary: Int, floor: Int = 0): Int {
        var idx = boundary.coerceIn(floor, chain.size)
        val visited = mutableSetOf<Int>()
        var adjust = true
        while (adjust && idx > floor) {
            adjust = false
            if (!visited.add(idx)) break   // 防死循环

            if (toolsOf(chain[idx]).any { it.content.isNotBlank() }) {
                for (i in idx - 1 downTo floor) {
                    if (toolsOf(chain[i]).any { it.content.isBlank() }) {
                        idx = i
                        adjust = true
                        break
                    }
                }
            }

            // 重读当前落点：规则 1 挪动后，「落点那条消息」指移动后的那条
            if (toolsOf(chain[idx]).any { it.content.isBlank() }) {
                for (i in idx - 1 downTo floor) {
                    if (chain[i].role == ChatRole.User) {
                        idx = i
                        adjust = true
                        break
                    }
                }
            }
        }
        return idx
    }

    // 分块：单块 ≤ maxPerChunk 条，二分递归对半切，顺序稳定；产出仍是一条摘要行
    fun chunks(
        messages: List<ChatMessage>,
        maxPerChunk: Int = TaskDefinitions.COMPRESS_CHUNK_MAX_MESSAGES,
    ): List<List<ChatMessage>> {
        if (messages.isEmpty()) return emptyList()
        if (maxPerChunk <= 0 || messages.size <= maxPerChunk) return listOf(messages)
        val mid = messages.size / 2
        return chunks(messages.subList(0, mid), maxPerChunk) + chunks(messages.subList(mid, messages.size), maxPerChunk)
    }

    // 每块摘要目标 = max(总目标 / 块数, 下限)，使总摘要大体不随块数膨胀
    fun chunkTargetTokens(
        chunkCount: Int,
        totalTarget: Int = TaskDefinitions.SUMMARY_TARGET_TOKENS,
    ): Int =
        if (chunkCount <= 0) totalTarget
        else maxOf(totalTarget / chunkCount, TaskDefinitions.COMPRESS_CHUNK_MIN_TARGET_TOKENS)

    // 摘要行判定：含 Summary part 即摘要行
    fun isSummary(message: ChatMessage): Boolean = message.parts.any { it is ChatMessagePart.Summary }

    private fun resolveBoundary(
        chain: List<ChatMessage>,
        foldStart: Int,
        keepBudget: Int,
        pinnedMessageIds: Set<String>,
    ): Int {
        val keptStart = keepStartIndex(chain, keepBudget, foldStart)
        var boundary = alignFoldStart(chain, keptStart, floor = foldStart)
        if (pinnedMessageIds.isNotEmpty() && boundary > foldStart) {
            val firstPinned = (foldStart until boundary).firstOrNull { chain[it].id in pinnedMessageIds }
            if (firstPinned != null) {
                boundary = alignFoldStart(chain, firstPinned, floor = foldStart)
            }
        }
        return boundary
    }

    private fun toolsOf(message: ChatMessage): List<ChatMessagePart.Tool> =
        message.parts.filterIsInstance<ChatMessagePart.Tool>()
}