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

// ToolApprovalGate 实现：StateFlow 挂卡队列（队首 = UI 弹窗项）+ 等待表 + 进程级放行集（零持久化）。
// awaitApproval 挂起点 = 取消传播点，finally 必撤卡。
class WorkEnvApprovalGate : ToolApprovalGate {

    private class Card(val request: ToolApprovalRequest, val deferred: CompletableDeferred<ToolApprovalDecision>)

    private val _pending = MutableStateFlow<List<ToolApprovalRequest>>(emptyList())
    override val pending: Flow<List<ToolApprovalRequest>> = _pending.asStateFlow()

    private val cards = ConcurrentHashMap<String, Card>()
    private val processAllowed: MutableSet<String> = ConcurrentHashMap.newKeySet()

    override suspend fun awaitApproval(request: ToolApprovalRequest): ToolApprovalDecision {
        if (processAllowed.contains(keyOf(request.envId, request.toolName))) {
            return ToolApprovalDecision.ALLOW // 放行集命中直通，不挂卡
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

    // 诊断/测试用：该「工作区+工具」是否已进程级放行
    internal fun isProcessAllowed(envId: String, toolName: String): Boolean =
        processAllowed.contains(keyOf(envId, toolName))

    private fun withdraw(requestId: String) {
        cards.remove(requestId)
        _pending.update { list -> list.filterNot { it.id == requestId } }
    }

    private fun keyOf(envId: String, toolName: String) = "$envId:$toolName"
}
