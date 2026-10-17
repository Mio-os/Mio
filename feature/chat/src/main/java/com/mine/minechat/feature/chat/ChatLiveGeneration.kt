package com.mine.minechat.feature.chat

import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatRole

/**
 * 一次在飞生成的会话维度实时态（进程级宿主持有；见 [ChatGenerationHost]）。
 *
 * 它**不落库、不进缓存**，只活在内存里，由 [withLive] 在读取时叠加到「DB/缓存快照」之上——
 * 这是 2026-09-25「走开即停」被推翻后（用户裁定：切会话继续生成，对齐 MR）替换该守卫的结构性方案：
 * 流式内容**只对 [sessionId] 这个会话可见**，切到别的会话时 [withLive] 拿不到本对象 ⇒ 幽灵流式气泡
 * 在类型层面不可能出现，无需任何 cancel 守卫。
 *
 * [parts] = 最近一次 onDelta 的全量累积（不是增量）；空 = 尚未收到首个内容 delta——新轮生成此时以
 * **空占位**形态叠加（渲染层对空 parts ≈0 高，见 [withLive]；2026-10-14 ui-rules.md §3.9 首现语义改版）。
 */
internal data class LiveGeneration(
    /** 本会话内唯一令牌 = 流式中气泡的消息 id（新轮 = 新消息 id；重生成 = 新版本行 id）。 */
    val replyId: String,
    /** 归属会话（null = 尚未落库的新会话槽位：点发送瞬间新会话 id 还不存在，adoptSession 后由 attachSession 定死）。 */
    val sessionId: String? = null,
    /** 重生成时被**原位替换**的原消息 id（左右分支重生成用）；null = 新轮，气泡追加在末尾。 */
    val replacedId: String? = null,
    /** 重生成沿用原消息的版本组 id（新版本与旧版本同组，左右切换可见）；null = 新轮（自成一组）。 */
    val swipeGroupId: String? = null,
    /** 已累积的分片（思考/正文/工具行，含 running 态）。 */
    val parts: List<ChatMessagePart> = emptyList(),
    /** 是否仍在等首个字符（决定胶囊描边闪烁与列表转圈；收到首 delta 后由 markFirstToken 转 false）。 */
    val awaitingFirstToken: Boolean = true,
    /**
     * 轮间等待（2026-10-17 工具循环预算验收反馈）：工具结果回填完 → 下一轮首内容 delta 之间 = 又在等模型，
     * 列表底部转圈重新亮起（覆盖轮间压缩与下一轮请求首字的整段空窗）。与 [awaitingFirstToken] 分立而非复用：
     * 后者的上升沿被滚动意图③（发送回底）消费，轮间复用会把每次回环都拽到底部。
     */
    val awaitingRound: Boolean = false,
    /** 本次生成的目标助手 id（Phase 2 通知标题 / 归属校验用）。 */
    val assistantId: String = "",
)

/**
 * 把在飞生成态叠加到消息基底（DB/缓存快照）上，**幂等**（同一 live 反复应用结果一致）：
 *  - 基底已含 [LiveGeneration.replyId]（reload 后已落库 / 续 chunk）→ 只替换该条；
 *  - 有 [LiveGeneration.replacedId] 且在基底里 → **原位替换**（重生成：气泡不跳位、不留原件）；
 *  - 否则 → 追加到末尾（新一轮回复）。
 *
 * **空占位（2026-10-14，ui-rules.md §3.9 首现语义）**：新轮生成（无 [LiveGeneration.replacedId]）从
 * [ChatTimelineWriter.register] 起就把空 parts 占位消息追加进列表——渲染层对空 parts ≈0 高（MessageBubble
 * 空占位门），首内容 delta 到达时**原地长出**，列表结构零变化。此前「等首 delta 才叠加」会在首字符时刻
 * 制造「删转圈 + 插消息」两步交换：测端 clamp 先把整段拉下来补空、下一帧插入 settle 又拽回去
 * （2026-10-14 用户目视：内容下沉一下再瞬间弹回）。占位与占位结构相等 ⇒ 宿主 StateFlow 按相等去重，
 * 等待期普通派生（打字等）不误发射。
 *
 * [live] 为 null，或**重生成等待期**（parts 空且有 [LiveGeneration.replacedId]）时**原样返回同一实例**：
 * null 分支保持「无在飞生成」的列表引用同一性（`ChatScaffoldContent` 的 contentCache 靠引用比对判定，
 * 见其 KDoc）；重生成走原位替换分支，空占位会把旧消息瞬间换成 0 高 ⇒ 大塌方，故等首 delta 再叠加（旧行为）。
 */
internal fun List<ChatMessage>.withLive(live: LiveGeneration?): List<ChatMessage> {
    if (live == null || (live.parts.isEmpty() && live.replacedId != null)) return this
    val bubble = ChatMessage(
        id = live.replyId,
        role = ChatRole.Assistant,
        parts = live.parts,
        swipeGroupId = live.swipeGroupId ?: live.replyId,
    )
    val replacedId = live.replacedId
    return when {
        any { it.id == live.replyId } -> map { if (it.id == live.replyId) bubble else it }
        replacedId != null && any { it.id == replacedId } -> map { if (it.id == replacedId) bubble else it }
        else -> this + bubble
    }
}

/** 取指定会话的在飞生成态（同会话至多一条：门卫 [ChatTimelineWriter.isGenerating] 保证）。 */
internal fun Map<String, LiveGeneration>.liveFor(sessionId: String?): LiveGeneration? =
    values.firstOrNull { it.sessionId == sessionId }

/** 指定会话是否有生成在飞（「停止按钮/门卫」的唯一判据；取代旧的全局 `uiState.generating` 读点）。 */
internal fun Map<String, LiveGeneration>.isGeneratingFor(sessionId: String?): Boolean =
    values.any { it.sessionId == sessionId }