package com.mine.minechat.core.kernel

/**
 * P7 Phase B：内核事件流——外部消费方订阅 `kernel.events()` 拿到的流式事件。
 *
 * 与 UI 的 onDelta 回调**并存不干扰**：UI 走 ChatTimelineWriter（合并/在飞态/落屏），
 * 外部走本事件流（纯转发，无 UI 耦合）。同一份数据，两条消费路径。
 */
sealed class KernelEvent {
    abstract val sessionId: String

    data class TurnStarted(override val sessionId: String, val runId: RunId) : KernelEvent()
    data class StepStarted(override val sessionId: String, val step: Int) : KernelEvent()
    data class TextDelta(override val sessionId: String, val text: String) : KernelEvent()
    data class ThinkingDelta(override val sessionId: String, val text: String) : KernelEvent()
    data class ToolCallStarted(override val sessionId: String, val name: String, val arguments: String) : KernelEvent()
    data class ToolCallResult(override val sessionId: String, val name: String, val isError: Boolean, val result: String) : KernelEvent()
    /** P8-3：失败也是内核事实——不管谁发起（UI/ADB/定时/goal），失败从事件流出去，消费者自主决定怎么展示。 */
    data class TurnFailed(override val sessionId: String, val message: String) : KernelEvent()
    /** P6：完整 parts 快照（投影层据此渲染流式内容；与 ChatAgentPorts.onDelta 参数同款）。 */
    data class PartsSnapshot(override val sessionId: String, val parts: List<com.mine.minechat.core.model.ChatMessagePart>) : KernelEvent()
    data class StepEnded(override val sessionId: String, val step: Int) : KernelEvent()
    /** #65 M1：流程节点开始（名称 = 节点名；进度投影消费）。 */
    data class NodeStarted(override val sessionId: String, val name: String) : KernelEvent()
    /** #65 M1：流程节点收口（产出已登记，沿链传给下游）。 */
    data class NodeEnded(override val sessionId: String, val name: String) : KernelEvent()
    data class TurnEnded(override val sessionId: String, val runId: RunId, val reason: String, val messageId: String?) : KernelEvent()
}
