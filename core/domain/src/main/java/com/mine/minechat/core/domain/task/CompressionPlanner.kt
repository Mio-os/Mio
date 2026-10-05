package com.mine.minechat.core.domain.task

import com.mine.minechat.core.domain.chat.ChainWindow
import com.mine.minechat.core.model.COMPRESS_TARGET_TOKENS_MAX
import com.mine.minechat.core.model.COMPRESS_TARGET_TOKENS_MIN
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatRole

/** 触发来源（§5.1 自动 / §5.2 手动）：两者差别**只在门禁**，折叠边界 / 保留口径 / 分块链路完全共用。 */
enum class Trigger { Auto, Manual }

/** 「不动手」的原因（[Decision.Skip] 的载荷；面向日志与阶段 4 的可读提示，不是给用户看的长文案）。 */
enum class SkipReason {
    /** 自动档未开启（`compressTriggerPercent == 0`；默认档 = 关闭，用户显式开启才自动压）。 */
    AutoOff,

    /** 压缩模型未配置（`TaskModelResolver` 解析为 `""`）——手动与自动**都拦**。 */
    ModelNotConfigured,

    /**
     * **分母未配置**：聊天模型没填上下文窗口（`TaskModelResolver.chatWindowTokens` = 0）——
     * 手动与自动**都拦**（保留段 = 窗口 × Y%，没有分母就算不出保留段，方案 D1）。
     */
    WindowNotConfigured,

    /** 历史预算还没越过触发线（窗口 × X%）：越线才动作一次，之后连续多轮纹丝不动（滞回）。 */
    BelowThreshold,

    /**
     * 折叠区里没有真消息——再压就只剩「摘要在摘要自己」，每轮一个新摘要行、白烧调用。
     * ⚠ 新口径（token 累加）下本形态**真可达**：累加可能恰好停在最新摘要行之后一位（方案 §3.3 ⚠）。
     */
    NothingToFold,

    /**
     * **折了不值得**（门禁 ④，方案 §3.3）：压后估算 `= 压前估算 − 折叠区 + 摘要目标 > 上限`
     * （自动档上限 = **触发线** / 手动档上限 = **压前估算**）⇒ 降不到线以下（下一轮立刻又越线 = 每轮压的退化），
     * 或折出来的比摘要目标还小（把它压长）。本条**吸收**旧门禁 ① 的一半与旧门禁 ② 的全部。
     */
    FoldNotWorthIt,
}

/**
 * 折叠计划（[Decision.Compress] 的载荷）：边界 + 保留段 + 模型**一次算齐**交给调用方，
 * 免得阶段 4 的钩子自己再切一遍下标（下标算术散在调用点是这类功能出 off-by-one 的固定套路）。
 */
data class FoldPlan(
    /** 待折叠区间（**含上一条摘要**，若有——套娃压缩要把它一起吸收）：首 = [foldedFromId]、末 = [foldedToId]。 */
    val foldedMessages: List<ChatMessage>,
    val foldedFromId: String,
    val foldedToId: String,
    /** 保留段（链尾最近若干条 = token 累加攒够「窗口 × Y%」为止，及它们之后的一切）= 压缩后照常发送的部分；摘要行插在本段之前。 */
    val keepMessages: List<ChatMessage>,
    /** 经 `TaskModelResolver` 解析出的压缩模型**库主键**（恒非空；落摘要行与发请求都用它）。 */
    val modelId: String,
    /**
     * **已生效**的摘要目标 token（[CompressionPlanner.effectiveTargetTokens] 的结果，恒落区间内）。
     * 由 [decide] 一次算齐随计划下发：门禁 ④ 用的加数与提示词里 `{{target_tokens}}` 填的数**必须是同一个**，
     * 分两处各算一遍 = 「按 1k 判定却按 800 压」这类静默不一致的固定套路。
     */
    val targetTokens: Int,
) {
    /**
     * 把落库后的 [summary] 行接回 [chain] 的折叠缝上 —— 返回的是**内存版的那条链**，
     * 与 DB 里压缩后的链逐条同形（`chain[0..foldedToId] + 摘要 + 保留段`）：
     * 阶段 4 的发送钩子拿它当本轮的 `history`（prompt 侧再经 `ChainWindow.promptWindow` 取窗口）。
     *
     * 保留段起点由 `chain.size - keepMessages.size` 反推——[CompressionPlanner] 剖出的保留段**恒是链尾**，
     * 且**断言**接缝左侧正是 [foldedToId]：接错位置 = 摘要与它表示的那段历史错位，而且**不报错**。
     * （调用方把「判定用的那条链」原样交回来即可，别自己再切一遍下标。）
     */
    fun applyTo(chain: List<ChatMessage>, summary: ChatMessage): List<ChatMessage> {
        val boundary = chain.size - keepMessages.size
        val seam = chain.getOrNull(boundary - 1)?.id
        require(seam == foldedToId) { "折叠计划与链不匹配：接缝左侧应为 $foldedToId，实为 $seam" }
        return chain.subList(0, boundary) + summary + chain.subList(boundary, chain.size)
    }
}

