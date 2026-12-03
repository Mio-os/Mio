package com.mine.mio.core.workenv.probe

import com.mine.mio.core.workenv.filecore.GrepFileCount
import com.mine.mio.core.workenv.filecore.GrepHit
import com.mine.mio.core.workenv.filecore.KotlinSearch
import com.mine.mio.core.workenv.filecore.WorkEnvLimits
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

// grep 执行模式：content 走 --json 精确解析，files 走 -l，count 走 -c（不再截断单文件命中数）
enum class GrepMode { CONTENT, FILES_WITH_MATCHES, COUNT }

// grep 参数包（双轨引擎共用）
data class GrepOptions(
    val ignoreCase: Boolean = false,
    val globPattern: String? = null,
    val mode: GrepMode = GrepMode.CONTENT,
    val multiline: Boolean = false,
    val fileType: String? = null,
    val includeHidden: Boolean = false,
    val noIgnore: Boolean = false,
    val maxResults: Int = WorkEnvLimits.SEARCH_MAX_RESULTS,
)

// rg 运行结果三分：命中 / 无命中（exit 1 是 rg 正常语义）/ 失败（exit≥2、超时、IO——上层回落 Kotlin）
sealed interface RgOutcome {
    data class Hits(val hits: List<GrepHit>, val truncated: Boolean) : RgOutcome
    data class Files(val files: List<String>, val truncated: Boolean) : RgOutcome
    data class Counts(val counts: List<GrepFileCount>, val truncated: Boolean) : RgOutcome
    data object NoHits : RgOutcome
    data class Failure(val reason: String) : RgOutcome
}

// rg --files 结果二分
sealed interface RgFilesOutcome {
    data class Files(val relPaths: List<String>, val truncated: Boolean = false) : RgFilesOutcome
    data class Failure(val reason: String) : RgFilesOutcome
}

// ripgrep 进程运行器：argv 数组式 ProcessBuilder（零 shell 参与，pattern 只进 -e 参数位），
// CONTENT 模式使用 --json 根除冒号解析歧义，FILES/COUNT 直传 -l/-c 保证语义完整；
// 并发排空 stderr 防死锁，读满上限直接收口不误判 SIGPIPE/broken pipe 为失败。
class RipgrepRunner(private val binaryProvider: () -> File?) {

    constructor(binary: File?) : this({ binary })

    val available: Boolean get() = binaryProvider() != null
    val binaryFile: File? get() = binaryProvider()

    fun grep(
        root: File,
        startRel: String?,
        pattern: String,
        ignoreCase: Boolean,
        globPattern: String?,
        maxResults: Int,
    ): RgOutcome = grep(
        root = root,
        startRel = startRel,
        pattern = pattern,
        options = GrepOptions(
            ignoreCase = ignoreCase,
            globPattern = globPattern,
            maxResults = maxResults,
        ),
    )

    fun grep(
        root: File,
        startRel: String?,
        pattern: String,
        options: GrepOptions,
    ): RgOutcome {
        val rg = binaryProvider() ?: return RgOutcome.Failure("ripgrep 不在场")
        val argv = grepArgv(rg.absolutePath, pattern, options) + listOf("--", startRel ?: ".")
        val lineCap = when (options.mode) {
            // --json 每个命中文件会附 begin/end/summary 等非 match 记录，放宽读取行数帽避免误截断
            GrepMode.CONTENT -> (options.maxResults * 4 + 64).coerceAtLeast(256)
            GrepMode.FILES_WITH_MATCHES, GrepMode.COUNT -> options.maxResults
        }
        return when (val result = runCapped(argv, root, lineCap, stopWhenMatchCount = if (options.mode == GrepMode.CONTENT) options.maxResults else null)) {
            is RunResult.Ok -> when (options.mode) {
                GrepMode.CONTENT -> parseJsonHits(result.lines, options.maxResults, result.capped)
                GrepMode.FILES_WITH_MATCHES -> parseFileLines(result.lines, options.maxResults, result.capped)
                GrepMode.COUNT -> parseCountLines(result.lines, options.maxResults, result.capped)
            }
            is RunResult.Error -> RgOutcome.Failure(result.reason)
        }
    }

    fun listFiles(
        root: File,
        startRel: String?,
        globPattern: String?,
        includeHidden: Boolean = false,
        noIgnore: Boolean = false,
        maxEntries: Int = WorkEnvLimits.LIST_MAX_ENTRIES,
    ): RgFilesOutcome {
        val rg = binaryProvider() ?: return RgFilesOutcome.Failure("ripgrep 不在场")
        val argv = filesArgv(rg.absolutePath, globPattern, includeHidden, noIgnore) + listOf("--", startRel ?: ".")
        return when (val result = runCapped(argv, root, maxEntries)) {
            is RunResult.Ok -> RgFilesOutcome.Files(
                relPaths = result.lines.map { normalizeRelPath(it) }.filter { it.isNotEmpty() },
                truncated = result.capped,
            )
            is RunResult.Error -> RgFilesOutcome.Failure(result.reason)
        }
    }

