package com.mine.minechat.core.agent

import com.mine.minechat.core.model.PromptMessage
import com.mine.minechat.core.model.session.TurnEndReason
import com.mine.minechat.core.session.SessionRecorder
import kotlinx.coroutines.CancellationException

/**
 * Agent 主循环（M1）：**回合 → 步 → 工具 → 再决定**的状态机，纯 JVM、零 Android 依赖。
 *
 * 与旧「一次函数调用里的 while」的区别（`design/临时/Harness原语缺口与插件路线分析.md` §9）：
 * - 循环是**对象**，可被 [inbox] 在步边界追加输入（steer / 后台回报 / 定时唤醒同一条路）；
 * - 状态不靠局部变量传递到外部：每步都从 [AgentPorts.assemble] 重新取请求，事件统一落日志；
 * - 收口是**判定**，且**收口前会重读邮箱**（见 [runTurn] 的 turn-stopping 重读）。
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

    /** 步内插入（steer）：当前回合的下一个步边界生效；已到收口点则重读后再跑一步。返回 id 供撤回。 */
    fun steer(message: PromptMessage, preview: String = ""): String = inbox.offerSteer(message, preview)

    /** 尚未被消费的插话快照（输入区据此在「↑ 插话」与「↓ 取消插话」间切换）。 */
    val steers: kotlinx.coroutines.flow.StateFlow<List<InboxSteer>> get() = inbox.steers

    /** 撤回一条尚未被消费的插话；已被消费的返回 false。 */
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
            // 上一回合尾部到达的 steer：回合开始时先领一次，别让它等到第一步请求之后
            inbox.drainStep().takeIf { it.isNotEmpty() }?.let {
                ports.onSteerClaimed(it)
                messages = messages + it
            }
            while (true) {
                step++
                check(step <= maxSteps) { "步数超过上限 $maxSteps" }
                val steer = inbox.drainStep()
                if (steer.isNotEmpty()) {
                    ports.onSteerClaimed(steer)
                    messages = messages + steer
                }

                recorder.stepStart(info.sessionId, step)
                recorder.promptAssembled(info.sessionId, step, info.modelWireId, messages)
                val result = ports.request(step, messages)
                // 溢出恢复等改写：端口回传的新表立刻接管，下一步看到的就是它
                result.rewritten?.let { messages = it }

                recorder.assistantMessage(info.sessionId, step, result.text, result.toolCalls.map { it.id })
                recorder.stepEnd(info.sessionId, step, result.usage)

                if (result.toolCalls.isEmpty() || result.concludesTurn) {
                    // turn-stopping 重读：模型想收口，但期间来了插话 ⇒ 把这一答当作上下文，同回合再跑一步
                    if (!result.concludesTurn) {
                        val late = inbox.drainStep()
                        if (late.isNotEmpty()) {
                            ports.onSteerClaimed(late)
                            messages = messages + (result.assistant ?: assistantMessage(result)) + late
                            continue
                        }
                    }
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