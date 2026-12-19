package com.mine.mio.core.workenv.filecore

import com.mine.mio.core.model.WorkEnvFileEntry
import java.io.File

// 一条 grep 命中：相对路径 + 行号（1 起）+ 行内容（已截断）
data class GrepHit(
    val relPath: String,
    val lineNumber: Int,
    val text: String,
)

// 单文件计数条目（count 模式无行窗口截断，精确反映文件总命中数）
data class GrepFileCount(
    val relPath: String,
    val count: Int,
)

// 因超过扫描大小阈值而跳过的文件（绝不静默丢弃，交上层显式告警）
data class SkippedLargeFile(
    val relPath: String,
    val sizeBytes: Long,
)

// Kotlin 回退 grep 结果（含跳过的大文件清单）
data class KotlinGrepResult(
    val hits: List<GrepHit> = emptyList(),
    val files: List<String> = emptyList(),
    val counts: List<GrepFileCount> = emptyList(),
    val truncated: Boolean = false,
    val skippedLargeFiles: List<SkippedLargeFile> = emptyList(),
)

// Kotlin 回退搜索引擎（ripgrep 不在场/失败时的兜底，功能完整只是慢）：
// 逐行流式扫描 + 二进制/大文件记录跳过 + 行截断 + 条数上限 + 默认跳过 VCS/构建噪声目录。
object KotlinSearch {

    private val VCS_EXCLUDED_DIRS = setOf(".git", ".hg", ".svn")
    private val DEFAULT_IGNORED_DIRS = setOf(".git", ".hg", ".svn", "node_modules", ".gradle", "build", "__pycache__", ".venv")

    private val TYPE_EXTENSIONS: Map<String, Set<String>> = mapOf(
        "kt" to setOf("kt", "kts"),
        "kotlin" to setOf("kt", "kts"),
        "java" to setOf("java"),
        "js" to setOf("js", "mjs", "cjs", "jsx"),
        "ts" to setOf("ts", "mts", "cts", "tsx"),
        "py" to setOf("py", "pyi"),
        "python" to setOf("py", "pyi"),
        "rust" to setOf("rs"),
        "rs" to setOf("rs"),
        "go" to setOf("go"),
        "c" to setOf("c", "h"),
        "cpp" to setOf("cc", "cpp", "cxx", "hpp", "hh", "hxx", "h"),
        "md" to setOf("md", "markdown"),
        "json" to setOf("json"),
        "xml" to setOf("xml"),
        "yaml" to setOf("yaml", "yml"),
        "toml" to setOf("toml"),
        "sh" to setOf("sh", "bash", "zsh"),
        "sql" to setOf("sql"),
        "html" to setOf("html", "htm"),
        "css" to setOf("css", "scss", "less"),
    )

    // 兼容旧签名的内容 grep：返回 (命中列表, 是否因达上限截断)
    fun grep(
        root: File,
        start: File,
        regex: Regex,
        globRegex: Regex?,
        globPattern: String?,
        maxResults: Int = WorkEnvLimits.SEARCH_MAX_RESULTS,
    ): Pair<List<GrepHit>, Boolean> {
        val r = grepContent(
            root = root,
            start = start,
            regex = regex,
            globRegex = globRegex,
            globPattern = globPattern,
            maxResults = maxResults,
            maxFileBytes = WorkEnvLimits.GREP_MAX_FILE_BYTES,
            includeHidden = false,
            noIgnore = false,
            multiline = false,
            fileType = null,
        )
        return r.hits to r.truncated
    }