/** 压缩决策的全部输入（从 `Assistant` 摘出来，纯函数不依赖整个助手对象）。 */
data class CompressConfig(
    /** 压缩模型库主键，**必须**取自 `TaskModelResolver.compressModelId(...)`；`""` = 未配置。 */
    val modelId: String,
    /**
     * **分母** = 聊天模型（`Assistant.modelId` 那行）的上下文窗口 token 数，**必须**取自
     * `TaskModelResolver.chatWindowTokens(...)`。`0` = 未填 ⇒ 压缩整体不可用（手动与自动都拦，方案 D1）。
     * ⚠ 不是压缩模型的窗口：二者常差十倍（200k 聊天 + 4k 压缩是最常见组合）。
     */
    val windowTokens: Int,
    /**
     * 触发比例（窗口的百分之几）：0 = 关闭自动（[COMPRESS_TRIGGER_PERCENT_OFF]）。
     * **原样**摘来不在调用点夹范围（与 [targetTokens] 同规矩：口径只在一处）。
     */
    val triggerPercent: Int,
    /** 保留比例（窗口的百分之几，[COMPRESS_KEEP_PERCENT_MIN]..[COMPRESS_KEEP_PERCENT_MAX]）：保留段的 token 预算。 */
    val keepPercent: Int,
    /**
     * 摘要目标 token（§7.1）：**原样**从 `Assistant.compressTargetTokens` 摘来，不在调用点夹范围——
     * 生效值一律经 [CompressionPlanner.effectiveTargetTokens] 解析（口径只有一处，调用点夹一遍就有一处漏夹）。
     */
    val targetTokens: Int,
)

/** 一次判定：要么给出计划，要么给出不动手的理由（不存在「计划不完整」的中间态）。 */
sealed interface Decision {
    data class Skip(val reason: SkipReason) : Decision
    data class Compress(val plan: FoldPlan) : Decision
}

/**
 * 折叠规划器（2026-09-27 阶段 3；**2026-09-29 判定口径重写为「按模型上下文窗口百分比」** → `design/功能/自动压缩/方案.md` §3.3）：
 * **纯函数**，历史 + 预算 → 折叠边界。
 *
 * 为什么不把门禁散给调用点：判定虽从 5 条收到 4 条，任何一处漏判都会把滞回退化成「每轮压缩」
 * （旧方案 §5.1 已否决的滑动窗口反模式，正是靠这些门禁从后门溜回来的）。
 * ⇒ 收成 [decide] 一个函数返回 sealed [Decision]，**调用方无从漏判**（拿不到 plan 就压不了）。
 *
 * [Trigger.Manual] 的豁免范围（**2026-09-29 收窄**）：只豁免「自动档开关 + 越线」那一条；
 * 「未配压缩模型」「**未配分母（窗口）**」「折叠区无真消息」「折了不值得」四条**照旧全拦**。
 * 旧口径下手动档豁免的门禁 ② 被门禁 ④ 吸收——手动档 `压后 ≤ 压前估算 ⇔ 折叠区 ≥ 摘要目标`
 * ⇒ 折叠区比摘要还小的情形手动也拒绝，换来「手动绝不把它压大」这条更硬的性质（方案 §5.5）。
 *
 * ⚠ **判定顺序是契约**：先算边界 → 先**对齐**（§5.3 只向前回退）→ 再判门禁 ③④。
 * 顺序反了会漏判：对齐会把边界往前挪、折叠区随之缩小，可能从「有真消息」缩成「没有」。
 *
 * ⚠ 旧「上闸 token / 下闸条数」的**量纲不一致**（压到 N 条不保证压到阈值以下 ⇒ 每轮压）已随本次重写消失：
 * 触发线与保留预算**共用一把尺子** [rulerTokens]（都是「窗口的百分之几」）。
 */
