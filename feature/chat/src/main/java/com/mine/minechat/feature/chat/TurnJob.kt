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
import com.mine.minechat.core.kernel.TurnJob
import com.mine.minechat.core.model.PromptMessage
import com.mine.minechat.core.model.ToolCall
import com.mine.minechat.core.session.SessionRecorder
import kotlinx.coroutines.launch

/**
 * 「一轮生成」的装配面（T1.4a→P7）。
 *
 * [TurnJob] 已上提到 `core:kernel`（P7 引擎化：外部可构造纯数据 [com.mine.minechat.core.kernel.TurnRequest]，
 * 内核经注入的 TurnExecutor 转成 TurnJob）。本文件只剩装配：
 * 工厂（DirectTurnPorts）+ 生产内核构建（createTurnKernel）。
 */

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
