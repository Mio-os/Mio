package com.mine.mio.core.workenv.git

import com.mine.mio.core.domain.tool.WorktreeFinishOutcome
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

// GitWorktreeHelper 真实临时 Git 仓库建/列/收口清理与非 Git 目录拒绝单测（T13）。
class GitWorktreeHelperTest {

    @Test
    fun `rejects non-git directory and empty repo without fallback`(@TempDir temp: File) = runBlocking {
        assumeTrue(GitWorktreeHelper.isGitAvailable(), "当前环境未安装 git，跳过 worktree 测试")

        val plainDir = File(temp, "plain").apply { mkdirs() }
        val nonGit = GitWorktreeHelper.create(plainDir, "agent-1")
        assertTrue(nonGit.isFailure)
        assertTrue(nonGit.exceptionOrNull()?.message.orEmpty().contains("Git 仓库"))

        val emptyRepo = File(temp, "empty_repo").apply { mkdirs() }
        execGit(emptyRepo, "init")
        val noHead = GitWorktreeHelper.create(emptyRepo, "agent-2")
        assertTrue(noHead.isFailure)
        assertTrue(noHead.exceptionOrNull()?.message.orEmpty().contains("HEAD"))
    }

    @Test
    fun `creates isolated worktree, auto-cleans when clean, preserves when dirty`(@TempDir temp: File) = runBlocking {
        assumeTrue(GitWorktreeHelper.isGitAvailable(), "当前环境未安装 git，跳过 worktree 测试")

        val repo = File(temp, "repo").apply { mkdirs() }
        execGit(repo, "init")
        execGit(repo, "config", "user.email", "test@mio.local")
        execGit(repo, "config", "user.name", "Mio Test")
        File(repo, "README.md").writeText("init\n")
        execGit(repo, "add", "README.md")
        execGit(repo, "commit", "-m", "initial")

        // 1. 无变更场景：自动创建并自动清理
        val cleanWt = GitWorktreeHelper.create(repo, "clean01").getOrThrow()
        assertTrue(cleanWt.worktreeDir.isDirectory)
        assertEquals("mio/subagent-clean01", cleanWt.branchName)
        assertTrue(GitWorktreeHelper.list(repo).any { it.canonicalFile == cleanWt.worktreeDir.canonicalFile })

        val cleanOutcome = GitWorktreeHelper.finish(
            repoRoot = cleanWt.repoRoot,
            worktreeDir = cleanWt.worktreeDir,
            branchName = cleanWt.branchName,
            baseCommit = cleanWt.baseCommit,
        )
        assertEquals(WorktreeFinishOutcome.Cleaned, cleanOutcome)
        assertFalse(cleanWt.worktreeDir.exists())

        // 2. 有未提交改动场景：finish 保留工作树与分支，forceRemove 彻底清理
        val dirtyWt = GitWorktreeHelper.create(repo, "dirty123").getOrThrow()
        File(dirtyWt.worktreeDir, "feature.txt").writeText("subagent work\n")
        val dirtyOutcome = GitWorktreeHelper.finish(
            repoRoot = dirtyWt.repoRoot,
            worktreeDir = dirtyWt.worktreeDir,
            branchName = dirtyWt.branchName,
            baseCommit = dirtyWt.baseCommit,
        )
        assertTrue(dirtyOutcome is WorktreeFinishOutcome.Preserved)
        assertTrue(dirtyWt.worktreeDir.isDirectory)
        assertFalse(File(repo, "feature.txt").exists(), "子代理工作树改动不得污染主仓库工作目录")

        assertTrue(GitWorktreeHelper.forceRemove(dirtyWt.repoRoot, dirtyWt.worktreeDir, dirtyWt.branchName))
        assertFalse(dirtyWt.worktreeDir.exists())
    }

    private fun execGit(dir: File, vararg args: String) {
        val proc = ProcessBuilder(listOf("git") + args).directory(dir).redirectErrorStream(true).start()
        val out = proc.inputStream.bufferedReader().readText()
        val code = proc.waitFor()
        assertEquals(0, code, "git ${args.joinToString(" ")} failed: $out")
    }
}
