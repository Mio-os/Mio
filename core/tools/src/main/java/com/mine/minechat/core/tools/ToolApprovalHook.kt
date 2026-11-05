package com.mine.minechat.core.tools

import com.mine.minechat.core.domain.tool.AgentHook
import com.mine.minechat.core.domain.tool.AgentSessionContext
import com.mine.minechat.core.domain.tool.ToolApprovalDecision
import com.mine.minechat.core.domain.tool.ToolApprovalGate
import com.mine.minechat.core.domain.tool.ToolApprovalRequest
import com.mine.minechat.core.domain.tool.ToolCallContext
import com.mine.minechat.core.domain.tool.ToolGateDecision
import com.mine.minechat.core.model.ToolApprovalPolicy
import java.util.UUID
import kotlinx.coroutines.currentCoroutineContext

// 审批闸的管道监听器：tools/pre-execute 统一拦截 ASK 工具，无注入闸时 fail-closed 拒绝。
// 审批键 = sessionId:toolName；「本进程放行」记忆在闸实现里。
class ToolApprovalHook(private val gate: ToolApprovalGate?) : AgentHook {

    override suspend fun onToolPreExecute(call: ToolCallContext): ToolGateDecision? {
        val definition = call.tool.definition
        if (definition.approval != ToolApprovalPolicy.ASK) return null
        val activeGate = gate ?: return ToolGateDecision.Deny("审批通道不可用（fail-closed 拒绝）")
        val scopeId = currentCoroutineContext()[AgentSessionContext]?.sessionId ?: "global"
        val decision = activeGate.awaitApproval(
            ToolApprovalRequest(
                id = UUID.randomUUID().toString(),
                envId = scopeId,
                toolName = call.name,
                displayText = call.tool.approvalDisplay(call.arguments),
                createdAt = System.currentTimeMillis(),
            ),
        )
        return when (decision) {
            ToolApprovalDecision.DENY -> ToolGateDecision.Deny("用户拒绝了该操作")
            ToolApprovalDecision.ALLOW, ToolApprovalDecision.ALLOW_PROCESS -> ToolGateDecision.Allow
        }
    }
}
