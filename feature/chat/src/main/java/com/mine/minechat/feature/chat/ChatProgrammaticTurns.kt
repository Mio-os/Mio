package com.mine.minechat.feature.chat

import com.mine.minechat.core.agent.TurnRequest
import com.mine.minechat.core.kernel.AgentKernel
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.RunSource

// 程序化一轮的提交入口（T9.3 管道本体已随迁 core:agent/orchestrate/SendTurnPipeline）：
// 定时/后台作业/子代理回报/goal 续跑的统一入口；submit 只提交 TurnRequest.Send 数据
// （内核排队/串行/取消），执行体是宿主注入的分派层（经 SendTurnPipeline.runSend 落到 core）。
internal class ChatProgrammaticTurns(
    private val kernel: AgentKernel,
) {

    // 投递一轮程序化生成；返回 false = 入参无效（空文本/空会话）未提交。
    // true 只代表内核已受理（排队或开跑），不代表生成成功；失败只记日志（程序化轮没有「正在看」的页面）。
    fun submit(sessionId: String, parts: List<ChatMessagePart>, source: RunSource, workspaceBindingId: String? = null, automationTaskId: String? = null, context: com.mine.minechat.core.model.RunContext = com.mine.minechat.core.model.RunContext()): Boolean {
        if (sessionId.isBlank() || parts.isEmpty()) return false
        val request = TurnRequest.Send(sessionId = sessionId, input = parts, source = source, workspaceBindingId = workspaceBindingId, automationTaskId = automationTaskId, context = context)
        if (workspaceBindingId != null) return kernel.submitWorkspaceEvent(request)
        kernel.submit(request)
        return true
    }
}