    fun grepContent(
        root: File,
        start: File,
        regex: Regex,
        globRegex: Regex?,
        globPattern: String?,
        maxResults: Int = WorkEnvLimits.SEARCH_MAX_RESULTS,
        maxFileBytes: Long = WorkEnvLimits.GREP_MAX_FILE_BYTES,
        includeHidden: Boolean = false,
        noIgnore: Boolean = false,
        multiline: Boolean = false,
        fileType: String? = null,
    ): KotlinGrepResult {
        val hits = mutableListOf<GrepHit>()
        val skipped = mutableListOf<SkippedLargeFile>()
        var truncated = false
        val typeExts = resolveTypeExtensions(fileType)
        for (file in walkFiles(start, includeHidden = includeHidden, noIgnore = noIgnore)) {
            if (hits.size >= maxResults) { truncated = true; break }
            val relPath = safeRelPath(root, file)
            if (!matchesFilters(relPath, file, globRegex, globPattern, typeExts)) continue
            val limitBytes = if (multiline) minOf(maxFileBytes, WorkEnvLimits.GREP_MULTILINE_MAX_BYTES) else maxFileBytes
            val len = file.length()
            if (len > limitBytes) {
                skipped += SkippedLargeFile(relPath, len)
                continue
            }
            if (isProbablyBinary(file)) continue
            if (multiline) {
                truncated = scanMultilineHits(file, relPath, regex, maxResults, hits, limitBytes) || truncated
            } else {
                truncated = scanLineHits(file, relPath, regex, maxResults, hits) || truncated
            }
        }
        return KotlinGrepResult(hits = hits, truncated = truncated, skippedLargeFiles = skipped)
    }

    // files_with_matches 专用：每个文件首次命中即停，不再浪费扫描后续行
    fun grepFilesWithMatches(
        root: File,
        start: File,
        regex: Regex,
        globRegex: Regex?,
        globPattern: String?,
        maxFiles: Int = WorkEnvLimits.SEARCH_HARD_CAP,
        maxFileBytes: Long = WorkEnvLimits.GREP_MAX_FILE_BYTES,
        includeHidden: Boolean = false,
        noIgnore: Boolean = false,
        multiline: Boolean = false,
        fileType: String? = null,
    ): KotlinGrepResult {
        val matchedFiles = mutableListOf<String>()
        val skipped = mutableListOf<SkippedLargeFile>()
        var truncated = false
        val typeExts = resolveTypeExtensions(fileType)
        for (file in walkFiles(start, includeHidden = includeHidden, noIgnore = noIgnore)) {
            val relPath = safeRelPath(root, file)
            if (!matchesFilters(relPath, file, globRegex, globPattern, typeExts)) continue
            val limitBytes = if (multiline) minOf(maxFileBytes, WorkEnvLimits.GREP_MULTILINE_MAX_BYTES) else maxFileBytes
            val len = file.length()
            if (len > limitBytes) {
                skipped += SkippedLargeFile(relPath, len)
                continue
            }
            if (isProbablyBinary(file)) continue
            val found = if (multiline) {
                runCatching { regex.containsMatchIn(readTextBounded(file, limitBytes)) }.getOrDefault(false)
            } else {
                runCatching {
                    file.useLines { lines -> lines.any { regex.containsMatchIn(it) } }
                }.getOrDefault(false)
            }
            if (found) {
                if (matchedFiles.size >= maxFiles) {
                    truncated = true
                    break
                }
                matchedFiles += relPath
            }
        }
        return KotlinGrepResult(files = matchedFiles, truncated = truncated, skippedLargeFiles = skipped)
    }

    // count 专用：单文件内无上限精确计数（不缓存行内容）
    fun grepCounts(
        root: File,
        start: File,
        regex: Regex,
        globRegex: Regex?,
        globPattern: String?,
        maxFiles: Int = WorkEnvLimits.SEARCH_HARD_CAP,
        maxFileBytes: Long = WorkEnvLimits.GREP_MAX_FILE_BYTES,
        includeHidden: Boolean = false,
        noIgnore: Boolean = false,
        multiline: Boolean = false,
        fileType: String? = null,
    ): KotlinGrepResult {
        val counts = mutableListOf<GrepFileCount>()
        val skipped = mutableListOf<SkippedLargeFile>()
        var truncated = false
        val typeExts = resolveTypeExtensions(fileType)
        for (file in walkFiles(start, includeHidden = includeHidden, noIgnore = noIgnore)) {
            val relPath = safeRelPath(root, file)
            if (!matchesFilters(relPath, file, globRegex, globPattern, typeExts)) continue
            val limitBytes = if (multiline) minOf(maxFileBytes, WorkEnvLimits.GREP_MULTILINE_MAX_BYTES) else maxFileBytes
            val len = file.length()
            if (len > limitBytes) {
                skipped += SkippedLargeFile(relPath, len)
                continue
            }
            if (isProbablyBinary(file)) continue
            val count = if (multiline) {
                runCatching { regex.findAll(readTextBounded(file, limitBytes)).count() }.getOrDefault(0)
            } else {
                runCatching {
                    file.useLines { lines -> lines.count { regex.containsMatchIn(it) } }
                }.getOrDefault(0)
            }
            if (count > 0) {
                if (counts.size >= maxFiles) {
                    truncated = true
                    break
                }
                counts += GrepFileCount(relPath, count)
            }
        }
        return KotlinGrepResult(counts = counts, truncated = truncated, skippedLargeFiles = skipped)
    }

