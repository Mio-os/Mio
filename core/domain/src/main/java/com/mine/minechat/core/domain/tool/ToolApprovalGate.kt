package com.mine.minechat.core.domain.tool

import kotlinx.coroutines.flow.Flow

/**
 * 审批三选（M2-D2 逐条弹窗 + 会话放行）：
 * [ALLOW] 放行本条；[ALLOW_PROCESS] 本「工作区+工具」进程级放行（进程活着不再出卡，杀进程复位——
 * 记忆只住内存不落盘）；[DENY] 拒绝本条（工具层回「❌ 用户拒绝了该命令」可读文本，回填模型自纠）。
 */
enum class ToolApprovalDecision { ALLOW, ALLOW_PROCESS, DENY }

/**
 * 一张待审批卡：[displayText] = 弹窗展示的人读原文（workenv_shell 即命令原文，等宽可选中）；
 * [envId]+[toolName] = 进程级放行记忆的键；[id] = resolve 寻址键；[createdAt] 供排队（pending 队首弹窗）。
 */
data class ToolApprovalRequest(
    val id: String,
    val envId: String,
    val toolName: String,
    val displayText: String,
    val createdAt: Long,
)

/**
 * 工具审批闸门（M2-D10）：**挂起点 = 工具 invoke 内部**——dispatch 在两轮 SSE 之间的空档串行执行，
 * 挂起不吊任何在飞 HTTP 连接 ⇒ ChatGenerationRunner / ToolDispatcher 零管线改动。
 * 接口住 domain；实现 = core:workenv `WorkEnvApprovalGate`（StateFlow + CompletableDeferred 表 + 放行集）；
 * UI 消费 = feature:chat `ShellApprovalDialog`（collect [pending] 队首弹窗，不按会话过滤 = 方案知情项）。
 * 设计档案 → `design/功能/workenv/M2方案.md` §3.5。
 */
interface ToolApprovalGate {

    /** 当前挂起的审批卡（排队序，队首 = 弹窗展示项）。 */
    val pending: Flow<List<ToolApprovalRequest>>

    /**
     * 挂卡等用户三选；放行集（envId+toolName 曾被 [ToolApprovalDecision.ALLOW_PROCESS]）命中则直通不挂卡。
     * 挂起点 = 取消传播点：用户停止生成 → CancellationException → 实现必须 finally 撤卡（弹卡即撤）。
     */
    suspend fun awaitApproval(request: ToolApprovalRequest): ToolApprovalDecision

    /** UI 落三选；requestId 已不在挂卡表（如已被取消撤卡）则静默忽略，不抛。 */
    fun resolve(requestId: String, decision: ToolApprovalDecision)
}
