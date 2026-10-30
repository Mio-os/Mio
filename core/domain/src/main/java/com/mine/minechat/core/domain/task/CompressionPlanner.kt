package com.mine.minechat.core.domain.task

import com.mine.minechat.core.domain.chat.ChainWindow
import com.mine.minechat.core.model.COMPRESS_RATIO_MAX
import com.mine.minechat.core.model.COMPRESS_RATIO_MIN
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatRole

/** 压缩决策的全部输入（从会话 `SessionConfig` 摘出，纯函数不依赖配置对象；无会话才回退助手）。 */
data class CompressConfig(
    /** 压缩模型库主键，必须取自 `TaskModelResolver.compressModelId(...)`；`""` = 未配置。 */
    val modelId: String,
    /**
     * **触发线分母** = 聊天模型（`Assistant.modelId` 那行）的上下文窗口，必须取自
     * `TaskModelResolver.chatWindowTokens(...)`；`0` = 压缩不可用。
     * 不是压缩模型的窗口（二者常差十倍）。
     */
    val windowTokens: Int,
    /** 触发比例（窗口的百分之几）：0 = 关闭自动（[COMPRESS_TRIGGER_PERCENT_OFF]）。原样摘入，不在此夹范围。 */
    val triggerPercent: Int,
    /** 保留比例（**实际上下文**的百分之几）：保留段 token = `本次实际上下文 × 本值%`。 */
    val keepPercent: Int,
    /** **压缩比**：`折叠区 ÷ 本值 = 摘要目标`。原样摘入，生效值经 [CompressionPlanner.effectiveRatio]。 */
    val ratio: Int,
)

/**
 * 折叠规划器：**纯函数**，历史 + 预算 → 折叠边界。
 *
 * 所有门禁收在 [decide] 一处，调用方拿不到 [FoldPlan] 就压不了，无从漏判。
 * [Trigger.Manual] 只豁免「自动档开关 + 越线」；其余门禁照旧全拦。
 *
 * 判定顺序是契约：先算边界 → 再**对齐** → 最后判门禁 ③④。
 * 顺序反了会漏判：对齐会把边界前移、折叠区缩小，可能从「有真消息」缩成「没有」。
 */
object CompressionPlanner {

    /**
     * `值 × 百分比 / 100`。乘法在前：先整除会在大窗口上丢精度（`128001 → 1280 × 75` 少 75）。
     * 量级安全：2M × 99 ≈ 2×10⁸ < `Int.MAX_VALUE`。
     */
    fun rulerTokens(value: Int, percent: Int): Int = value * percent / 100

