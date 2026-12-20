package com.mine.mio.core.workenv.git

import com.mine.mio.core.domain.tool.WorktreeFinishOutcome
import com.mine.mio.core.workenv.filecore.FileOps
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// 轻量 Git Worktree 管理助手（纯 JVM）：仅在具备 git 且工作区为 Git 仓库时创建 .mio-worktrees/<agentId> 临时分支工作树；
// 不支持的环境直接返回清晰失败原因，绝不静默降级伪造隔离。
object GitWorktreeHelper {

    data class CreatedWorktree(
        val repoRoot: File,
        val worktreeDir: File,
        val branchName: String,
        val baseCommit: String,
    )

    private const val WORKTREE_PARENT_DIR = ".mio-worktrees"
    private const val GIT_TIMEOUT_SECONDS = 15L

    suspend fun isGitAvailable(): Boolean = withContext(Dispatchers.IO) {
        runGit(workDir = null, listOf("--version")).exitCode == 0
    }

    suspend fun resolveRepoRoot(dir: File): File? = withContext(Dispatchers.IO) {
        if (!dir.isDirectory) return@withContext null
        val res = runGit(dir, listOf("rev-parse", "--show-toplevel"))
        if (res.exitCode != 0) return@withContext null
        val path = res.stdout.trim()
        if (path.isEmpty()) null else File(path).canonicalFile
    }

    suspend fun create(dir: File, agentId: String): Result<CreatedWorktree> = withContext(Dispatchers.IO) {
        if (!dir.isDirectory) {
            return@withContext Result.failure(IllegalStateException("工作目录不存在，无法创建 git worktree 隔离。"))
        }
        if (runGit(workDir = null, listOf("--version")).exitCode != 0) {
            return@withContext Result.failure(IllegalStateException("当前环境未检测到 git 命令，不支持 worktree 隔离。"))
        }
        val repoRoot = resolveRepoRoot(dir)
            ?: return@withContext Result.failure(IllegalStateException("当前工作目录不在 Git 仓库内，不支持 worktree 隔离。"))
        val headRes = runGit(repoRoot, listOf("rev-parse", "HEAD"))
        if (headRes.exitCode != 0 || headRes.stdout.isBlank()) {
            return@withContext Result.failure(IllegalStateException("当前 Git 仓库尚无提交（HEAD 不存在），无法创建 worktree 隔离。"))
        }
        val baseCommit = headRes.stdout.trim()
        val shortId = sanitizeId(agentId)
        val parentDir = File(repoRoot, WORKTREE_PARENT_DIR).apply { mkdirs() }
        val worktreeDir = File(parentDir, shortId)
        val branchName = "mio/subagent-$shortId"

        val addRes = runGit(repoRoot, listOf("worktree", "add", "-b", branchName, worktreeDir.path, baseCommit))
        if (addRes.exitCode != 0) {
            val detail = (addRes.stderr.ifBlank { addRes.stdout }).trim().ifBlank { "exit=${addRes.exitCode}" }
            return@withContext Result.failure(IllegalStateException("创建 git worktree 失败：$detail"))
        }
        Result.success(
            CreatedWorktree(
                repoRoot = repoRoot,
                worktreeDir = worktreeDir.canonicalFile,
                branchName = branchName,
                baseCommit = baseCommit,
            ),
        )
    }

    suspend fun list(repoRoot: File): List<File> = withContext(Dispatchers.IO) {
        val res = runGit(repoRoot, listOf("worktree", "list", "--porcelain"))
        if (res.exitCode != 0) return@withContext emptyList()
        res.stdout.lineSequence()
            .filter { it.startsWith("worktree ") }
            .map { File(it.removePrefix("worktree ").trim()).canonicalFile }
            .toList()
    }

