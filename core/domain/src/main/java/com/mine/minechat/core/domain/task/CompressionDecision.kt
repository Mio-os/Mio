package com.mine.minechat.core.domain.task

import com.mine.minechat.core.model.ChatMessage

/**
 * 判定产物词汇表：触发来源 [Trigger]、「不动手」的理由 [SkipReason]、
 * 折叠计划 [FoldPlan]、一次判定的两种落点 [Decision]。
 * 判定算术与门禁顺序在 [CompressionPlanner]；本册只有枚举与数据类。
 */

/** 触发来源：两者差别只在门禁，折叠边界 / 保留口径 / 分块链路完全共用。 */
enum class Trigger { Auto, Manual }

/** 「不动手」的原因（[Decision.Skip] 的载荷；面向日志与可读提示，不是给用户看的长文案）。 */
enum class SkipReason {
    /** 自动档未开启（`compressTriggerPercent == 0`，也是默认档）。 */
    AutoOff,

    /** 压缩模型未配置（`TaskModelResolver` 解析为 `""`）——手动与自动都拦。 */
    ModelNotConfigured,

    /** 触发线分母不可得：聊天模型行查不到（未选 / 已删）⇒ `chatWindowTokens` = 0。手动与自动都拦。 */
    WindowNotConfigured,

    /** 历史预算未越过触发线（窗口 × X%）：越线才动作一次，之后保持静止（滞回）。 */
    BelowThreshold,

    /** 折叠区里没有真消息——再压只剩「摘要压摘要」，每轮白烧一次调用。 */
    NothingToFold,

    /**
     * 压后估算 `= 压前 − 折叠区 + 摘要目标` 仍高于上限（自动档上限 = 触发线 / 手动档 = 压前估算）。
     * 即降不到线下，或折出来的比摘要目标还小（把它压长）。
     */
    FoldNotWorthIt,
}

/**
 * 折叠计划（[Decision.Compress] 的载荷）：边界 + 保留段 + 模型一次算齐交给调用方，
 * 避免调用点自行再切一遍下标（下标算术散在调用点是这类功能出 off-by-one 的固定来源）。
 */
data class FoldPlan(
    /** 待折叠区间（含上一条摘要，若有——套娃压缩要把它一起吸收）：首 = [foldedFromId]、末 = [foldedToId]。 */
    val foldedMessages: List<ChatMessage>,
    val foldedFromId: String,
    val foldedToId: String,
    /** 保留段（自链尾按 token 累加到保留预算的最近一侧及其后的一切）= 压缩后照常发送的部分；摘要行插在本段之前。 */
    val keepMessages: List<ChatMessage>,
    /** 经 `TaskModelResolver` 解析出的压缩模型库主键（恒非空；落摘要行与发请求都用它）。 */
    val modelId: String,
    /**
     * 已生效的摘要目标 token = `折叠区估算 ÷ 生效压缩比`。
     * 由 [CompressionPlanner.decide] 随计划下发：门禁 ④ 用的加数与提示词里 `{{target_tokens}}`
     * 填的数必须是同一个，分两处各算一遍会静默不一致。
     */
    val targetTokens: Int,
) {
    /**
     * 把落库后的 [summary] 行接回 [chain] 的折叠缝上，返回内存版的新链
     * （`chain[0..foldedToId] + 摘要 + 保留段`），与 DB 里压缩后的链逐条同形。
     *
     * 保留段起点由 `chain.size - keepMessages.size` 反推——[CompressionPlanner] 剖出的保留段恒是链尾，
     * 并断言接缝左侧正是 [foldedToId]：接错位置 = 摘要与它表示的历史错位，而且不报错。
     * 调用方把「判定用的那条链」原样交回来即可，别自己再切一遍下标。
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