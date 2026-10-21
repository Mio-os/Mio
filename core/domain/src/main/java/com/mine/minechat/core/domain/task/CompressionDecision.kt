package com.mine.minechat.core.domain.task

import com.mine.minechat.core.model.ChatMessage

/**
 * 判定产物词汇表：触发来源 [Trigger]、「不动手」的理由 [SkipReason]、
 * 折叠计划 [FoldPlan]、一次判定的两种落点 [Decision]。
 * 判定算术与门禁顺序在 [CompressionPlanner]；本册只有枚举与数据类。
 */

/** 触发来源（§5.1 自动 / §5.2 手动）：两者差别**只在门禁**，折叠边界 / 保留口径 / 分块链路完全共用。 */
enum class Trigger { Auto, Manual }

/** 「不动手」的原因（[Decision.Skip] 的载荷；面向日志与阶段 4 的可读提示，不是给用户看的长文案）。 */
enum class SkipReason {
    /** 自动档未开启（`compressTriggerPercent == 0`；默认档 = 关闭，用户显式开启才自动压）。 */
    AutoOff,

    /** 压缩模型未配置（`TaskModelResolver` 解析为 `""`）——手动与自动**都拦**。 */
    ModelNotConfigured,

    /**
     * **分母不可得**：聊天模型行查不到（未选 / 已删）⇒ `TaskModelResolver.chatWindowTokens` = 0——
     * 手动与自动**都拦**（保留段 = 窗口 × Y%，没有分母就算不出保留段，方案 D1）。
     * ⚠ 模型存在但未手填窗口不再是本原因：那时按默认 262000 参与计算。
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
     * 由 [CompressionPlanner.decide] 一次算齐随计划下发：门禁 ④ 用的加数与提示词里 `{{target_tokens}}` 填的数**必须是同一个**，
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

/** 一次判定：要么给出计划，要么给出不动手的理由（不存在「计划不完整」的中间态）。 */
sealed interface Decision {
    data class Skip(val reason: SkipReason) : Decision
    data class Compress(val plan: FoldPlan) : Decision
}