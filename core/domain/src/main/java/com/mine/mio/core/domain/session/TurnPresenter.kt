package com.mine.mio.core.domain.session

import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.GenerationStats
import com.mine.mio.core.model.TokenUsage

// 轮次表现层端口（服务化方案 T9.3，design/功能/Agent内核/服务化方案.md）：core 管道对 UI 的唯一缝——
// 在飞气泡登记 / 回复落库收尾（含表现层扇出：重载/摘在飞/通知）/ 摘除。
// 实现 = feature:chat ChatTimelineWriter（乐观上屏与流式合并是表现层职责，D8）；
// headless/JVM 测试提供假实现。流式内容不经本口——走 kernel.events（KernelEventProjection 消费）。
interface TurnPresenter {
    // 登记一枚在飞气泡（生成开始前，同步调用——门卫立即生效）。
    fun register(replyId: String, sessionId: String, assistantId: String)

    // 新轮收尾：助手回复落库 + 表现层扇出（reload → 摘在飞 → 完成通知）；目标会话已删 = 抛取消语义异常。
    suspend fun persistReply(
        replyId: String,
        sessionId: String,
        parts: List<ChatMessagePart>,
        modelId: String?,
        usage: TokenUsage?,
        lastUsage: TokenUsage?,
        stats: GenerationStats?,
        startedAt: Long,
        finishedAt: Long,
    )

    // 重生成收尾：落库新版本（原位替换语义）+ 表现层扇出；顺序契约同 [persistReply]。
    suspend fun persistRegenerate(
        replyId: String,
        sessionId: String,
        existingId: String,
        parts: List<ChatMessagePart>,
        modelId: String?,
        usage: TokenUsage?,
        lastUsage: TokenUsage?,
        stats: GenerationStats?,
        startedAt: Long,
        finishedAt: Long,
    )

    // 工具闭合边界中途检查点落库（可选，默认空实现）：不触发完成扇出、不影响终局落库。
    suspend fun persistCheckpoint(
        replyId: String,
        sessionId: String,
        parts: List<ChatMessagePart>,
        modelId: String?,
        usage: TokenUsage?,
        lastUsage: TokenUsage?,
        stats: GenerationStats?,
        startedAt: Long,
        appendFromIndex: Int = 0,
        regenerateTargetId: String? = null,
    ) = Unit

    // 摘掉在飞态（失败/取消收尾；幂等）。
    fun remove(replyId: String)
}
