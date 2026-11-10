package com.mine.minechat.feature.chat

import com.mine.minechat.core.agent.AgentLoopListener
import com.mine.minechat.core.agent.orchestrate.SubagentTurnRunner
import com.mine.minechat.core.domain.session.SessionTurnRequest
import com.mine.minechat.core.domain.session.SessionTurnService
import com.mine.minechat.core.kernel.AgentKernel
import com.mine.minechat.core.kernel.SessionState
import com.mine.minechat.core.kernel.TurnRequest

// 任意会话一轮生成的无头入口（内核客户端薄壳，T9.3 管线本体已随迁 core:agent/orchestrate/SubagentTurnRunner）：
// 执行权/排队/取消/observe 全归内核；start() 非空闲即返回 false（不排队），cancel() 走 kernel.cancelSession。
internal class HeadlessTurnRunner(
    private val kernel: AgentKernel,
    // 子代理回合管线（T9.3 随迁 core）：resolve→generate→persist 与结算。
    private val pipeline: SubagentTurnRunner,
) : SessionTurnService {

    override fun start(request: SessionTurnRequest): Boolean {
        if (request.input.isEmpty()) return false
        // 不排队：同会话已有在飞 = false（内核状态检查；极小竞窗可接受）
        if (kernel.observe(request.sessionId).value.state != SessionState.IDLE) return false
        // 只提交数据——执行体是内核装配的 ChatTurnExecutor（execute 回本类）
        kernel.submit(
            TurnRequest.Subagent(
                sessionId = request.sessionId,
                spec = request,
            ),
        )
        return true
    }

    // Subagent 执行体（ChatTurnExecutor 直调）：委托 core 管线。
    suspend fun execute(spec: SessionTurnRequest, listener: AgentLoopListener) {
        pipeline.execute(spec, listener)
    }

    override fun cancel(sessionId: String) {
        kernel.cancelSession(sessionId)
    }
}
