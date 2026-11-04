package com.mine.minechat.core.agent

/**
 * 循环生命周期上报口（T1.5，2026-11-02）：回合 / 步边界 → 消费者（生产 = `core:kernel`）。
 *
 * 为什么要有它：[AgentLoop] 是唯一知道 turn/step 时序的对象，但它的执行权已归内核
 * （`design/功能/Agent内核/方案.md` §4/§7）。内核要落 in-flight 轮次（P2）与给 UI 快照，
 * 就必须在**步边界**拿到事实，而不是等一轮跑完再猜。
 *
 * 纪律：
 * - 实现方必须是**非阻塞、不抛**的（在内核 run 协程里同步调用；抛异常会打断生成）；
 * - 只上报时序事实（turn/step/finish），**不得**在这里做业务（落库 / UI）——那是端口的事；
 * - 默认 [None] = 零成本（JVM 内联空实现，回归测试不受影响）。
 */
interface AgentLoopListener {

    /** 回合开始（当前一轮 = 1；保留参数以便将来多回合驱动）。 */
    fun onTurnStart(turn: Int) {}

    /** 一步开始（step 从 1 起，单调）。 */
    fun onStepStart(turn: Int, step: Int) {}

    /** 一步结束（模型响应 + 工具批都已落定）。 */
    fun onStepEnd(turn: Int, step: Int) {}

    /** 本步发起了工具批（count = 调用数），收口判定前上报。 */
    fun onTools(turn: Int, step: Int, count: Int) {}

    /** 回合正常收口（取消/失败不进这里：内核在 finish 里统一收尾）。 */
    fun onCompleted(result: AgentRunResult) {}

    /** 终局产物：助手消息的 DB id（外部调用方据此查库取内容；内核把它写进 RunRecord）。 */
    fun onResult(messageId: String?) {}

    // ---- P7 Phase B：流式事件（内核转发到 Flow<KernelEvent>） ----

    /** 流式文本增量。 */
    fun onTextDelta(text: String) {}

    /** 流式思考增量。 */
    fun onThinkingDelta(text: String) {}

    /** 工具调用开始。 */
    fun onToolCallStart(name: String, arguments: String) {}

    /** 工具调用返回。 */
    fun onToolCallResult(name: String, isError: Boolean, result: String) {}

    /** P6：完整 parts 快照（与 onDelta 参数同款；投影层据此渲染流式内容）。 */
    fun onPartsSnapshot(parts: List<com.mine.minechat.core.model.ChatMessagePart>) {}

    /** P8-3：失败上报（caller 的 catch 调这里；内核转发 TurnFailed 事件——消费者自主展示）。 */
    fun onTurnFailed(message: String) {}

    /** #65 M1：流程节点开始（引擎在每场节点协作前发；内核转发 NodeStarted——进度投影消费）。 */
    fun onNodeStarted(name: String) {}

    /** #65 M1：流程节点收口（引擎在节点产出登记后发；内核转发 NodeEnded）。 */
    fun onNodeEnded(name: String) {}

    // ---- #64 P6：轮相位事实（内核据此维护在飞态单一真相；与 Ports 的 onFirstToken/onRoundAwaiting 回调并存——那是消费方契约口，这是内核事实口） ----

    /** 本轮首个内容 delta 到达（每轮各一次）：熄「等首字」与「轮间等待」。 */
    fun onFirstToken() {}

    /** 工具批执行完毕、即将发下一轮请求：亮「轮间等待」，下一轮首 delta 由 [onFirstToken] 熄灭。 */
    fun onRoundAwaiting() {}

    /**
     * 步边界领到了**立即插话**（`nextStep`）：本段就此收尾，插话交给宿主开新一轮。
     * 生产侧据此落用户行 + 摘临时气泡（与排队送达同一套“新用户消息”语义）。
     */
    fun onSteerClaimed(messages: List<PendingInput>) {}

    companion object {
        /** 无监听（默认）。 */
        val None: AgentLoopListener = object : AgentLoopListener {}
    }
}
