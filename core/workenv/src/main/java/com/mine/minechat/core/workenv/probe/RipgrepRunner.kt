package com.mine.minechat.core.workenv.probe

import com.mine.minechat.core.workenv.filecore.GrepHit
import com.mine.minechat.core.workenv.filecore.WorkEnvLimits
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** rg 运行结果三分：命中 / 无命中（exit 1 是 rg 的正常语义）/ 失败（exit≥2、超时、IO——上层回落 Kotlin）。 */
sealed interface RgOutcome {
    data class Hits(val hits: List<GrepHit>, val truncated: Boolean) : RgOutcome
    data object NoHits : RgOutcome
    data class Failure(val reason: String) : RgOutcome
}

/** rg --files 结果二分。 */
sealed interface RgFilesOutcome {
    data class Files(val relPaths: List<String>) : RgFilesOutcome
    data class Failure(val reason: String) : RgFilesOutcome
}

/**
 * ripgrep 进程运行器（L1 引擎）。安全契约（方案 D6）：
 * - **argv 数组式** ProcessBuilder，零 shell 参与——模型的 pattern/glob 只进参数位，永不进命令行字符串；
 * - 搜索路径 = 工作目录（cwd = 工作区根）下的**相对路径**，且该相对路径已由上层 PathGuard 校验；
 * - pattern 走 `-e` 显式选项位（防 `-` 开头被当选项）；
 * - 读取有上限（命中满额即 destroyForcibly，防大输出撑爆内存）+ 总时限 [WorkEnvLimits.RG_TIMEOUT_MS]。
 *
 * exit 语义：0 = 有命中 / 1 = 无命中（正常）/ ≥2 = 错误（模式非法、IO……）⇒ [RgOutcome.Failure]，
 * 上层回落 Kotlin 引擎（Kotlin Regex 会把非法模式抛成可读错误交给工具层）。
 */
class RipgrepRunner(private val binary: File?) {

    val available: Boolean get() = binary != null

    fun grep(
        root: File,
        startRel: String?,
        pattern: String,
        ignoreCase: Boolean,
        globPattern: String?,
        maxResults: Int,
    ): RgOutcome {
        val rg = binary ?: return RgOutcome.Failure("ripgrep 不在场")
        val argv = grepArgv(rg.absolutePath, pattern, ignoreCase, globPattern) + (startRel ?: ".")
        return when (val result = runCapped(argv, root, maxResults)) {
            is RunResult.Ok -> parseHits(result.lines, maxResults)
            is RunResult.Error -> RgOutcome.Failure(result.reason)
        }
    }

    fun listFiles(root: File, startRel: String?, globPattern: String?): RgFilesOutcome {
        val rg = binary ?: return RgFilesOutcome.Failure("ripgrep 不在场")
        val argv = filesArgv(rg.absolutePath, globPattern) + (startRel ?: ".")
        return when (val result = runCapped(argv, root, WorkEnvLimits.LIST_MAX_ENTRIES)) {
            is RunResult.Ok -> RgFilesOutcome.Files(result.lines)
            is RunResult.Error -> RgFilesOutcome.Failure(result.reason)
        }
    }

    // ---- 进程执行：读满即杀 + 总时限 ----

    private sealed interface RunResult {
        data class Ok(val lines: List<String>) : RunResult
        data class Error(val reason: String) : RunResult
    }

    /** 收集 stdout 至多 [cap]+1 行（+1 判截断）；exit≥2 / 超时 / IO 异常 = Error。 */
    private fun runCapped(argv: List<String>, cwd: File, cap: Int): RunResult {
        val executor = Executors.newSingleThreadExecutor()
        var process: Process? = null
        try {
            process = ProcessBuilder(argv).directory(cwd).redirectErrorStream(false).start()
            val proc = process
            val future = executor.submit<List<String>> {
                val out = mutableListOf<String>()
                proc.inputStream.bufferedReader(Charsets.UTF_8).useLines { lines ->
                    for (line in lines) {
                        if (out.size > cap) break
                        out += line
                    }
                }
                out
            }
            val lines = future.get(WorkEnvLimits.RG_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            val finished = proc.waitFor(200, TimeUnit.MILLISECONDS)
            if (!finished) return RunResult.Error("ripgrep 未正常退出")
            val exit = proc.exitValue()
            return when {
                exit == 0 || exit == 1 -> RunResult.Ok(lines)
                else -> RunResult.Error("ripgrep exit=$exit: ${proc.errorStream.bufferedReader().readText().take(200)}")
            }
        } catch (e: java.util.concurrent.TimeoutException) {
            return RunResult.Error("ripgrep 超时（${WorkEnvLimits.RG_TIMEOUT_MS}ms）")
        } catch (e: Exception) {
            return RunResult.Error("ripgrep 运行失败: ${e.message ?: e.javaClass.simpleName}")
        } finally {
            process?.destroyForcibly()
            executor.shutdownNow()
        }
    }

    /** rg 行 `path:lineno:text` → [GrepHit]（路径含冒号时贪婪取最后一个 :行号: 组合）。 */
    private fun parseHits(lines: List<String>, maxResults: Int): RgOutcome {
        if (lines.isEmpty()) return RgOutcome.NoHits
        val hits = mutableListOf<GrepHit>()
        for (line in lines) {
            val match = HIT_LINE.find(line) ?: continue
            val (path, number, text) = match.destructured
            hits += GrepHit(path, number.toIntOrNull() ?: continue, text)
            if (hits.size >= maxResults) {
                // runCapped 至多收 maxResults+1 行 ⇒ 行数超满额 = 后面还有命中被截
                return RgOutcome.Hits(hits, truncated = lines.size > maxResults)
            }
        }
        return if (hits.isEmpty()) RgOutcome.NoHits else RgOutcome.Hits(hits, truncated = false)
    }

    companion object {
        private val HIT_LINE = Regex("^(.+):(\\d+):(.*)$")

        /** grep argv 构造（纯函数，供单测钉形）：`--hidden --no-ignore` 对齐 Kotlin 回退语义（工作区不是 git 仓库，用户期望搜到所有文件）。 */
        fun grepArgv(rgPath: String, pattern: String, ignoreCase: Boolean, globPattern: String?): List<String> =
            buildList {
                add(rgPath)
                addAll(
                    listOf(
                        "--line-number", "--no-heading", "--color", "never",
                        "--hidden", "--no-ignore",
                        "--max-filesize", WorkEnvLimits.GREP_MAX_FILE_BYTES.toString(),
                        "--max-columns", WorkEnvLimits.MAX_LINE_CHARS.toString(), "--max-columns-preview",
                        "--path-separator", "/",
                    )
                )
                if (ignoreCase) add("-i")
                if (!globPattern.isNullOrBlank()) { add("-g"); add(globPattern) }
                add("-e"); add(pattern)
            }

        /** --files argv 构造（纯函数）：只列文件（目录条目由 Kotlin 回退补齐语义，见 SearchEngines）。 */
        fun filesArgv(rgPath: String, globPattern: String?): List<String> = buildList {
            add(rgPath)
            addAll(
                listOf(
                    "--files", "--hidden", "--no-ignore", "--color", "never", "--path-separator", "/",
                )
            )
            if (!globPattern.isNullOrBlank()) { add("-g"); add(globPattern) }
        }
    }
}