    /**
     * 一次判定。
     * [chain] = **完整链**（含已被折叠的老行，函数自己按 [ChainWindow] 找折叠缝）；
     * [budgetTokens] = [CompressionBudget.historyTokens] 的结果（手动档也要传：口径只有一处）。
     */
    fun decide(
        chain: List<ChatMessage>,
        config: CompressConfig,
        trigger: Trigger,
        budgetTokens: Int,
    ): Decision {
        if (config.modelId.isBlank()) return Decision.Skip(SkipReason.ModelNotConfigured)
        if (config.windowTokens <= 0) return Decision.Skip(SkipReason.WindowNotConfigured)

        val line = rulerTokens(config.windowTokens, config.triggerPercent)
        if (trigger == Trigger.Auto) {
            if (config.triggerPercent <= 0) return Decision.Skip(SkipReason.AutoOff)
            if (budgetTokens <= line) return Decision.Skip(SkipReason.BelowThreshold)
        }

        val foldStart = ChainWindow.foldStartIndex(chain)
        // 保留预算的分母是本次实际上下文，不是窗口
        val keepBudget = rulerTokens(budgetTokens, config.keepPercent)
        val keptStart = keepStartIndex(chain, keepBudget, foldStart)
        val boundary = alignFoldStart(chain, keptStart, floor = foldStart)
        val folded = chain.subList(foldStart, boundary)

        // 门禁 ③：折叠区里必须有真消息（只折上一条摘要 = 摘要压摘要）
        if (folded.none { !isSummary(it) }) return Decision.Skip(SkipReason.NothingToFold)

        // 门禁 ④：压后估算 ≤ 上限（自动档 = 触发线 / 手动档 = 压前估算）。
        // 摘要目标与引擎 `{{target_tokens}}` 必须是同一个数（见 FoldPlan.targetTokens）。
        val foldedTokens = CompressionBudget.estimateMessagesTokens(folded)
        val targetTokens = targetTokensFor(config.ratio, foldedTokens)
        val postEstimate = budgetTokens - foldedTokens + targetTokens
        val limit = if (trigger == Trigger.Auto) line else budgetTokens
        if (postEstimate > limit) return Decision.Skip(SkipReason.FoldNotWorthIt)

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

    /** 压缩比生效值：夹进 `[COMPRESS_RATIO_MIN, COMPRESS_RATIO_MAX]`（下限 = 最保守的压缩）。 */
    fun effectiveRatio(configured: Int): Int =
        configured.coerceIn(COMPRESS_RATIO_MIN, COMPRESS_RATIO_MAX)

    /**
     * 下发给引擎的摘要目标 = `折叠区 ÷ 生效压缩比`，向上取整。
     * 压缩比是「几比一」而非 token 数，因此与窗口大小无关。
     * 空折叠区 ⇒ 0（由门禁 ③ 先拦下）。
     */
    fun targetTokensFor(ratio: Int, foldedTokens: Int): Int {
        if (foldedTokens <= 0) return 0
        val r = effectiveRatio(ratio)
        return (foldedTokens + r - 1) / r
    }

    /**
     * 保留边界 = 自链尾向前累加，取**离 [keepBudgetTokens] 最近**的那一侧。
     *
     * 越过预算时比较「加」与「不加」的偏差，取更近者；相等时取「不加」（多腾空间）。
     * 不变量：① 链尾那条无条件进保留段（否则整段折光、每轮重压）；② 摘要行一并计入；
     * ③ 扫到折叠缝仍不够 ⇒ 返回 [foldStartIndex]（折叠区为空，门禁 ③ 拦下）。
     *
     * 该边界不保证落在真消息上（可能停在最新摘要行之后一位）⇒ 门禁 ③ 必须留着。
     */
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

    /**
     * 把落点回退到安全边界：
     *
     * | 若落点那条消息… | 则把落点往前推到… |
     * |---|---|
     * | 含**已执行**的 tool（`content` 非空） | 最近一条含**未执行** tool call 的消息 |
     * | 含**未执行**的 tool call（`content` 空） | 最近的 user 消息 |
     *
     * 两条不变量：① **只向前**（下标只减不增）；② 只看 `[floor, 落点]` 区间（尾巴变长不影响已定边界）。
     *
     * 规则 1 在正常链上近乎空转：MineChat 的 tool call 与结果同处一条 assistant 消息的一个 `Tool` part
     * （`arguments` + `content`），天然拆不散；只有「未执行就落库」的残轮才会命中。
     *
     * [floor] = 折叠缝：缝之前的内容已在上一条摘要里，再折一遍 = 同一段历史被表示两次。
     */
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

    /**
     * 分块：单块 ≤ [maxPerChunk] 条，二分递归对半切，顺序稳定。
     * 产出仍是**一条**摘要行——多块结果按序拼成一段文本，不各自落一条消息。
     */
    fun chunks(
        messages: List<ChatMessage>,
        maxPerChunk: Int = TaskDefinitions.COMPRESS_CHUNK_MAX_MESSAGES,
    ): List<List<ChatMessage>> {
        if (messages.isEmpty()) return emptyList()
        if (maxPerChunk <= 0 || messages.size <= maxPerChunk) return listOf(messages)
        val mid = messages.size / 2
        return chunks(messages.subList(0, mid), maxPerChunk) + chunks(messages.subList(mid, messages.size), maxPerChunk)
    }

    /**
     * 每块摘要目标 = `max(总目标 / 块数, 下限)`，使总摘要大体不随块数膨胀。
     * 块数多到让下限生效时总目标会轻微膨胀（下限护栏的代价）。
     */
    fun chunkTargetTokens(
        chunkCount: Int,
        totalTarget: Int = TaskDefinitions.SUMMARY_TARGET_TOKENS,
    ): Int =
        if (chunkCount <= 0) totalTarget
        else maxOf(totalTarget / chunkCount, TaskDefinitions.COMPRESS_CHUNK_MIN_TARGET_TOKENS)

    /** 摘要行判定（与 [ChainWindow] 同一判别式：含 `Summary` part 即摘要行）。 */
    fun isSummary(message: ChatMessage): Boolean = message.parts.any { it is ChatMessagePart.Summary }

    private fun toolsOf(message: ChatMessage): List<ChatMessagePart.Tool> =
        message.parts.filterIsInstance<ChatMessagePart.Tool>()
}