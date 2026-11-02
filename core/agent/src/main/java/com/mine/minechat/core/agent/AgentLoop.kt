package com.mine.minechat.core.agent

import com.mine.minechat.core.model.PromptMessage
import com.mine.minechat.core.model.session.TurnEndReason
import com.mine.minechat.core.session.SessionRecorder
import kotlinx.coroutines.CancellationException

/**
 * Agent 主循环（M1）：**回合 → 步 → 工具 → 再决定**的状态机，纯 JVM、零 Android 依赖。
 *
 * 与旧「一次函数调用里的 while」的区别（`design/临时/Harness原语缺口与插件路线分析.md` §9）：
 * - 循环是**对象**，可被 [inbox] 投递输入（steer 队列 / followup 队列）；
 * - 状态不靠局部变量传递到外部：每步都从 [AgentPorts.assemble] 重新取请求，事件统一落日志；
 * - 收口是**判定**，且**收口即收口**（插话不注入本轮，见 [steer]）。
 *
 * 本类只做时序与事件；prompt 组装、网络、工具实现、落库全在 [AgentPorts] 背后。
 */
class AgentLoop<I>(
    private val ports: AgentPorts<I>,
    private val info: AgentSessionInfo,
    private val recorder: SessionRecorder = SessionRecorder.Noop,
    private val inbox: AgentInbox<I> = AgentInbox(),
    /** 单回合步数闸（防「模型永不收口」的病态链）；超限 = 失败收尾。 */
    private val maxSteps: Int = DEFAULT_MAX_STEPS,
    /** 回合/步边界上报口（T1.5）：生产 = 内核的 RunProgress；默认零成本。 */
    private val listener: AgentLoopListener = AgentLoopListener.None,
    /** 四闸（P3）：pre-step / request 两道在循环里执行；默认空 = 全放行。 */
    private val hooks: com.mine.minechat.core.domain.tool.AgentHookBus =
        com.mine.minechat.core.domain.tool.AgentHookBus.EMPTY,
) {

    /**
     * 投一条**插话**（next-turn 语义，用户拍板 2026-11-02）：只入队，**永不注入当前回合**；
     * 本 run 结束后由宿主 drain 队列、走正常发送链路把它作为**新用户消息**发出去（＝消息 2 新开一轮）。
     * 返回 id 供撤回（撤回窗口 = 入队 → 被宿主 drain）。
     */
    fun steer(message: PromptMessage, preview: String = ""): String = inbox.offerSteer(message, preview)

    /** 尚未被发出的插话快照（输入区据此在「↑ 插话」与「↓ 取消插话」间切换）。 */
    val steers: kotlinx.coroutines.flow.StateFlow<List<InboxSteer>> get() = inbox.steers

    /** 撤回一条尚未送达的插话；已被送达的返回 false。 */
    fun removeSteer(id: String): Boolean = inbox.removeSteer(id)

    /**
     * 投一条**排队**（长按「排到下一条」）：与插话**同一条队列**，本轮收口后逐条送达；
     * 返回 id 供 UI 撤回。
     */
    fun followUp(message: PromptMessage, preview: String = ""): String = inbox.offerTurn(message, preview)

    /** 排队中快照（输入区「N 条排队消息」数据源）。 */
    val queued: kotlinx.coroutines.flow.StateFlow<List<InboxTurn>> get() = inbox.turns

    /** 撤回一条排队消息。 */
    fun removeQueued(id: String): Boolean = inbox.removeTurn(id)

    /** 取一条待送达输入（宿主在本轮收口后调用；插话与排队同序）。 */
    fun takeNextPending(): PendingInput? = inbox.takeNext()

    /**
     * 跑**一个回合**（next-turn 语义：本轮绝不因排队/插话续跑）。
     * 收到的新输入留在队列里，由宿主在本 run 结束后逐条作为新用户消息送出——每条各开一轮。
     */
    suspend fun run(input: I): AgentRunResult = runTurn(input)

    private suspend fun runTurn(input: I): AgentRunResult {
        recorder.turnStart(info.sessionId, info.assistantId, info.modelWireId)
        listener.onTurnStart(TURN)
        var step = 0
        try {
            var messages = ports.assemble(0, input)
            while (true) {
                step++
                check(step <= maxSteps) { "步数超过上限 $maxSteps" }
                when (val decision = hooks.preStep(step, messages)) {
                    is com.mine.minechat.core.domain.tool.PreStepDecision.Reject ->
                        error("pre-step 被拒绝：${decision.reason}")
                    else -> Unit
                }
                listener.onStepStart(TURN, step)

                recorder.stepStart(info.sessionId, step)
                recorder.promptAssembled(info.sessionId, step, info.modelWireId, messages)
                when (val gate = hooks.request(step, info.modelWireId)) {
                    is com.mine.minechat.core.domain.tool.RequestDecision.Block ->
                        error("request 被阻断：${gate.reason}")
                    else -> Unit
                }
                val result = ports.request(step, messages)
                // 溢出恢复等改写：端口回传的新表立刻接管，下一步看到的就是它
                result.rewritten?.let { messages = it }

                recorder.assistantMessage(info.sessionId, step, result.text, result.toolCalls.map { it.id })
                recorder.stepEnd(info.sessionId, step, result.usage)
                listener.onStepEnd(TURN, step)

                if (result.toolCalls.isEmpty() || result.concludesTurn) {
                    // 收口即收口：插话**不注入本轮**（用户拍板 next-turn 语义——本轮跑完再作为新用户消息发出，
                    // 由宿主在 run 结束后 drain 队列走正常发送链路）。此处**禁止**再 drainStep 补步。
                    val done = AgentRunResult(AgentStatus.COMPLETED, step)
                    // 先落库再记终局：落库失败（如空响应）要让 catch 记 FAILED，不能先发 COMPLETED
                    ports.finish(done)
                    recorder.turnEnd(info.sessionId, TurnEndReason.COMPLETED, null)
                    listener.onCompleted(done)
                    return done
                }
                listener.onTools(TURN, step, result.toolCalls.size)
                result.toolCalls.forEach {
                    recorder.toolCall(info.sessionId, step, it.id, it.name, it.arguments.toString())
                }
                val tools = ports.executeTools(step, result.toolCalls)
                tools.outcomes.forEach {
                    recorder.toolResult(info.sessionId, step, it.callId, it.isError, it.text)
                }
                messages = messages + (result.assistant ?: assistantMessage(result)) + tools.messages
                messages = ports.beforeNextStep(step, messages)
            }
        } catch (e: CancellationException) {
            recorder.turnEnd(info.sessionId, TurnEndReason.ABORTED, null)
            throw e
        } catch (t: Throwable) {
            recorder.turnEnd(info.sessionId, TurnEndReason.FAILED, null)
            throw t
        }
    }

    private fun assistantMessage(result: AgentStepResult): PromptMessage = PromptMessage(
        role = "assistant",
        texts = listOfNotNull(result.text.takeIf { it.isNotBlank() }),
        toolCalls = result.toolCalls,
    )

    companion object {
        const val DEFAULT_MAX_STEPS = 64
        /** 一次 run = 一个回合（多回合由宿主逐条 submit；保留 turn 参数为将来铺路）。 */
        private const val TURN = 1
    }
}