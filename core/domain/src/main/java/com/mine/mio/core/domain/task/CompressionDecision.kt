package com.mine.mio.core.domain.task

import com.mine.mio.core.model.ChatMessage

// 判定产物词汇表：触发来源、跳过理由、折叠计划与一次判定的落点

// 触发来源：两者差别只在门禁，折叠边界 / 保留口径 / 分块链路完全共用
enum class Trigger { Auto, Manual }

// 「不动手」的原因（Skip 的载荷，面向日志与可读提示）
enum class SkipReason {
    // 自动档未开启
    AutoOff,

    // 压缩模型未配置——手动与自动都拦
    ModelNotConfigured,

    // 触发线分母不可得（聊天模型行查不到）——手动与自动都拦
    WindowNotConfigured,

    // 历史预算未越过触发线
    BelowThreshold,

    // 折叠区里没有真消息（再压只剩「摘要压摘要」）
    NothingToFold,

    // 压后估算仍高于上限，或折出来的比摘要目标还小
    FoldNotWorthIt,

    // 自动档已被熔断暂停（连续失败 / 压后仍越线），需手动压缩或开新会话
    AutoPaused,
}

// 折叠计划（Compress 的载荷）：边界 + 保留段 + 模型一次算齐交给调用方
data class FoldPlan(
    // 待折叠区间（含上一条摘要，若有）：首 = foldedFromId、末 = foldedToId
    val foldedMessages: List<ChatMessage>,
    val foldedFromId: String,
    val foldedToId: String,
    // 保留段 = 压缩后照常发送的部分；摘要行插在本段之前
    val keepMessages: List<ChatMessage>,
    // 经 TaskModelResolver 解析出的压缩模型库主键（恒非空）
    val modelId: String,
    // 已生效的摘要目标 token = 折叠区估算 ÷ 生效压缩比
    val targetTokens: Int,
) {
    // 把落库后的摘要行接回链的折叠缝上，返回内存版的新链
    fun applyTo(chain: List<ChatMessage>, summary: ChatMessage): List<ChatMessage> {
        val boundary = chain.size - keepMessages.size
        val seam = chain.getOrNull(boundary - 1)?.id
        require(seam == foldedToId) { "折叠计划与链不匹配：接缝左侧应为 $foldedToId，实为 $seam" }
        return chain.subList(0, boundary) + summary + chain.subList(boundary, chain.size)
    }
}

// 一次判定：要么给出计划，要么给出不动手的理由
sealed interface Decision {
    data class Skip(val reason: SkipReason) : Decision
    data class Compress(val plan: FoldPlan) : Decision
}