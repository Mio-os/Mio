package com.mine.mio.core.workenv.probe

import com.mine.mio.core.model.WorkEnvFileEntry
import com.mine.mio.core.workenv.env.PrivilegedFileBridge
import com.mine.mio.core.workenv.env.PrivilegedFileOps
import com.mine.mio.core.workenv.filecore.GlobMatcher
import com.mine.mio.core.workenv.filecore.GrepFileCount
import com.mine.mio.core.workenv.filecore.GrepHit
import com.mine.mio.core.workenv.filecore.KotlinSearch
import com.mine.mio.core.workenv.filecore.SkippedLargeFile
import com.mine.mio.core.workenv.filecore.WorkEnvLimits
import java.io.File

// grep 结果 + 实际生效引擎名 + 被阈值跳过的大文件列表（绝不静默丢弃）
data class GrepOutcome(
    val hits: List<GrepHit> = emptyList(),
    val truncated: Boolean = false,
    val engine: String,
    val files: List<String> = emptyList(),
    val counts: List<GrepFileCount> = emptyList(),
    val skippedLargeFiles: List<SkippedLargeFile> = emptyList(),
)

// glob 结果 + 实际生效引擎名 + 是否超扫描硬上限截断
data class GlobOutcome(
    val entries: List<WorkEnvFileEntry>,
    val engine: String,
    val truncated: Boolean = false,
)

