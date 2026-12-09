package com.mine.mio.core.workenv

import com.mine.mio.core.domain.lifecycle.TurnPipelineRegistry
import com.mine.mio.core.domain.workspace.DefaultWorkspaceHookLoader
import com.mine.mio.core.domain.workspace.WorkspaceCommandExecutor
import com.mine.mio.core.domain.workspace.WorkspaceCommandOutcome
import com.mine.mio.core.domain.workspace.WorkspaceHookLoader
import com.mine.mio.core.domain.workspace.WorkspaceHookMountResult
import com.mine.mio.core.domain.workspace.WorkspaceHookTarget
import com.mine.mio.core.domain.workspace.WorkspaceRun
import com.mine.mio.core.domain.workspace.WorkspaceTrustStore
import com.mine.mio.core.workenv.env.ShellExecRequest
import com.mine.mio.core.workenv.env.ShellTarget

// 基于 WorkEnvEngine.shellRouter 的跨平台工作区命令钩子装载器（Android 原生/proot + Linux + Windows 同源实现）：
// - 默认 target=NATIVE：直接走宿主机原生 Shell（Android /system/bin/sh、Linux bash/sh、Windows PowerShell/cmd）；
// - 可选 target=CONTAINER：Android 上显式进入该工作区的 proot 容器；Linux/Windows 宿主机本身即原生环境，自动复用 native。
class WorkEnvWorkspaceHookLoader(
    private val engine: WorkEnvEngine,
    trustStore: WorkspaceTrustStore?,
) : WorkspaceHookLoader {

    private val delegate = DefaultWorkspaceHookLoader(
        trustStore = trustStore,
        executorFactory = { workspace -> createExecutor(workspace) },
    )

    override suspend fun mountForRun(
        runId: String,
        sessionId: String,
        workspace: WorkspaceRun,
        registry: TurnPipelineRegistry,
    ): WorkspaceHookMountResult = delegate.mountForRun(runId, sessionId, workspace, registry)

    private fun createExecutor(workspace: WorkspaceRun): WorkspaceCommandExecutor? {
        val workspaceId = workspace.config.workspaceId
        val envId = workspace.config.workenvId
        val roots = engine.resolveSessionRoots(workspaceId, envId) ?: return null
        val resolvedDir = roots.paths.directory(workspace.cwd)
        val cwdFile = resolvedDir?.second ?: if (workspaceId.isNotBlank() || envId.isBlank()) roots.workspace else return null
        val effectiveCwd = resolvedDir?.first ?: workspace.cwd
        return object : WorkspaceCommandExecutor {
            override suspend fun execute(
                command: String,
                target: WorkspaceHookTarget,
                timeoutMs: Long,
                stdin: String,
                env: Map<String, String>,
            ): WorkspaceCommandOutcome {
                if (!workspace.files.isCurrent()) {
                    return WorkspaceCommandOutcome(exit = -1, output = "", error = "工作区绑定或目录已变更，本轮钩子已失效")
                }
                val shellTarget = when (target) {
                    WorkspaceHookTarget.NATIVE -> ShellTarget.NATIVE
                    WorkspaceHookTarget.CONTAINER ->
                        if (engine.shellRouter.supportsContainer) ShellTarget.CONTAINER else ShellTarget.NATIVE
                }
                val result = engine.shellRouter.execute(
                    ShellExecRequest(
                        envId = envId,
                        command = command,
                        cwd = effectiveCwd,
                        cwdFile = cwdFile,
                        timeoutMs = timeoutMs,
                        workspaceDir = roots.workspace,
                        externalDir = roots.external,
                        skillsDir = engine.skillsDir,
                        allowHostDirect = true,
                        target = shellTarget,
                        stdin = stdin,
                        extraEnv = env,
                    ),
                )
                return WorkspaceCommandOutcome(
                    exit = result.exit,
                    output = result.output,
                    timedOut = result.timedOut,
                )
            }
        }
    }
}
