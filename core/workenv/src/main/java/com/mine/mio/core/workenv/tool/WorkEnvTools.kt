package com.mine.mio.core.workenv.tool

import com.mine.mio.core.domain.ChatSelection
import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.tool.BackgroundResultSink
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.workenv.WorkEnvEngine

// 跨平台工作环境工具十三件套聚合（文件八件 + 统一双轨 workenv_shell + 后台作业四件）。
// 原生与可选容器统一由 workenv_shell / workenv_bg_run 的 target 参数（auto / native / container）路由分流。
fun workenvTools(
    engine: WorkEnvEngine,
    selection: ChatSelection,
    assistantRepo: AssistantRepository,
    sessionRepo: SessionRepository,
    events: BackgroundResultSink? = null,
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
        WorkEnvBgRunTool(ctx),
        WorkEnvBgStatusTool(ctx),
        WorkEnvBgOutputTool(ctx),
        WorkEnvBgCancelTool(ctx),
    )
}
