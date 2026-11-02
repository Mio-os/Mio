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

/**
 * 审批闸的**管道监听器**（P3·T3.2）：工具不再自己弹卡，`tools/pre-execute` 统一拦截。
 *
 * 判定：
 * - 工具策略不是 [ToolApprovalPolicy.ASK] → 不表态（交给后续/默认放行）；
 * - ASK 且没有注入闸（headless / 测试装配）→ **Deny**（fail-closed，不允许静默放行）；
 * - ASK + 有闸 → 挂起等三选；`ALLOW`/`ALLOW_PROCESS` 放行，`DENY` 拒绝。
 *
 * 审批键：`sessionId:toolName`（无会话上下文 = `global:toolName`）。「本进程放行」的记忆仍在
 * 闸实现里（进程内、杀进程复位），但**入口只剩这一处**，工具实现无法绕过。
 */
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
