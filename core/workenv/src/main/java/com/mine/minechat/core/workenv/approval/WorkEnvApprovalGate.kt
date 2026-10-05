package com.mine.minechat.core.workenv.approval

import com.mine.minechat.core.domain.tool.ToolApprovalDecision
import com.mine.minechat.core.domain.tool.ToolApprovalGate
import com.mine.minechat.core.domain.tool.ToolApprovalRequest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.ConcurrentHashMap

/**
 * [ToolApprovalGate] 实现（M2方案 §3.5，M2-D2/D10）：
 * StateFlow 挂卡队列（到达序，队首 = UI 弹窗项）+ CompletableDeferred 等待表 + 进程级放行集。
 * 放行记忆键 = `envId:toolName`，**只住内存零持久化**（杀进程复位，M2-D2）。
 * awaitApproval 挂起点 = 取消传播点：用户停止生成 → CancellationException → finally 必撤卡（弹卡即撤）。
 * UI 消费面 = feature:chat `ShellApprovalDialog`（T17 接线；collect pending 队首，不按会话过滤 = 知情项）。
 */
class WorkEnvApprovalGate : ToolApprovalGate {

    private class Card(val request: ToolApprovalRequest, val deferred: CompletableDeferred<ToolApprovalDecision>)

    private val _pending = MutableStateFlow<List<ToolApprovalRequest>>(emptyList())
    override val pending: Flow<List<ToolApprovalRequest>> = _pending.asStateFlow()

    private val cards = ConcurrentHashMap<String, Card>()
    private val processAllowed: MutableSet<String> = ConcurrentHashMap.newKeySet()

    override suspend fun awaitApproval(request: ToolApprovalRequest): ToolApprovalDecision {
        if (processAllowed.contains(keyOf(request.envId, request.toolName))) {
            return ToolApprovalDecision.ALLOW // 放行集命中直通，不挂卡（M2-D2 会话放行）
        }
        val card = Card(request, CompletableDeferred())
        cards[request.id] = card
        _pending.update { it + request }
        return try {
            card.deferred.await()
        } finally {
            withdraw(request.id)
        }
    }

    override fun resolve(requestId: String, decision: ToolApprovalDecision) {
        val card = cards[requestId] ?: return // 已撤卡（如被取消）= 静默忽略（接口契约，不抛）
        if (decision == ToolApprovalDecision.ALLOW_PROCESS) {
            processAllowed += keyOf(card.request.envId, card.request.toolName)
        }
        card.deferred.complete(decision)
    }

    /** 诊断/测试用：该「工作区+工具」是否已进程级放行。 */
    internal fun isProcessAllowed(envId: String, toolName: String): Boolean =
        processAllowed.contains(keyOf(envId, toolName))

    private fun withdraw(requestId: String) {
        cards.remove(requestId)
        _pending.update { list -> list.filterNot { it.id == requestId } }
    }

    private fun keyOf(envId: String, toolName: String) = "$envId:$toolName"
}