    // glob 走树：仅匹配文件时与 rg 对齐，默认跳过 VCS/构建噪声目录，按修改时间倒序返回
    fun globWalk(
        root: File,
        start: File,
        regex: Regex,
        pattern: String,
        maxEntries: Int = WorkEnvLimits.LIST_MAX_ENTRIES,
        includeHidden: Boolean = false,
        noIgnore: Boolean = false,
    ): List<WorkEnvFileEntry> {
        val out = mutableListOf<WorkEnvFileEntry>()
        val startCanon = runCatching { start.canonicalFile }.getOrElse { start.absoluteFile }
        for (file in walkAll(start, includeHidden = includeHidden, noIgnore = noIgnore)) {
            if (out.size >= maxEntries) break
            val curCanon = runCatching { file.canonicalFile }.getOrElse { file.absoluteFile }
            if (curCanon == startCanon) continue
            val rel = safeRelPath(root, file)
            if (regex.matches(GlobMatcher.targetFor(pattern, rel))) {
                out += WorkEnvFileEntry(
                    name = file.name,
                    relPath = rel,
                    isDirectory = file.isDirectory,
                    sizeBytes = if (file.isFile) file.length() else 0L,
                    lastModified = file.lastModified(),
                )
            }
        }
        return out.sortedWith(compareByDescending<WorkEnvFileEntry> { it.lastModified }.thenBy { it.relPath })
    }

    // 深度优先文件序列（只含普通文件；显式指向单文件时直接返回该文件）
    fun walkFiles(
        start: File,
        includeHidden: Boolean = false,
        noIgnore: Boolean = false,
    ): Sequence<File> = sequence {
        if (start.isFile) { yield(start); return@sequence }
        val stack = ArrayDeque<File>()
        stack.addLast(start)
        while (stack.isNotEmpty()) {
            val dir = stack.removeLast()
            val children = dir.listFiles() ?: continue
            for (child in children.sortedBy { it.name.lowercase() }) {
                if (shouldSkipEntry(child, includeHidden, noIgnore)) continue
                when {
                    child.isDirectory -> stack.addLast(child)
                    child.isFile -> yield(child)
                }
            }
        }
    }

    // 深度优先全条目序列（文件+目录）
    fun walkAll(
        start: File,
        includeHidden: Boolean = false,
        noIgnore: Boolean = false,
    ): Sequence<File> = sequence {
        val stack = ArrayDeque<File>()
        stack.addLast(start)
        while (stack.isNotEmpty()) {
            val current = stack.removeLast()
            yield(current)
            if (current.isDirectory) {
                val children = current.listFiles() ?: continue
                children.sortedByDescending { it.name.lowercase() }.forEach { child ->
                    if (!shouldSkipEntry(child, includeHidden, noIgnore)) {
                        stack.addLast(child)
                    }
                }
            }
        }
    }

    // 预检目录/文件内超过 maxFileBytes 的大文件（供 rg 路径补充透明告警，绝不静默跳过）
    fun findOversizedFiles(
        root: File,
        start: File,
        globRegex: Regex?,
        globPattern: String?,
        maxFileBytes: Long = WorkEnvLimits.GREP_MAX_FILE_BYTES,
        includeHidden: Boolean = false,
        noIgnore: Boolean = false,
        fileType: String? = null,
        cap: Int = 20,
    ): List<SkippedLargeFile> {
        val typeExts = resolveTypeExtensions(fileType)
        val out = mutableListOf<SkippedLargeFile>()
        for (file in walkFiles(start, includeHidden = includeHidden, noIgnore = noIgnore)) {
            val len = file.length()
            if (len <= maxFileBytes) continue
            val relPath = safeRelPath(root, file)
            if (!matchesFilters(relPath, file, globRegex, globPattern, typeExts)) continue
            out += SkippedLargeFile(relPath, len)
            if (out.size >= cap) break
        }
        return out
    }

