package com.mine.minechat.feature.chat

import com.mine.minechat.core.agent.AgentLoop
import com.mine.minechat.core.agent.AgentLoopListener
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
import kotlinx.coroutines.launch

/**
 * 「一轮生成」作为内核可调度的作业（T1.4a）。
 *
 * 仍是**过渡形态**：内核拿到 job 所有权（排队/取消/状态真实），作业内部跑既有生成管线。
 * T1.5 起 block 收到内核的 [AgentLoopListener]——聊天侧把它转交给 `ChatGenerationRunner` 的
 * `AgentLoop`，因此**内核能看见真实的 step**（不是只看「作业跑完」）。
 *
 * 为什么需要这一层：三条非用户唤醒源（定时 / 作业 / 子代理）与 UI 发送都必须经由同一份
 * 执行权（P1 验收），而循环本体由消费者注入（内核不认识业务端口）。
 */
internal data class TurnJob(val block: suspend (AgentLoopListener) -> Unit)

/** 单步直通端口：把整个作业当作"一步"跑完（内核只负责 start/finish 与事件框架）。 */
private class DirectTurnPorts(
    private val job: TurnJob,
    private val listener: AgentLoopListener,
) : AgentPorts<TurnJob> {

    override suspend fun assemble(step: Int, input: TurnJob): List<PromptMessage> = emptyList()

    override suspend fun request(step: Int, messages: List<PromptMessage>): AgentStepResult {
        job.block(listener)
        return AgentStepResult("")
    }

    override suspend fun executeTools(step: Int, calls: List<ToolCall>) = AgentToolsResult(emptyList(), 0)

    override suspend fun finish(result: AgentRunResult) = Unit
}

/** 把 [TurnJob] 装配成内核可用的循环工厂（listener 直通：内层循环的上报会覆盖外层单步）。 */
internal fun turnJobLoopFactory(): LoopFactory<TurnJob> = LoopFactory { request, listener ->
    AgentLoop(
        ports = DirectTurnPorts(request.input, listener),
        info = AgentSessionInfo(request.sessionId, "", ""),
        recorder = SessionRecorder.Noop,
        listener = listener,
    )
}

/** 便捷构造：内核 + 工厂（宿主与测试共用同一份装配）。 */
internal fun turnJobKernel(scope: kotlinx.coroutines.CoroutineScope): AgentKernel<TurnJob> =
    AgentKernel(scope, turnJobLoopFactory())

/**
 * P2 生产装配：内核 + 文件 store（与事件日志同源目录）+ 启动对账。
 *
 * 对账在返回前只**发起**、不阻塞（读盘在 `Dispatchers.IO`）：UI 可以先看到空视图，
 * 恢复完成后 `observe` 的 conflate 流自然更新；`interrupted` 标记随之上屏（P6 前 UI 暂未消费）。
 */
internal fun createTurnKernel(
    scope: kotlinx.coroutines.CoroutineScope,
    filesDir: java.io.File,
): AgentKernel<TurnJob> {
    val store = com.mine.minechat.core.kernel.FileKernelStore(java.io.File(filesDir, "session-log"), scope)
    return AgentKernel(scope, turnJobLoopFactory(), store).also { kernel ->
        scope.launch { kernel.recover() }
    }
}
