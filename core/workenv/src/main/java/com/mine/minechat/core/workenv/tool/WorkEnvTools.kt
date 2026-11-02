package com.mine.minechat.core.workenv.tool

import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.workenv.WorkEnvEngine

/**
 * 工作环境工具十四件套聚合（app ToolCatalog 唯一装配口，照 knowledgeTools 先例）：
 * list / read / write / edit / delete / move / glob / grep / shell（M2 第九件，**P3 起审批由分发管道统一**）
 * / native_shell（M6 危险直通，独立审批键，同管道）
 * / bg_run / bg_status / bg_output / bg_cancel（T1 后台作业四件套，bg_run 同管道）。
 * 工具名全前缀 `workenv_`（方案 D7：bindingTools 末尾 distinctBy(name) 会静默吞撞名）。
 * 审批策略在 definition（`approval = ASK`），闸门实例由 `ToolApprovalHook` 经 DI 注入，工具实现不持闸。
 */
fun workenvTools(
    engine: WorkEnvEngine,
    selection: ChatSelection,
    assistantRepo: AssistantRepository,
    sessionRepo: SessionRepository,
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
        WorkEnvShellTool(ctx),
        WorkEnvNativeShellTool(ctx),
        WorkEnvBgRunTool(ctx),
        WorkEnvBgStatusTool(ctx),
        WorkEnvBgOutputTool(ctx),
        WorkEnvBgCancelTool(ctx),
    )
}
