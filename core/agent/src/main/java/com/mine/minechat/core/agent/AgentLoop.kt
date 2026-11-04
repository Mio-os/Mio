package com.mine.minechat.core.agent

import com.mine.minechat.core.model.PromptMessage
import com.mine.minechat.core.model.session.TurnEndReason
import com.mine.minechat.core.session.SessionRecorder
import kotlinx.coroutines.CancellationException

/**
 * Agent 主循环（M1 + 立即插话）：**回合 → 步 → 工具 → 再决定**的状态机，纯 JVM、零 Android。
 *
 * 与旧「一次函数调用里的 while」的区别（`design/临时/Harness原语缺口与插件路线分析.md` §9）：
 * - 循环是**对象**，可被 [inbox] 投递输入（立即插话 `nextStep` / 排队 `nextTurn`）；
 * - 状态不靠局部变量传递到外部：每步都从 [AgentPorts.assemble] 重新取请求，事件统一落日志；
 * - **步边界领取立即插话**（对齐 DSH `claim("next-step")`）：插话不等整轮，在本轮下一个步边界生效。
 *
 * 立即插话的收段语义（用户拍板 2026-11-04）：步边界领到插话 ⇒ **当前段就此收尾**
 * （[AgentPorts.finishSegment] 落半截），插话成为新一段的输入，段 2 由宿主开新一轮。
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

    /** 投一条**立即插话**：当前轮的下一个步边界生效（不等整轮）。返回 id 供撤回。 */
    fun steer(message: PromptMessage, preview: String = ""): String = inbox.offerSteer(message, preview)

    /** 立即档快照（输入区「已就绪」判据）。 */
    val steers: kotlinx.coroutines.flow.StateFlow<List<InboxSteer>> get() = inbox.steers

    /** 撤回一条尚未生效的立即插话；已生效返回 false。 */
    fun removeSteer(id: String): Boolean = inbox.removeSteer(id)

    /**
     * 投一条**排队**（长按 / 生成中默认发送）：与立即插话**不同档**——本轮完整收口后才送达，
     * 作为新用户消息开新一轮。返回 id 供 UI 撤回/改写。
     */
    fun followUp(message: PromptMessage, preview: String = ""): String = inbox.offerTurn(message, preview)

    /** 排队档快照（输入区排队栏数据源）。 */
    val queued: kotlinx.coroutines.flow.StateFlow<List<InboxTurn>> get() = inbox.turns

    /** 撤回一条排队消息。 */
    fun removeQueued(id: String): Boolean = inbox.removeTurn(id)

    /** 原位改写一条待发输入（排队 / 立即均可）。 */
    fun replacePending(id: String, message: PromptMessage, preview: String): Boolean =
        inbox.replace(id, message, preview)

    /** 把一条排队项升级为立即插话（下一步生效）。 */
    fun promote(id: String): Boolean = inbox.promote(id)

    /** 取一条待送达输入（宿主在整轮收口后调用；只取 `nextTurn` 一条 + 可能的 `nextStep` 余量）。 */
    fun takeNextPending(): List<PendingInput> = inbox.claim(ClaimTarget.TURN)

    /**
     * 跑**一个回合**。
     *
     * 步边界领到立即插话时：本段**就地收尾**（[AgentPorts.finishSegment]），把已产出的半截落库，
     * 然后以 `COMPLETED` 结束本 run——插话由宿主作为新一轮的输入发出（段 2）。
     * 这样「上一条停掉、从插话处分段继续」在落库层是**两条回答行**，而不是同一行中间夹一句话。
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

                // ── 步边界：探测立即插话 ────────────────────────────────────────
                // **只探测不取走**（分段语义）：取走由宿主在收段后做，否则消息会随本 run 一起消失。
                // 有 ⇒ 这一段就地收尾（半截落库 = 段 1），插话交给宿主开新一轮（段 2）。
                if (inbox.hasSteer()) {
                    val done = AgentRunResult(AgentStatus.COMPLETED, step)
                    ports.finishSegment(done)
                    recorder.turnEnd(info.sessionId, TurnEndReason.COMPLETED, null)
                    listener.onCompleted(done)
                    return done
                }

                if (result.toolCalls.isEmpty() || result.concludesTurn) {
                    // 收口即收口：排队（nextTurn）不注入本轮，由宿主在本 run 结束后逐条作为新用户消息送出。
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
