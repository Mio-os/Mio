package com.mine.minechat.core.workenv.tool

import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.tool.AgentEventBus
import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.workenv.WorkEnvEngine

// 工作环境工具十四件套聚合（app ToolCatalog 唯一装配口）：文件八件 + shell + native_shell + bg 四件。
// 工具名全前缀 workenv_；审批策略在 definition，闸门实例由 ToolApprovalHook 经 DI 注入。
// events = 后台作业完成事件总线（bg_run 终态投 AgentEvent）；null = 不发事件。
fun workenvTools(
    engine: WorkEnvEngine,
    selection: ChatSelection,
    assistantRepo: AssistantRepository,
    sessionRepo: SessionRepository,
    events: AgentEventBus? = null,
): List<Tool> {
    val ctx = WorkEnvToolContext(engine, selection, assistantRepo, sessionRepo, events)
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
