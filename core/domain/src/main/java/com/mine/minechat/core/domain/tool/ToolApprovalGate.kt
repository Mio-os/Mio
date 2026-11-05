package com.mine.minechat.core.domain.tool

import kotlinx.coroutines.flow.Flow

// 审批三选：ALLOW 放行本条；ALLOW_PROCESS 进程级放行（内存记忆，杀进程复位）；DENY 拒绝本条（回填模型自纠）。
enum class ToolApprovalDecision { ALLOW, ALLOW_PROCESS, DENY }

// 一张待审批卡：displayText = 弹窗展示原文；envId+toolName = 进程级放行记忆键；id/createdAt 供寻址与排队。
data class ToolApprovalRequest(
    val id: String,
    val envId: String,
    val toolName: String,
    val displayText: String,
    val createdAt: Long,
)

// 工具审批闸门：挂起点 = 工具 invoke 内部，不吊在飞 HTTP 连接。
// 接口住 domain；实现 = core:workenv WorkEnvApprovalGate；UI 消费 = feature:chat ShellApprovalDialog。
interface ToolApprovalGate {

    // 当前挂起的审批卡（排队序，队首 = 弹窗展示项）。
    val pending: Flow<List<ToolApprovalRequest>>

    // 挂卡等用户三选；放行集命中则直通不挂卡。取消传播时实现须 finally 撤卡。
    suspend fun awaitApproval(request: ToolApprovalRequest): ToolApprovalDecision

    // UI 落三选；requestId 已不在挂卡表则静默忽略。
    fun resolve(requestId: String, decision: ToolApprovalDecision)
}