// 搜索引擎选择器（降级链执行点）：ripgrep 在场先跑，任何失败即时回落 Kotlin（尾注 engine）。
// 两侧支持单文件/目录 grep、三模式原生语义、花括号 glob 展开、外部软链安全与按修改时间倒序排列。
class SearchEngines(
    private val ripgrep: RipgrepRunner,
    private val privilegedBridge: PrivilegedFileBridge? = null,
) {

    fun grep(
        root: File,
        startRel: String?,
        pattern: String,
        ignoreCase: Boolean,
        globPattern: String?,
        maxResults: Int = WorkEnvLimits.SEARCH_MAX_RESULTS,
    ): GrepOutcome = grep(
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
    ): GrepOutcome {
        val start = startTarget(root, startRel)
        val globRegex = options.globPattern?.takeIf { it.isNotBlank() }?.let { GlobMatcher.toRegex(it) }
        val isUnreadableLocal = (!start.exists() || !start.canRead()) && privilegedBridge?.isActive() == true
        if (isUnreadableLocal) {
            val rg = ripgrep.binaryFile
            if (rg != null) {
                val argv = RipgrepRunner.grepArgv(rg.absolutePath, pattern, options) + listOf("--", startRel ?: ".")
                val res = privilegedBridge.runRipgrep(argv, root.path, options.maxResults)
                if (res != null && (res.first == 0 || res.first == 1)) {
                    return toOutcome(parsePrivileged(options.mode, res.second, options.maxResults), ENGINE_RIPGREP, emptyList())
                }
            }
        }
        val oversized = if (start.exists() && start.canRead()) {
            KotlinSearch.findOversizedFiles(
                root = root,
                start = start,
                globRegex = globRegex,
                globPattern = options.globPattern,
                maxFileBytes = WorkEnvLimits.GREP_MAX_FILE_BYTES,
                includeHidden = options.includeHidden,
                noIgnore = options.noIgnore,
                fileType = options.fileType,
            )
        } else {
            emptyList()
        }
        if (ripgrep.available) {
            when (val outcome = ripgrep.grep(root, startRel, pattern, options)) {
                is RgOutcome.Hits, is RgOutcome.Files, is RgOutcome.Counts, is RgOutcome.NoHits ->
                    return toOutcome(outcome, ENGINE_RIPGREP, oversized)
                is RgOutcome.Failure -> Unit // 落下去走 Kotlin 回退
            }
        }
        val regexOptions = buildSet {
            if (options.ignoreCase) add(RegexOption.IGNORE_CASE)
            if (options.multiline) {
                add(RegexOption.MULTILINE)
                add(RegexOption.DOT_MATCHES_ALL)
            }
        }
        val regex = Regex(pattern, regexOptions)
        val kt = when (options.mode) {
            GrepMode.CONTENT -> KotlinSearch.grepContent(
                root = root,
                start = start,
                regex = regex,
                globRegex = globRegex,
                globPattern = options.globPattern,
                maxResults = options.maxResults,
                includeHidden = options.includeHidden,
                noIgnore = options.noIgnore,
                multiline = options.multiline,
                fileType = options.fileType,
            )
            GrepMode.FILES_WITH_MATCHES -> KotlinSearch.grepFilesWithMatches(
                root = root,
                start = start,
                regex = regex,
                globRegex = globRegex,
                globPattern = options.globPattern,
                maxFiles = options.maxResults,
                includeHidden = options.includeHidden,
                noIgnore = options.noIgnore,
                multiline = options.multiline,
                fileType = options.fileType,
            )
            GrepMode.COUNT -> KotlinSearch.grepCounts(
                root = root,
                start = start,
                regex = regex,
                globRegex = globRegex,
                globPattern = options.globPattern,
                maxFiles = options.maxResults,
                includeHidden = options.includeHidden,
                noIgnore = options.noIgnore,
                multiline = options.multiline,
                fileType = options.fileType,
            )
        }
        return GrepOutcome(
            hits = kt.hits,
            truncated = kt.truncated,
            engine = ENGINE_KOTLIN,
            files = kt.files,
            counts = kt.counts,
            skippedLargeFiles = kt.skippedLargeFiles,
        )
    }

    fun glob(
        root: File,
        startRel: String?,
        pattern: String,
        maxEntries: Int = WorkEnvLimits.LIST_MAX_ENTRIES,
        includeHidden: Boolean = false,
        noIgnore: Boolean = false,
    ): GlobOutcome {
        val start = startTarget(root, startRel)
        if ((!start.isDirectory || !start.canRead()) && privilegedBridge?.isActive() == true) {
            val rg = ripgrep.binaryFile
            if (rg != null) {
                val argv = RipgrepRunner.filesArgv(rg.absolutePath, pattern, includeHidden, noIgnore) + listOf("--", startRel ?: ".")
                val res = privilegedBridge.runRipgrep(argv, root.path, maxEntries)
                if (res != null && (res.first == 0 || res.first == 1)) {
                    val entries = res.second
                        .asSequence()
                        .map { it.trim().replace('\\', '/').removePrefix("./") }
                        .filter { it.isNotEmpty() }
                        .take(maxEntries)
                        .map { rel ->
                            val full = File(root, rel)
                            val st = privilegedBridge.stat(full.path)
                            WorkEnvFileEntry(
                                name = full.name,
                                relPath = rel,
                                isDirectory = st.isDirectory,
                                sizeBytes = st.sizeBytes,
                                lastModified = st.lastModifiedMs,
                            )
                        }
                        .sortedWith(compareByDescending<WorkEnvFileEntry> { it.lastModified }.thenBy { it.relPath })
                        .toList()
                    return GlobOutcome(entries, ENGINE_RIPGREP)
                }
            }
        }
        if (ripgrep.available) {
            when (val outcome = ripgrep.listFiles(root, startRel, pattern, includeHidden, noIgnore, maxEntries = maxEntries)) {
                is RgFilesOutcome.Files -> {
                    val entries = outcome.relPaths
                        .take(maxEntries)
                        .mapNotNull { rel ->
                            val f = File(root, rel)
                            if (!f.exists()) null else toEntry(rel, f)
                        }
                        .sortedWith(compareByDescending<WorkEnvFileEntry> { it.lastModified }.thenBy { it.relPath })
                    return GlobOutcome(entries, ENGINE_RIPGREP, truncated = outcome.truncated)
                }
                is RgFilesOutcome.Failure -> Unit // 落下去走 Kotlin 回退
            }
        }
        val regex = GlobMatcher.toRegex(pattern)
        val probe = KotlinSearch.globWalk(
            root = root,
            start = start,
            regex = regex,
            pattern = pattern,
            maxEntries = (maxEntries + 1).coerceAtMost(Int.MAX_VALUE),
            includeHidden = includeHidden,
            noIgnore = noIgnore,
        )
        val truncated = probe.size > maxEntries
        return GlobOutcome(probe.take(maxEntries), ENGINE_KOTLIN, truncated = truncated)
    }

    private fun parsePrivileged(mode: GrepMode, lines: List<String>, maxResults: Int): RgOutcome = when (mode) {
        GrepMode.CONTENT -> ripgrep.parseHits(lines, maxResults)
        GrepMode.FILES_WITH_MATCHES -> ripgrep.parseFileLines(lines, maxResults)
        GrepMode.COUNT -> ripgrep.parseCountLines(lines, maxResults)
    }

    private fun toOutcome(rg: RgOutcome, engine: String, skipped: List<SkippedLargeFile>): GrepOutcome = when (rg) {
        is RgOutcome.Hits -> GrepOutcome(hits = rg.hits, truncated = rg.truncated, engine = engine, skippedLargeFiles = skipped)
        is RgOutcome.Files -> GrepOutcome(files = rg.files, truncated = rg.truncated, engine = engine, skippedLargeFiles = skipped)
        is RgOutcome.Counts -> GrepOutcome(counts = rg.counts, truncated = rg.truncated, engine = engine, skippedLargeFiles = skipped)
        is RgOutcome.NoHits, is RgOutcome.Failure -> GrepOutcome(engine = engine, skippedLargeFiles = skipped)
    }

    private fun startTarget(root: File, startRel: String?): File {
        val canonRoot = PrivilegedFileOps.safeCanonical(root)
        return if (startRel.isNullOrBlank()) canonRoot else File(canonRoot, startRel)
    }

    // 保留逻辑相对路径 rel（防指向 root 外部的符号链接调用 canonicalFile.relativeTo 崩溃）
    private fun toEntry(rel: String, file: File) = WorkEnvFileEntry(
        name = file.name,
        relPath = rel.replace('\\', '/').removePrefix("./"),
        isDirectory = file.isDirectory,
        sizeBytes = if (file.isFile) file.length() else 0L,
        lastModified = file.lastModified(),
    )

    companion object {
        const val ENGINE_RIPGREP = "ripgrep"
        const val ENGINE_KOTLIN = "kotlin"
    }
}
