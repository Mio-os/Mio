package com.mine.mio.core.kernel

// 内核事件流：外部消费方订阅 kernel.events() 拿到的流式事件（与 UI 的 onDelta 回调并存不干扰）。
sealed class KernelEvent {
    abstract val sessionId: String

    data class TurnStarted(override val sessionId: String, val runId: RunId, val replyId: String? = null) : KernelEvent()

    data class StepStarted(override val sessionId: String, val step: Int) : KernelEvent()
    data class TextDelta(override val sessionId: String, val text: String) : KernelEvent()
    data class OutputReady(
        override val sessionId: String,
        val runId: RunId,
        val outputId: String,
        val text: String = "",
        val artifacts: List<com.mine.mio.core.model.RunOutputArtifact> = emptyList(),
        val origin: com.mine.mio.core.model.RunOutputOrigin? = null,
    ) : KernelEvent()
    data class ThinkingDelta(override val sessionId: String, val text: String) : KernelEvent()
    data class ToolCallStarted(override val sessionId: String, val name: String, val arguments: String) : KernelEvent()
    data class ToolCallResult(override val sessionId: String, val name: String, val isError: Boolean, val result: String) : KernelEvent()
    // 失败身份由 RunProgress 提供，即使尚未 onTurnStart；null 仅供旧 wire 记录回读。
    data class TurnFailed(override val sessionId: String, val message: String, val runId: RunId? = null) : KernelEvent()
    // 完整 parts 快照（结构变更 / 兼容 / 水合）。
    data class PartsSnapshot(override val sessionId: String, val parts: List<com.mine.mio.core.model.ChatMessagePart>, val replyId: String? = null) : KernelEvent()
    // 原生流式增量（O(delta) 零整串拷贝主通道）。
    data class PartDeltas(
        override val sessionId: String,
        val deltas: List<com.mine.mio.core.model.PartDelta>,
        val replyId: String? = null,
    ) : KernelEvent()
    // 流式期实时统计快照（表盘实时跳动）：usage 含当前轮输出估算，stats 模型用时含在飞轮活体段。
    data class LiveStats(override val sessionId: String, val usage: com.mine.mio.core.model.TokenUsage, val stats: com.mine.mio.core.model.GenerationStats, val replyId: String? = null) : KernelEvent()
    data class StepEnded(override val sessionId: String, val step: Int) : KernelEvent()
    // 流程节点开始/收口（进度投影消费）。
    data class NodeStarted(override val sessionId: String, val name: String) : KernelEvent()
    data class NodeEnded(override val sessionId: String, val name: String) : KernelEvent()
    // 可插拔钩子/阶段活动开始与结束（如「正在执行：检索资料」「正在生成配图」）。
    data class ActivityStarted(override val sessionId: String, val hookId: String, val stage: String, val label: String) : KernelEvent()
    data class ActivityEnded(override val sessionId: String, val hookId: String, val stage: String) : KernelEvent()
    // 钩子单次执行审计事实（P0-3：全端可观测耗时/结果/详情）。
    data class HookExecuted(
        override val sessionId: String,
        val hookId: String,
        val event: String,
        val outcome: String,
        val durationMs: Long,
        val detail: String? = null,
        val runId: RunId? = null,
    ) : KernelEvent()
    // 步边界换模标记（T8.2 审计面：中途改模型在哪个请求边界生效）。
    data class ModelChanged(override val sessionId: String, val fromModelId: String, val toModelId: String) : KernelEvent()
    // reason 与 core:model TurnEndReason 字面量一致（completed/aborted/failed）；usage = 回合计账快照
    // （最近 LiveStats 的用量，缺席 = 本轮模型未上报——消费端按「未上报」处理，不得编零）。
    data class TurnEnded(
        override val sessionId: String,
        val runId: RunId,
        val reason: String,
        val messageId: String?,
        val usage: com.mine.mio.core.model.TokenUsage? = null,
        val replyId: String? = null,
    ) : KernelEvent()
}

// 内核事件信封（#81 服务化 T10.1）：seq = 每会话单调（内核 emit 时盖章，热订阅接续点）；
// ts = 内核盖章时刻。进程内 UI 消费原始 KernelEvent（零改动）；第二消费者（外部面/传输层）订阅 wireEvents 拿信封。
data class KernelEventEnvelope(
    val seq: Long,
    val ts: Long,
    val event: KernelEvent,
)

// 内核事件类型常量表（#81 T10.1 单一权威，对齐 core:session SessionEventTypes 信封风格）：
// wire 形态的 type 字面量以此为准；解码侧未知 type 容忍（跳过），跨版本可读。
object KernelEventTypes {
    const val TURN_STARTED = "turn/started"
    const val STEP_STARTED = "step/started"
    const val TEXT_DELTA = "text/delta"
    const val OUTPUT_READY = "output/ready"
    const val THINKING_DELTA = "thinking/delta"
    const val TOOL_CALL_STARTED = "tool/call-started"
    const val TOOL_CALL_RESULT = "tool/call-result"
    const val TURN_FAILED = "turn/failed"
    const val PARTS_SNAPSHOT = "parts/snapshot"
    const val PART_DELTAS = "parts/deltas"
    const val LIVE_STATS = "live/stats"
    const val STEP_ENDED = "step/ended"
    const val NODE_STARTED = "node/started"
    const val NODE_ENDED = "node/ended"
    const val ACTIVITY_STARTED = "activity/started"
    const val ACTIVITY_ENDED = "activity/ended"
    const val HOOK_EXECUTED = "hook/executed"
    const val MODEL_CHANGED = "model/changed"
    const val TURN_ENDED = "turn/ended"
}
