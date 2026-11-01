package com.mine.minechat.core.workenv.tool

import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.domain.tool.ToolApprovalGate
import com.mine.minechat.core.workenv.WorkEnvEngine

/**
 * 工作环境工具十四件套聚合（app ToolCatalog 唯一装配口，照 knowledgeTools 先例）：
 * list / read / write / edit / delete / move / glob / grep / shell（M2 第九件，审批闸门内嵌）
 * / native_shell（M6 危险直通，独立审批键）
 * / bg_run / bg_status / bg_output / bg_cancel（T1 后台作业四件套，bg_run 同闸门）。
 * 工具名全前缀 `workenv_`（方案 D7：bindingTools 末尾 distinctBy(name) 会静默吞撞名）。
 * [gate] = ToolApprovalGate（DI 单例 WorkEnvApprovalGate），被 shell 与 bg_run 消费。
 */
fun workenvTools(
    engine: WorkEnvEngine,
    selection: ChatSelection,
    assistantRepo: AssistantRepository,
    sessionRepo: SessionRepository,
    gate: ToolApprovalGate,
): List<Tool> {
    val ctx = WorkEnvToolContext(engine, selection, assistantRepo, sessionRepo)
    return listOf(
        WorkEnvListFilesTool(ctx),
        WorkEnvReadFileTool(ctx),
        WorkEnvWriteFileTool(ctx),
        WorkEnvEditFileTool(ctx),
        WorkEnvDeleteFileTool(ctx),
        WorkEnvMoveFileTool(ctx),
        WorkEnvGlobTool(ctx),
        WorkEnvGrepTool(ctx),
        WorkEnvShellTool(ctx, gate),
        WorkEnvNativeShellTool(ctx, gate),
        WorkEnvBgRunTool(ctx, gate),
        WorkEnvBgStatusTool(ctx),
        WorkEnvBgOutputTool(ctx),
        WorkEnvBgCancelTool(ctx),
    )
}
