package com.mine.minechat.core.kernel

// 内核事件流：外部消费方订阅 kernel.events() 拿到的流式事件（与 UI 的 onDelta 回调并存不干扰）。
sealed class KernelEvent {
    abstract val sessionId: String

    data class TurnStarted(override val sessionId: String, val runId: RunId) : KernelEvent()
    data class StepStarted(override val sessionId: String, val step: Int) : KernelEvent()
    data class TextDelta(override val sessionId: String, val text: String) : KernelEvent()
    data class ThinkingDelta(override val sessionId: String, val text: String) : KernelEvent()
    data class ToolCallStarted(override val sessionId: String, val name: String, val arguments: String) : KernelEvent()
    data class ToolCallResult(override val sessionId: String, val name: String, val isError: Boolean, val result: String) : KernelEvent()
    // 失败也是内核事实：从事件流出去，消费者自主决定怎么展示。
    data class TurnFailed(override val sessionId: String, val message: String) : KernelEvent()
    // 完整 parts 快照（投影层据此渲染流式内容）。
    data class PartsSnapshot(override val sessionId: String, val parts: List<com.mine.minechat.core.model.ChatMessagePart>) : KernelEvent()
    data class StepEnded(override val sessionId: String, val step: Int) : KernelEvent()
    // 流程节点开始/收口（进度投影消费）。
    data class NodeStarted(override val sessionId: String, val name: String) : KernelEvent()
    data class NodeEnded(override val sessionId: String, val name: String) : KernelEvent()
    // 步边界换模标记（T8.2 审计面：中途改模型在哪个请求边界生效）。
    data class ModelChanged(override val sessionId: String, val fromModelId: String, val toModelId: String) : KernelEvent()
    data class TurnEnded(override val sessionId: String, val runId: RunId, val reason: String, val messageId: String?) : KernelEvent()
}