object CompressionPlanner {

    /**
     * 窗口的百分之几 —— **X%（触发线）与 Y%（保留预算）共用的唯一算术入口**（方案 §3.3）。
     * 乘法在前：`window * percent / 100` 先整除会在大窗口上丢精度（`128001 → 1280 * 75` 少 75）。
     * 量级安全：窗口 ≤ 2M × percent ≤ 99 ≈ 2×10⁸ < `Int.MAX_VALUE`。
     */
    fun rulerTokens(windowTokens: Int, percent: Int): Int = windowTokens * percent / 100

    /**
     * 一次判定（见类 KDoc 的顺序契约）。
     * [chain] = **完整链**（含已被折叠的老行，函数自己按 [ChainWindow] 找折叠缝）；
     * [budgetTokens] = [CompressionBudget.historyTokens] 的结果（手动档也用不上一律要传：口径只有一处，别让它可选）。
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
        val keptStart = keepStartIndex(chain, rulerTokens(config.windowTokens, config.keepPercent), foldStart)
        val boundary = alignFoldStart(chain, keptStart, floor = foldStart)
        val folded = chain.subList(foldStart, boundary)

        // 门禁 ③：折叠区里必须有真消息（只折上一条摘要 = 要消灭的反模式；新口径下真可达，见 SkipReason）
        if (folded.none { !isSummary(it) }) return Decision.Skip(SkipReason.NothingToFold)

        // 门禁 ④：压后估算 ≤ 上限（自动档 = 触发线 / 手动档 = 压前估算）——降不到线下或把它压长都不动手
        val targetTokens = effectiveTargetTokens(config.targetTokens)
        val postEstimate = budgetTokens - CompressionBudget.estimateMessagesTokens(folded) + targetTokens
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

    /**
     * 摘要目标 token 的**生效值**（唯一口径，UI 与引擎共用）：
     * ≤0（老库/异常值 = 未配置）回落默认档 [TaskDefinitions.SUMMARY_TARGET_TOKENS]；
     * 越界则夹进 `[COMPRESS_TARGET_TOKENS_MIN, COMPRESS_TARGET_TOKENS_MAX]`。
     *
     * 为什么夹而不是回落：配 199 就跳回 1000 = 一 token 之差换五倍摘要，用户无从理解；
     * 夹住则是「你能配的最小值就是 200」。回落只留给**没配过**的情形（0），那时默认档才是用户的预期。
     */
    fun effectiveTargetTokens(configured: Int): Int =
        if (configured <= 0) TaskDefinitions.SUMMARY_TARGET_TOKENS
        else configured.coerceIn(COMPRESS_TARGET_TOKENS_MIN, COMPRESS_TARGET_TOKENS_MAX)

    /**
     * 保留边界 = 自链尾向前累加 [CompressionBudget.estimateMessagesTokens]，累到 ≥ [keepBudgetTokens] 就停在**那条** ⇒ 返回它的下标。
     * 口径变更（旧为「倒着数真消息且摘要行不计入」）：**摘要行一并计入**——它同样占 prompt 长度，token 尺子下没有「不算」的理由。
     * ⚠ 不过缝那条摘要自己的 token **不进任何边界结果**（窗口内唯一那条摘要恒在缝上，而 `i > foldStartIndex` 守卫
     * 使它永不做边界）⇒ 在本函数上「计入」与「不计入」**不可区分**；留「计入」只因它语义正确，别为这条写用例。
     * 链尾那条**无条件进保留段**（预算小到 0 也一样）：Y% 小到极限 = 「保最后一条」，不会出现「整段折光、每轮重压」
     * （旧 `keepCount` 下限 1 的同一条护栏，UI 另有 `COMPRESS_KEEP_PERCENT_MIN` 拦）。
     * 扫到折叠缝仍不够 ⇒ 返回 [foldStartIndex] = 折叠区为空（门禁 ③ 拦下）。
     *
     * ⚠ 这条边界**不再保证落在真消息上**（token 累加可能恰好停在最新摘要行之后一位）⇒
     * 折叠区 = `[上一条摘要]` 这一形态从此**真可达**，门禁 ③ 必须留着（旧口径下它构造不出来，见类 KDoc）。
     */
    fun keepStartIndex(chain: List<ChatMessage>, keepBudgetTokens: Int, foldStartIndex: Int): Int {
        var acc = 0
        var i = chain.lastIndex
        while (i >= foldStartIndex) {
            acc += CompressionBudget.estimateMessagesTokens(listOf(chain[i]))
            if (acc >= keepBudgetTokens && i > foldStartIndex) return i
            i--
        }
        return foldStartIndex
    }