    // 子代理结束时收口：若工作树既无未提交修改也无新提交则自动移除；否则保留工作树与分支并回报位置。
    suspend fun finish(
        repoRoot: File,
        worktreeDir: File,
        branchName: String,
        baseCommit: String,
    ): WorktreeFinishOutcome = withContext(Dispatchers.IO) {
        if (!worktreeDir.isDirectory) {
            cleanupBranchAndPrune(repoRoot, branchName)
            return@withContext WorktreeFinishOutcome.Cleaned
        }
        val statusRes = runGit(worktreeDir, listOf("status", "--porcelain"))
        val dirtyLines = if (statusRes.exitCode == 0) {
            statusRes.stdout.lineSequence().filter { it.isNotBlank() }.toList()
        } else {
            emptyList()
        }
        val commitRes = runGit(worktreeDir, listOf("rev-list", "--count", "$baseCommit..HEAD"))
        val newCommits = if (commitRes.exitCode == 0) commitRes.stdout.trim().toIntOrNull() ?: 0 else 0

        if (dirtyLines.isEmpty() && newCommits == 0) {
            forceRemove(repoRoot, worktreeDir, branchName)
            WorktreeFinishOutcome.Cleaned
        } else {
            val parts = buildList {
                if (newCommits > 0) add("新增 $newCommits 个提交")
                if (dirtyLines.isNotEmpty()) add("${dirtyLines.size} 处未提交变更")
            }
            WorktreeFinishOutcome.Preserved(
                worktreePath = worktreeDir.path.replace('\\', '/'),
                branchName = branchName,
                summary = parts.joinToString("，"),
            )
        }
    }

    suspend fun forceRemove(
        repoRoot: File,
        worktreeDir: File,
        branchName: String? = null,
    ): Boolean = withContext(Dispatchers.IO) {
        val removeRes = runGit(repoRoot, listOf("worktree", "remove", "--force", worktreeDir.path))
        if (removeRes.exitCode != 0 && worktreeDir.exists()) {
            FileOps.deleteTreeNoFollow(worktreeDir)
        }
        cleanupBranchAndPrune(repoRoot, branchName)
        val parentDir = File(repoRoot, WORKTREE_PARENT_DIR)
        if (parentDir.isDirectory && parentDir.list().isNullOrEmpty()) {
            parentDir.delete()
        }
        !worktreeDir.exists()
    }

    private fun cleanupBranchAndPrune(repoRoot: File, branchName: String?) {
        runGit(repoRoot, listOf("worktree", "prune"))
        if (!branchName.isNullOrBlank()) {
            runGit(repoRoot, listOf("branch", "-D", branchName))
        }
    }

    private fun sanitizeId(agentId: String): String {
        val cleaned = agentId.replace(Regex("[^a-zA-Z0-9_-]"), "").take(12).trim('-', '_')
        return cleaned.ifEmpty { UUID.randomUUID().toString().take(8) }
    }

    private data class GitResult(val exitCode: Int, val stdout: String, val stderr: String)

    private fun runGit(workDir: File?, args: List<String>): GitResult {
        return try {
            val pb = ProcessBuilder(listOf("git") + args)
            if (workDir != null) pb.directory(workDir)
            pb.environment()["GIT_TERMINAL_PROMPT"] = "0"
            val proc = pb.start()
            val outFuture = java.util.concurrent.CompletableFuture.supplyAsync {
                readStreamBoundedAndDrain(proc.inputStream, MAX_GIT_CAPTURE_BYTES)
            }
            val errFuture = java.util.concurrent.CompletableFuture.supplyAsync {
                readStreamBoundedAndDrain(proc.errorStream, MAX_GIT_CAPTURE_BYTES)
            }
            val finished = proc.waitFor(GIT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            if (!finished) {
                proc.destroyForcibly()
                val stdout = runCatching { outFuture.get(1, TimeUnit.SECONDS) }.getOrDefault("")
                val stderr = runCatching { errFuture.get(1, TimeUnit.SECONDS) }.getOrDefault("")
                GitResult(-1, stdout, stderr.ifBlank { "git 命令超时" })
            } else {
                val stdout = runCatching { outFuture.get(2, TimeUnit.SECONDS) }.getOrDefault("")
                val stderr = runCatching { errFuture.get(2, TimeUnit.SECONDS) }.getOrDefault("")
                GitResult(proc.exitValue(), stdout, stderr)
            }
        } catch (e: Exception) {
            GitResult(-1, "", e.message ?: e.javaClass.simpleName)
        }
    }

    private fun readStreamBoundedAndDrain(stream: java.io.InputStream, maxBytes: Int): String {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var captured = 0
        stream.use { input ->
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                val remain = maxBytes - captured
                if (remain > 0) {
                    val take = minOf(n, remain)
                    out.write(buf, 0, take)
                    captured += take
                }
            }
        }
        return out.toString(Charsets.UTF_8.name())
    }

    private const val MAX_GIT_CAPTURE_BYTES = 256 * 1024
}