    // 首块 NUL 嗅探判二进制（读失败 = 当二进制跳过，宁漏勿错）
    fun isProbablyBinary(file: File): Boolean = try {
        file.inputStream().use { stream ->
            val head = ByteArray(BINARY_SNIFF_BYTES)
            var offset = 0
            while (offset < head.size) {
                val read = stream.read(head, offset, head.size - offset)
                if (read < 0) break
                offset += read
            }
            head.take(offset).any { it == 0.toByte() }
        }
    } catch (e: Exception) {
        true
    }

    fun truncateLine(line: String): String =
        if (line.length <= WorkEnvLimits.MAX_LINE_CHARS) {
            line
        } else {
            line.take(WorkEnvLimits.MAX_LINE_CHARS) + "…"
        }

    private fun shouldSkipEntry(child: File, includeHidden: Boolean, noIgnore: Boolean): Boolean {
        val name = child.name
        if (child.isDirectory && name in VCS_EXCLUDED_DIRS) return true
        if (!noIgnore && child.isDirectory && name in DEFAULT_IGNORED_DIRS) return true
        if (!includeHidden && name.startsWith('.')) return true
        return false
    }

    private fun resolveTypeExtensions(fileType: String?): Set<String>? {
        val key = fileType?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
        return TYPE_EXTENSIONS[key] ?: setOf(key)
    }

    private fun matchesFilters(
        relPath: String,
        file: File,
        globRegex: Regex?,
        globPattern: String?,
        typeExts: Set<String>?,
    ): Boolean {
        if (typeExts != null && file.extension.lowercase() !in typeExts) return false
        if (globRegex != null && globPattern != null &&
            !globRegex.matches(GlobMatcher.targetFor(globPattern, relPath))
        ) return false
        return true
    }

    private fun scanLineHits(
        file: File,
        relPath: String,
        regex: Regex,
        maxResults: Int,
        hits: MutableList<GrepHit>,
    ): Boolean = try {
        var truncated = false
        file.useLines { lines ->
            var lineNumber = 0
            for (line in lines) {
                lineNumber++
                if (hits.size >= maxResults) {
                    truncated = true
                    break
                }
                if (regex.containsMatchIn(line)) {
                    hits += GrepHit(relPath, lineNumber, truncateLine(line))
                }
            }
        }
        truncated
    } catch (_: Exception) {
        false
    }

    private fun scanMultilineHits(
        file: File,
        relPath: String,
        regex: Regex,
        maxResults: Int,
        hits: MutableList<GrepHit>,
        limitBytes: Long,
    ): Boolean = try {
        val text = readTextBounded(file, limitBytes)
        var truncated = false
        var lineNo = 1
        var cursor = 0
        for (match in regex.findAll(text)) {
            if (hits.size >= maxResults) {
                truncated = true
                break
            }
            val startIdx = match.range.first
            while (cursor < startIdx) {
                if (text[cursor] == '\n') lineNo++
                cursor++
            }
            val snippet = match.value.lineSequence().firstOrNull().orEmpty()
            hits += GrepHit(relPath, lineNo, truncateLine(snippet))
        }
        truncated
    } catch (_: Exception) {
        false
    }

    // 外部符号链接安全求相对路径：优先按规范路径，越出 root 时回退逻辑路径避免抛 IllegalArgumentException
    internal fun safeRelPath(root: File, file: File): String = runCatching {
        PathGuard.relativeTo(root, file)
    }.getOrElse {
        runCatching {
            root.toPath().normalize().relativize(file.toPath().normalize()).toString().replace(File.separatorChar, '/')
        }.getOrElse { file.name }
    }

    private fun readTextBounded(file: File, limitBytes: Long): String {
        val cap = limitBytes.coerceIn(1L, Int.MAX_VALUE.toLong()).toInt()
        return file.inputStream().use { input ->
            String(com.mine.mio.core.model.readStreamBounded(input, cap, "工作区搜索文件"), Charsets.UTF_8)
        }
    }

    private const val BINARY_SNIFF_BYTES = 4096
}
