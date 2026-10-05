package com.mine.minechat.core.workenv.tool

import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.domain.tool.ToolApprovalGate
import com.mine.minechat.core.workenv.WorkEnvEngine

/**
 * 工作环境工具九件套聚合（app ToolCatalog 唯一装配口，照 knowledgeTools 先例）：
 * list / read / write / edit / delete / move / glob / grep / shell（M2 第九件，审批闸门内嵌）。
 * 工具名全前缀 `workenv_`（方案 D7：bindingTools 末尾 distinctBy(name) 会静默吞撞名）。
 * [gate] = ToolApprovalGate（DI 单例 WorkEnvApprovalGate），只被 shell 工具消费。
 */
fun workenvTools(
    engine: WorkEnvEngine,
    selection: ChatSelection,
    assistantRepo: AssistantRepository,
    gate: ToolApprovalGate,
): List<Tool> {
    val ctx = WorkEnvToolContext(engine, selection, assistantRepo)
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
    )
}
