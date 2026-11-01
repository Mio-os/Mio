package com.mine.minechat.feature.chat

import com.mine.minechat.core.agent.AgentLoop
import com.mine.minechat.core.agent.AgentPorts
import com.mine.minechat.core.agent.AgentRunResult
import com.mine.minechat.core.agent.AgentSessionInfo
import com.mine.minechat.core.agent.AgentStepResult
import com.mine.minechat.core.agent.AgentToolsResult
import com.mine.minechat.core.kernel.AgentKernel
import com.mine.minechat.core.kernel.LoopFactory
import com.mine.minechat.core.model.PromptMessage
import com.mine.minechat.core.model.ToolCall
import com.mine.minechat.core.session.SessionRecorder

/**
 * 「一轮生成」作为内核可调度的作业（T1.4a）。
 *
 * 这是**过渡形态**：内核拿到的是 job 所有权（排队/取消/状态真实），但作业内部仍是既有的生成管线
 * （[ChatGenerationRunner] 那条）。真正的"内核知道 turn/step"是 T1.4b（甲）。
 *
 * 为什么先做这一步：三条非用户唤醒源（定时 / 作业 / 子代理）现在都是"抛出去就不管"，
 * 没有 job 归属 ⇒ 取消不精确、排队不存在、状态不可信，P2 的持久化也无从落地。
 */
internal data class TurnJob(val block: suspend () -> Unit)

/** 单步直通端口：把整个作业当作"一步"跑完（内核只负责 start/finish 与事件框架）。 */
private class DirectTurnPorts(private val job: TurnJob) : AgentPorts<TurnJob> {
    override suspend fun assemble(step: Int, input: TurnJob): List<PromptMessage> = emptyList()

    override suspend fun request(step: Int, messages: List<PromptMessage>): AgentStepResult {
        job.block()
        return AgentStepResult("")
    }

    override suspend fun executeTools(step: Int, calls: List<ToolCall>) = AgentToolsResult(emptyList(), 0)

    override suspend fun finish(result: AgentRunResult) = Unit
}

/** 把 [TurnJob] 装配成内核可用的循环工厂。 */
internal fun turnJobLoopFactory(): LoopFactory<TurnJob> = LoopFactory { request ->
    AgentLoop(
        ports = DirectTurnPorts(request.input),
        info = AgentSessionInfo(request.sessionId, "", ""),
        recorder = SessionRecorder.Noop,
    )
}

/** 便捷构造：内核 + 工厂（宿主与测试共用同一份装配）。 */
internal fun turnJobKernel(scope: kotlinx.coroutines.CoroutineScope): AgentKernel<TurnJob> =
    AgentKernel(scope, turnJobLoopFactory())