    /**
     * 把落点回退到安全边界（§5.3 两条对齐规则，逐条对齐参照实现 `alignContextStart`）：
     *
     * | 若落点那条消息… | 则把落点往前推到… |
     * |---|---|
     * | 含**已执行**的 tool（`content` 非空） | 最近一条含**未执行** tool call 的消息 |
     * | 含**未执行**的 tool call（`content` 空） | 最近的 user 消息 |
     *
     * 两条不变量（单测钉死）：① **只向前**（下标只减不增）⇒ 不破坏「保留最近 N 条」的下界；
     * ② **只看 `[floor, 落点]` 区间** ⇒ 追加新消息时结果稳定（尾巴变长不会让已定边界漂移）。
     *
     * ⚠ 对我们，规则 1 在正常链上**近乎空转**：MineChat 的 tool call 与它的结果同处
     * **一条** assistant 消息里的一个 `Tool` part（`arguments` + `content`），天然拆不散；
     * 只有链上留下「未执行就落库」的残轮时才会命中。保留它 = ①对这一条可与 MR 逐行核对
     * ②残轮存在时行为与 MR 一致。规则 2 才是常命中那条（落点撞上残轮/未回填的工具调用 ⇒ 拉到它前面的 user 消息）。
     *
     * [floor] = 折叠缝（不可越过的下界）：缝之前的内容已经在**上一条摘要**里了，再折一遍 = 同一段历史被表示两次。
     */
    fun alignFoldStart(chain: List<ChatMessage>, boundary: Int, floor: Int = 0): Int {
        var idx = boundary.coerceIn(floor, chain.size)
        val visited = mutableSetOf<Int>()
        var adjust = true
        while (adjust && idx > floor) {
            adjust = false
            if (!visited.add(idx)) break   // 防死循环（对齐 MR）

            if (toolsOf(chain[idx]).any { it.content.isNotBlank() }) {
                for (i in idx - 1 downTo floor) {
                    if (toolsOf(chain[i]).any { it.content.isBlank() }) {
                        idx = i
                        adjust = true
                        break
                    }
                }
            }

            // ⚠ 重读当前落点：MR 原版在规则 1 挪动之后仍用**挪动前**的消息判规则 2。
            // 「落点那条消息」指的永远是当前落点；两者只差迭代次数，正常链上结论相同（死循环守卫两侧都有）。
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
     * 分块（§7.2）：单块 ≤ [maxPerChunk] 条，**二分递归**对半切（对齐参照实现 `splitMessages`），顺序稳定。
     * 产出仍是**一条**摘要行（§7.2 ⚠）——多块结果按序拼成一段文本，调用方按序拼接，不各自落一条消息。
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
     * 每块摘要目标（§7.1：`max(总目标 / 块数, 200)`）⇒ 总摘要**大体**不随块数膨胀。
     *
     * [totalTarget] = [FoldPlan.targetTokens]（生效后的助手级配置），默认参数只服务单测与「没配置」的兜底。
     *
     * ⚠ 算术注（方案 §7.1 那句「总摘要 ≤ 总目标」有边界，此处如实记下）：`总目标 / 块数 ≥ 200` 时成立；
     * 块数多到让下限 200 生效时，总目标随块数轻微膨胀（默认 1000 下 6 块 = 1200）。这是下限护栏的代价，一期接受：
     * 256 条/块 ⇒ 6 块 = 1500+ 条历史，此时多出的 200 token 无关痛痒。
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