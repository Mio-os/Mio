package com.mine.minechat.core.workenv.filecore

import com.mine.minechat.core.model.WorkEnvFileEntry
import java.io.File

/** 一条 grep 命中：相对路径 + 行号（1 起）+ 行内容（已按 [WorkEnvLimits.MAX_LINE_CHARS] 截断）。 */
data class GrepHit(
    val relPath: String,
    val lineNumber: Int,
    val text: String,
)

/**
 * Kotlin 回退搜索引擎（ripgrep 不在场/运行失败时的兜底，功能完整只是慢）：
 * 逐行扫描 + 二进制跳过（首块 NUL 嗅探）+ 大文件跳过（[WorkEnvLimits.GREP_MAX_FILE_BYTES]）+
 * 行截断 + 条数上限。glob 语义经 [GlobMatcher]（与 rg 的 gitignore 口径对齐）。
 */
object KotlinSearch {

    /**
     * 逐文件 grep。[regex] 已编译（编译失败的可读错误归上层）；[globRegex] 非空时按
     * [GlobMatcher.targetFor] 口径过滤。返回 (命中列表, 是否因达上限截断)。
     */
    fun grep(
        root: File,
        start: File,
        regex: Regex,
        globRegex: Regex?,
        globPattern: String?,
        maxResults: Int = WorkEnvLimits.SEARCH_MAX_RESULTS,
    ): Pair<List<GrepHit>, Boolean> {
        val hits = mutableListOf<GrepHit>()
        var truncated = false
        for (file in walkFiles(start)) {
            if (hits.size >= maxResults) { truncated = true; break }
            if (file.length() > WorkEnvLimits.GREP_MAX_FILE_BYTES) continue
            if (globRegex != null && globPattern != null &&
                !globRegex.matches(GlobMatcher.targetFor(globPattern, PathGuard.relativeTo(root, file)))
            ) continue
            if (isProbablyBinary(file)) continue
            val relPath = PathGuard.relativeTo(root, file)
            try {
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
            } catch (e: Exception) {
                continue // 单文件读失败（编码/IO）跳过，不拖垮整次搜索
            }
        }
        return hits to truncated
    }

    /** glob 走树：目录与文件都参与匹配，[WorkEnvLimits.LIST_MAX_ENTRIES] 截断。 */
    fun globWalk(
        root: File,
        start: File,
        regex: Regex,
        pattern: String,
        maxEntries: Int = WorkEnvLimits.LIST_MAX_ENTRIES,
    ): List<WorkEnvFileEntry> {
        val out = mutableListOf<WorkEnvFileEntry>()
        for (file in walkAll(start)) {
            if (out.size >= maxEntries) break
            if (file.canonicalFile == start.canonicalFile) continue // 起点自身不进结果
            val rel = PathGuard.relativeTo(root, file)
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
        return out
    }

    /** 深度优先文件序列（只含普通文件；不可读目录静默跳过）。 */
    fun walkFiles(start: File): Sequence<File> = sequence {
        val stack = ArrayDeque<File>()
        if (start.isFile) { yield(start); return@sequence }
        stack.addLast(start)
        while (stack.isNotEmpty()) {
            val dir = stack.removeLast()
            val children = dir.listFiles() ?: continue
            for (child in children.sortedBy { it.name.lowercase() }) {
                when {
                    child.isDirectory -> stack.addLast(child)
                    child.isFile -> yield(child)
                }
            }
        }
    }

    /** 深度优先全条目序列（文件+目录，目录在前展开）。 */
    fun walkAll(start: File): Sequence<File> = sequence {
        val stack = ArrayDeque<File>()
        stack.addLast(start)
        while (stack.isNotEmpty()) {
            val current = stack.removeLast()
            yield(current)
            if (current.isDirectory) {
                val children = current.listFiles() ?: continue
                children.sortedByDescending { it.name.lowercase() }.forEach { stack.addLast(it) }
            }
        }
    }

    /** 首块 NUL 嗅探判二进制（读失败 = 当二进制跳过，宁漏勿错）。 */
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

    private const val BINARY_SNIFF_BYTES = 4096
}