    // ---- 进程执行：并发排空 stderr + 满额安全收口 + 总时限 ----

    private sealed interface RunResult {
        data class Ok(val lines: List<String>, val capped: Boolean) : RunResult
        data class Error(val reason: String) : RunResult
    }

    private fun runCapped(
        argv: List<String>,
        cwd: File,
        cap: Int,
        stopWhenMatchCount: Int? = null,
    ): RunResult {
        val executor = Executors.newFixedThreadPool(2)
        var process: Process? = null
        try {
            process = ProcessBuilder(argv).directory(cwd).redirectErrorStream(false).start()
            val proc = process
            val stderrFuture = executor.submit<String> {
                runCatching {
                    val sb = StringBuilder()
                    proc.errorStream.bufferedReader(Charsets.UTF_8).use { reader ->
                        val buf = CharArray(1024)
                        while (true) {
                            val n = reader.read(buf)
                            if (n < 0) break
                            if (sb.length < 400) sb.append(buf, 0, minOf(n, 400 - sb.length))
                        }
                    }
                    sb.toString()
                }.getOrDefault("")
            }
            val stdoutFuture = executor.submit<Pair<List<String>, Boolean>> {
                val out = mutableListOf<String>()
                var capped = false
                var matchCount = 0
                proc.inputStream.bufferedReader(Charsets.UTF_8).useLines { lines ->
                    for (line in lines) {
                        if (stopWhenMatchCount != null) {
                            if (isJsonMatchLine(line)) {
                                if (matchCount >= stopWhenMatchCount) {
                                    capped = true
                                    break
                                }
                                matchCount++
                                out += line
                            }
                            if (out.size > cap) {
                                capped = true
                                break
                            }
                        } else {
                            if (out.size >= cap) {
                                capped = true
                                break
                            }
                            out += line
                        }
                    }
                }
                out to capped
            }
            val (lines, capped) = stdoutFuture.get(WorkEnvLimits.RG_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            if (capped) {
                // 已读满目标上限：直接回收子进程并返回成功，绝不把 SIGPIPE/broken pipe 误判成失败回退 Kotlin
                proc.destroyForcibly()
                return RunResult.Ok(lines, capped = true)
            }
            val finished = proc.waitFor(1_000, TimeUnit.MILLISECONDS)
            if (!finished) return RunResult.Error("ripgrep 未正常退出")
            val exit = proc.exitValue()
            val stderrText = runCatching { stderrFuture.get(200, TimeUnit.MILLISECONDS) }.getOrDefault("")
            return when {
                exit == 0 || exit == 1 -> RunResult.Ok(lines, capped = false)
                else -> RunResult.Error("ripgrep exit=$exit: ${stderrText.take(200)}")
            }
        } catch (e: java.util.concurrent.TimeoutException) {
            return RunResult.Error("ripgrep 超时（${WorkEnvLimits.RG_TIMEOUT_MS}ms）")
        } catch (e: InterruptedException) {
            throw e
        } catch (e: Exception) {
            return RunResult.Error("ripgrep 运行失败: ${e.message ?: e.javaClass.simpleName}")
        } finally {
            process?.destroyForcibly()
            executor.shutdownNow()
        }
    }

    // 解析 rg --json 的 match 记录（完全免疫文件名含冒号与正文含时间戳/URL 冒号）
    internal fun parseJsonHits(lines: List<String>, maxResults: Int, streamCapped: Boolean = false): RgOutcome {
        if (lines.isEmpty()) return RgOutcome.NoHits
        val hits = mutableListOf<GrepHit>()
        var extra = streamCapped
        for (line in lines) {
            val hit = parseSingleJsonMatch(line) ?: continue
            if (hits.size >= maxResults) {
                extra = true
                break
            }
            hits += hit
        }
        return if (hits.isEmpty()) RgOutcome.NoHits else RgOutcome.Hits(hits, truncated = extra)
    }

    internal fun parseFileLines(lines: List<String>, maxFiles: Int, streamCapped: Boolean = false): RgOutcome {
        val files = lines.asSequence().map { normalizeRelPath(it) }.filter { it.isNotEmpty() }.distinct().toList()
        if (files.isEmpty()) return RgOutcome.NoHits
        val truncated = streamCapped || files.size > maxFiles
        return RgOutcome.Files(files.take(maxFiles), truncated = truncated)
    }

    internal fun parseCountLines(lines: List<String>, maxFiles: Int, streamCapped: Boolean = false): RgOutcome {
        val counts = mutableListOf<GrepFileCount>()
        var extra = streamCapped
        for (raw in lines) {
            val line = raw.trimEnd('\r')
            if (line.isBlank()) continue
            val m = COUNT_LINE.matchEntire(line) ?: continue
            val path = normalizeRelPath(m.groupValues[1])
            val count = m.groupValues[2].toIntOrNull() ?: continue
            if (counts.size >= maxFiles) {
                extra = true
                break
            }
            counts += GrepFileCount(path, count)
        }
        return if (counts.isEmpty()) RgOutcome.NoHits else RgOutcome.Counts(counts, truncated = extra)
    }

    // 兼容特权桥走纯文本/JSON 两种回传：优先按 JSON，失败再按非贪婪路径兜底
    internal fun parseHits(lines: List<String>, maxResults: Int): RgOutcome {
        if (lines.isEmpty()) return RgOutcome.NoHits
        val firstTrim = lines.firstOrNull { it.isNotBlank() }?.trimStart()
        if (firstTrim != null && firstTrim.startsWith("{")) {
            return parseJsonHits(lines, maxResults)
        }
        val hits = mutableListOf<GrepHit>()
        for (line in lines) {
            val match = FALLBACK_HIT_LINE.matchEntire(line) ?: continue
            val path = normalizeRelPath(match.groupValues[1])
            val number = match.groupValues[2].toIntOrNull() ?: continue
            val text = match.groupValues[3]
            hits += GrepHit(path, number, KotlinSearch.truncateLine(text))
            if (hits.size >= maxResults) {
                return RgOutcome.Hits(hits, truncated = lines.size > maxResults)
            }
        }
        return if (hits.isEmpty()) RgOutcome.NoHits else RgOutcome.Hits(hits, truncated = false)
    }

    private fun isJsonMatchLine(line: String): Boolean = line.contains("\"type\":\"match\"")

    private fun parseSingleJsonMatch(line: String): GrepHit? {
        if (!isJsonMatchLine(line)) return null
        return runCatching {
            val obj = json.parseToJsonElement(line).jsonObject
            if (obj["type"]?.jsonPrimitive?.contentOrNull != "match") return null
            val data = obj["data"]?.jsonObject ?: return null
            val pathObj = data["path"]?.jsonObject ?: return null
            val rawPath = pathObj["text"]?.jsonPrimitive?.contentOrNull ?: return null
            val lineNo = data["line_number"]?.jsonPrimitive?.intOrNull ?: return null
            val linesObj = data["lines"]?.jsonObject
            val rawText = linesObj?.get("text")?.jsonPrimitive?.contentOrNull
                ?.trimEnd('\r', '\n')
                ?: "[non-UTF8 line]"
            GrepHit(
                relPath = normalizeRelPath(rawPath),
                lineNumber = lineNo,
                text = KotlinSearch.truncateLine(rawText),
            )
        }.getOrNull()
    }

    companion object {
        private val json = Json { ignoreUnknownKeys = true }
        private val COUNT_LINE = Regex("^(.+):(\\d+)$")
        private val FALLBACK_HIT_LINE = Regex("^(.+?):(\\d+):(.*)$")

        private fun normalizeRelPath(raw: String): String =
            raw.trim().replace('\\', '/').removePrefix("./")

        // 兼容旧 4 参签名
        fun grepArgv(rgPath: String, pattern: String, ignoreCase: Boolean, globPattern: String?): List<String> =
            grepArgv(rgPath, pattern, GrepOptions(ignoreCase = ignoreCase, globPattern = globPattern))

        // grep argv 构造（纯函数）：默认尊重 .gitignore 且永不深入 .git；pattern 走 -e 显式位
        fun grepArgv(rgPath: String, pattern: String, options: GrepOptions): List<String> = buildList {
            add(rgPath)
            when (options.mode) {
                GrepMode.CONTENT -> add("--json")
                GrepMode.FILES_WITH_MATCHES -> addAll(listOf("--files-with-matches", "--color", "never"))
                GrepMode.COUNT -> addAll(listOf("--count", "--with-filename", "--color", "never"))
            }
            addAll(
                listOf(
                    "--max-filesize", WorkEnvLimits.GREP_MAX_FILE_BYTES.toString(),
                    "--path-separator", "/",
                    "-g", "!.git",
                    "-g", "!.git/**",
                ),
            )
            if (options.includeHidden) add("--hidden")
            if (options.noIgnore) add("--no-ignore")
            if (options.ignoreCase) add("-i")
            if (options.multiline) addAll(listOf("-U", "--multiline-dotall"))
            if (!options.fileType.isNullOrBlank()) { add("-t"); add(options.fileType.trim()) }
            if (!options.globPattern.isNullOrBlank()) { add("-g"); add(options.globPattern) }
            add("-e"); add(pattern)
        }

        // --files argv 构造（纯函数）：默认尊重 .gitignore，始终排除 .git
        fun filesArgv(
            rgPath: String,
            globPattern: String?,
            includeHidden: Boolean = false,
            noIgnore: Boolean = false,
        ): List<String> = buildList {
            add(rgPath)
            addAll(
                listOf(
                    "--files",
                    "--color", "never",
                    "--path-separator", "/",
                    "-g", "!.git",
                    "-g", "!.git/**",
                ),
            )
            if (includeHidden) add("--hidden")
            if (noIgnore) add("--no-ignore")
            if (!globPattern.isNullOrBlank()) { add("-g"); add(globPattern) }
        }
    }
}
