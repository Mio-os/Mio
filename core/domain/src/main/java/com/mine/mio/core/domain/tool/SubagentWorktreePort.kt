package com.mine.mio.core.domain.tool

// 子代理临时 Git Worktree 句柄：供 agent_run(isolation="worktree") 绑定隔离目录与收尾清理。
data class SubagentWorktreeHandle(
    val repoRoot: String,
    val worktreePath: String,
    val branchName: String,
    val baseCommit: String,
    val workspaceCwd: String,
)

sealed interface WorktreeFinishOutcome {
    // 子代理未产生变更或新提交，临时 worktree 与临时分支已自动清理。
    data object Cleaned : WorktreeFinishOutcome

    // 子代理留下了未提交改动或新提交，保留工作树与分支供父代理/用户检视合并。
    data class Preserved(
        val worktreePath: String,
        val branchName: String,
        val summary: String,
    ) : WorktreeFinishOutcome
}

// 可选 Git Worktree 隔离端口：由 core:workenv 实现，core:tools 通过本接口消费，避免反向依赖。
interface SubagentWorktreePort {
    suspend fun create(workenvId: String, baseCwd: String, agentId: String): Result<SubagentWorktreeHandle>
    suspend fun finish(handle: SubagentWorktreeHandle): WorktreeFinishOutcome
    suspend fun forceCleanup(handle: SubagentWorktreeHandle): Boolean
}
