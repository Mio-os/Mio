package com.mine.mio.core.workenv.git

import com.mine.mio.core.domain.tool.SubagentWorktreeHandle
import com.mine.mio.core.domain.tool.SubagentWorktreePort
import com.mine.mio.core.domain.tool.WorktreeFinishOutcome
import com.mine.mio.core.model.WorkEnvKind
import com.mine.mio.core.workenv.WorkEnvEngine
import com.mine.mio.core.workenv.env.HostDirectoryPathPolicy
import com.mine.mio.core.workenv.filecore.PathGuard
import java.io.File

// 将 core:domain 的 SubagentWorktreePort 桥接到 WorkEnvEngine 与 GitWorktreeHelper。
class WorkEnvWorktreeAdapter(
    private val engine: WorkEnvEngine,
) : SubagentWorktreePort {

    override suspend fun create(
        workenvId: String,
        baseCwd: String,
        agentId: String,
    ): Result<SubagentWorktreeHandle> {
        val roots = if (workenvId.isBlank()) engine.defaultNativeRoots() else engine.roots(workenvId)
            ?: return Result.failure(IllegalStateException("绑定的工作环境不存在，无法创建 git worktree 隔离。"))
        val baseDir = roots.paths.directory(baseCwd)?.second ?: roots.workspace
        val created = GitWorktreeHelper.create(baseDir, agentId).getOrElse { return Result.failure(it) }

        val workspaceCwd = when (roots.kind) {
            WorkEnvKind.ANDROID_PROOT -> {
                val wsCanon = roots.workspace.canonicalFile
                if (!PathGuard.isInside(wsCanon, created.worktreeDir)) {
                    GitWorktreeHelper.forceRemove(created.repoRoot, created.worktreeDir, created.branchName)
                    return Result.failure(IllegalStateException("Git 仓库根目录超出 /workspace 范围，无法在容器内安全挂载 worktree。"))
                }
                val rel = PathGuard.relativeTo(wsCanon, created.worktreeDir)
                "/workspace/$rel"
            }
            WorkEnvKind.HOST_SANDBOX -> {
                val wsCanon = roots.workspace.canonicalFile
                if (!PathGuard.isInside(wsCanon, created.worktreeDir)) {
                    GitWorktreeHelper.forceRemove(created.repoRoot, created.worktreeDir, created.branchName)
                    return Result.failure(IllegalStateException("Git 仓库根目录超出沙箱工作区范围，无法创建 worktree 隔离。"))
                }
                HostDirectoryPathPolicy.normalizeDisplay(created.worktreeDir)
            }
            WorkEnvKind.HOST_DIRECT -> HostDirectoryPathPolicy.normalizeDisplay(created.worktreeDir)
        }

        return Result.success(
            SubagentWorktreeHandle(
                repoRoot = created.repoRoot.path,
                worktreePath = created.worktreeDir.path,
                branchName = created.branchName,
                baseCommit = created.baseCommit,
                workspaceCwd = workspaceCwd,
            ),
        )
    }

    override suspend fun finish(handle: SubagentWorktreeHandle): WorktreeFinishOutcome =
        GitWorktreeHelper.finish(
            repoRoot = File(handle.repoRoot),
            worktreeDir = File(handle.worktreePath),
            branchName = handle.branchName,
            baseCommit = handle.baseCommit,
        )

    override suspend fun forceCleanup(handle: SubagentWorktreeHandle): Boolean =
        GitWorktreeHelper.forceRemove(
            repoRoot = File(handle.repoRoot),
            worktreeDir = File(handle.worktreePath),
            branchName = handle.branchName,
        )
}
