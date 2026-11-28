package com.mine.mio.feature.chat

import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.GenerationStats
import com.mine.mio.core.model.TokenUsage

// 在飞生成的表现层注册项（进程级宿主持有）：内容累积（parts）与气泡身份（replyId/replacedId/swipeGroupId）。
// 轮相位状态已上提内核（KernelLive），本类不是状态真相源；不落库不进缓存，由 withLive 读取时叠加。
// 流式内容只对 sessionId 会话可见，切走拿不到本对象 ⇒ 幽灵流式气泡在类型层面不可能。
internal data class LiveGeneration(
    // 本会话内唯一令牌 = 流式中气泡的消息 id（新轮 = 新消息 id；重生成 = 新版本行 id）。
    val replyId: String,
    // 归属会话（null = 尚未落库的新会话槽位，adoptSession 后由 attachSession 定死）。
    val sessionId: String? = null,
    // 重生成时被原位替换的原消息 id；null = 新轮，气泡追加在末尾。
    val replacedId: String? = null,
    // 重生成沿用原消息的版本组 id（左右切换可见）；null = 新轮（自成一组）。
    val swipeGroupId: String? = null,
    // 已累积的分片（思考/正文/工具行，含 running 态）——表现层事件累积，不是内核状态。
    val parts: List<ChatMessagePart> = emptyList(),
    // 本次生成的目标助手 id（通知标题/归属校验用）。
    val assistantId: String = "",
    // 本轮实际用的模型主键（模型头像按条显示用；null = 未定/程序化外派轮未知 ⇒ 回落当前模型）。
    // 只在登记时写一次：生成中途改模型不回溯本气泡（那条消息记的就是它开跑时的模型）。
    val modelId: String? = null,
    // 流式期实时统计（表盘实时跳动）：req 数 / token 估算 / 活体耗时；首个请求发出前为 null（占位行撑着）。
    val usage: TokenUsage? = null,
    val stats: GenerationStats? = null,
    // 直播首帧即带创建时间，避免交接落库版本时头部时间戳行从无到有无动画硬插（A4）。
    val createdAt: Long = System.currentTimeMillis(),
)

// 把在飞生成态叠加到消息基底（DB/缓存快照）上，幂等：基底已含 replyId → 只替换该条；
// 有 replacedId 且在基底 → 原位替换（重生成：气泡不跳位）；否则追加到末尾（新一轮回复）。
// 空占位：新轮从 register 起追加空 parts 占位消息，首内容 delta 到达时原地长出，列表结构零变化。
// live 为 null 或重生成等待期（parts 空且有 replacedId）原样返回同一实例（保引用同一性/避免大塌方）。
internal fun List<ChatMessage>.withLive(live: LiveGeneration?): List<ChatMessage> {
    if (live == null || (live.parts.isEmpty() && live.replacedId != null)) return this
    val bubble = ChatMessage(
        id = live.replyId,
        role = ChatRole.Assistant,
        parts = live.parts,
        swipeGroupId = live.swipeGroupId ?: live.replyId,
        createdAt = live.createdAt,
        // 在飞气泡也带模型身份：消息头按条取模型，否则生成中会先回落当前模型、落库才跳成真身份
        modelId = live.modelId,
        usage = live.usage,
        stats = live.stats,
    )
    val replacedId = live.replacedId
    return when {
        any { it.id == live.replyId } -> map { if (it.id == live.replyId) bubble else it }
        replacedId != null && any { it.id == replacedId } -> map { if (it.id == replacedId) bubble else it }
        else -> this + bubble
    }
}

// 取指定会话的在飞生成态（同会话至多一条：门卫 ChatTimelineWriter.isGenerating 保证）。
internal fun Map<String, LiveGeneration>.liveFor(sessionId: String?): LiveGeneration? =
    values.firstOrNull { it.sessionId == sessionId }

// 指定会话是否有生成在飞（「停止按钮/门卫」的唯一判据）。
internal fun Map<String, LiveGeneration>.isGeneratingFor(sessionId: String?): Boolean =
    values.any { it.sessionId == sessionId }
