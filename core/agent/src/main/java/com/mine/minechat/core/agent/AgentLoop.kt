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
) {

    /**
     * 投一条**插话**（next-turn 语义，用户拍板 2026-11-02）：只入队，**永不注入当前回合**；
     * 本 run 结束后由宿主 drain 队列、走正常发送链路把它作为**新用户消息**发出去（＝消息 2 新开一轮）。
     * 返回 id 供撤回（撤回窗口 = 入队 → 被宿主 drain）。
     */
    fun steer(message: PromptMessage, preview: String = ""): String = inbox.offerSteer(message, preview)

    /** 尚未被发出的插话快照（输入区据此在「↑ 插话」与「↓ 取消插话」间切换）。 */
    val steers: kotlinx.coroutines.flow.StateFlow<List<InboxSteer>> get() = inbox.steers

    /** 撤回一条尚未被发出的插话；已被发出的返回 false。 */
    fun removeSteer(id: String): Boolean = inbox.removeSteer(id)

    /** 回合后插入（followup）：本回合收口后自动开下一回合；返回排队条目 id（供 UI 撤回）。 */
    fun followUp(input: I, preview: String = ""): String = inbox.offerTurn(input, preview)

    /** 排队中快照（输入区「N 条排队消息」数据源）。 */
    val queued: kotlinx.coroutines.flow.StateFlow<List<InboxTurn>> get() = inbox.turns

    /** 撤回一条排队消息。 */
    fun removeQueued(id: String): Boolean = inbox.removeTurn(id)

    /**
     * 跑完当前回合；若期间排了 followup，则**接着跑下一回合**（每回合各自发 turn/start、turn/end）。
     * 任一回合非 COMPLETED（取消/失败）即整体结束，不再消费后续 followup。
     */
    suspend fun run(input: I): AgentRunResult {
        var current = input
        var turns = 0
        var totalSteps = 0
        while (true) {
            val result = runTurn(current)
            turns++
            totalSteps += result.steps
            if (result.status != AgentStatus.COMPLETED) {
                return AgentRunResult(result.status, totalSteps, result.messageId)
            }
            current = inbox.drainTurn()?.second
                ?: return AgentRunResult(AgentStatus.COMPLETED, totalSteps, result.messageId)
        }
    }

    private suspend fun runTurn(input: I): AgentRunResult {
        recorder.turnStart(info.sessionId, info.assistantId, info.modelWireId)
        var step = 0
        try {
            var messages = ports.assemble(0, input)
            while (true) {
                step++
                check(step <= maxSteps) { "步数超过上限 $maxSteps" }

                recorder.stepStart(info.sessionId, step)
                recorder.promptAssembled(info.sessionId, step, info.modelWireId, messages)
                val result = ports.request(step, messages)
                // 溢出恢复等改写：端口回传的新表立刻接管，下一步看到的就是它
                result.rewritten?.let { messages = it }

                recorder.assistantMessage(info.sessionId, step, result.text, result.toolCalls.map { it.id })
                recorder.stepEnd(info.sessionId, step, result.usage)

                if (result.toolCalls.isEmpty() || result.concludesTurn) {
                    // 收口即收口：插话**不注入本轮**（用户拍板 next-turn 语义——本轮跑完再作为新用户消息发出，
                    // 由宿主在 run 结束后 drain 队列走正常发送链路）。此处**禁止**再 drainStep 补步。
                    val done = AgentRunResult(AgentStatus.COMPLETED, step)
                    // 先落库再记终局：落库失败（如空响应）要让 catch 记 FAILED，不能先发 COMPLETED
                    ports.finish(done)
                    recorder.turnEnd(info.sessionId, TurnEndReason.COMPLETED, null)
                    return done
                }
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
    }
}