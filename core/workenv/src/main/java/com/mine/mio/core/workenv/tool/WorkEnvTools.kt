package com.mine.mio.core.workenv.tool

import com.mine.mio.core.domain.ChatSelection
import com.mine.mio.core.domain.media.PlatformMediaCodec
import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.MediaRepository
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.tool.BackgroundResultSink
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.workenv.WorkEnvEngine

// 跨平台工作环境工具十一件套聚合（文件九件含多文件原子补丁 + 统一终端 workenv_shell + 实时进程控制 workenv_process）。
// 原生与可选容器统一由 workenv_shell 的 target 参数（auto / native / container）路由分流；
// 前台同步、超时自动转后台、显式后台与常驻服务均收敛至 workenv_shell + workenv_process。
fun workenvTools(
    engine: WorkEnvEngine,
    selection: ChatSelection,
    assistantRepo: AssistantRepository,
    sessionRepo: SessionRepository,
    events: BackgroundResultSink? = null,
    media: MediaRepository? = null,
    mediaCodec: PlatformMediaCodec = PlatformMediaCodec.Noop,
): List<Tool> {
    val ctx = WorkEnvToolContext(engine, selection, assistantRepo, sessionRepo, events, media, mediaCodec)
    return listOf(
        WorkEnvListFilesTool(ctx),
        WorkEnvReadFileTool(ctx),
        WorkEnvWriteFileTool(ctx),
        WorkEnvEditFileTool(ctx),
        WorkEnvApplyPatchTool(ctx),
        WorkEnvDeleteFileTool(ctx),
        WorkEnvMoveFileTool(ctx),
        WorkEnvGlobTool(ctx),
        WorkEnvGrepTool(ctx),
        WorkEnvShellTool(ctx),
        WorkEnvProcessTool(ctx),
    )
}
