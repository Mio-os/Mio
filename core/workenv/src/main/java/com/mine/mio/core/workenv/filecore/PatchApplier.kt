package com.mine.mio.core.workenv.filecore

import com.mine.mio.core.workenv.env.PrivilegedFileBridge
import com.mine.mio.core.workenv.env.PrivilegedFileOps
import com.mine.mio.core.workenv.env.ResolvedPath
import java.io.File

// 单文件补丁变更摘要（工具回执与测试断言消费）。
data class AppliedFileChange(
    val kind: Kind,
    val path: String,
    val movedTo: String? = null,
    val addedLines: Int = 0,
    val removedLines: Int = 0,
) {
    enum class Kind { ADD, UPDATE, MOVE, DELETE }

    fun summaryLine(): String = when (kind) {
        Kind.ADD -> "A $path (+$addedLines)"
        Kind.UPDATE -> "M $path (+$addedLines -$removedLines)"
        Kind.MOVE -> "R $path -> $movedTo (+$addedLines -$removedLines)"
        Kind.DELETE -> "D $path"
    }
}

data class PatchApplyResult(
    val changes: List<AppliedFileChange>,
) {
    fun formatSummary(): String = buildString {
        appendLine("已应用补丁（共 ${changes.size} 个文件）：")
        changes.forEach { appendLine(it.summaryLine()) }
    }.trimEnd()
}

// 两阶段原子多文件补丁执行器（workenv_apply_patch 语义核心）：
// Phase 1 全量解析、路径守卫校验、二进制/2MB 限额校验与内存模拟应用全部 hunk（零磁盘写入）；
// Phase 2 全部通过后再经 FileOps.write（临时文件原子替换）与 delete 逐一落盘。
object PatchApplier {

    // 便捷入口：在单个工作区根内按 PathGuard 解析并应用补丁。
    fun apply(root: File, patchText: String): PatchApplyResult = apply(patchText) { rawPath ->
        val file = FileOps.resolveOrThrow(root, rawPath)
        val rel = if (file.canonicalFile == root.canonicalFile) "" else PathGuard.relativeTo(root, file)
        ResolvedPath(root = root.canonicalFile, rel = rel, prefix = "")
    }

    // 通用入口：通过工作环境路径策略解析每个文件路径（兼容 /workspace、/ext、宿主机沙箱与直通）。
    fun apply(
        patchText: String,
        privilegedBridge: PrivilegedFileBridge? = null,
        resolvePath: (String) -> ResolvedPath,
    ): PatchApplyResult {
        val ops = PatchParser.parse(patchText)
        val plan = verifyAll(ops, privilegedBridge, resolvePath)
        return commit(plan, privilegedBridge)
    }

    private sealed interface PlannedOp {
        val change: AppliedFileChange

        data class Write(
            val target: ResolvedTarget,
            val content: String,
            override val change: AppliedFileChange,
        ) : PlannedOp

        data class MoveWrite(
            val source: ResolvedTarget,
            val destination: ResolvedTarget,
            val content: String,
            override val change: AppliedFileChange,
        ) : PlannedOp

        data class Delete(
            val target: ResolvedTarget,
            override val change: AppliedFileChange,
        ) : PlannedOp
    }

    private data class ResolvedTarget(
        val root: File,
        val rel: String,
        val file: File,
        val displayPath: String,
    )

    private fun verifyAll(
        ops: List<PatchOp>,
        bridge: PrivilegedFileBridge?,
        resolvePath: (String) -> ResolvedPath,
    ): List<PlannedOp> {
        val planned = mutableListOf<PlannedOp>()
        val touchedSources = mutableSetOf<File>()
        val deletedFiles = mutableSetOf<File>()
        val createdTargets = mutableSetOf<File>()

        for (op in ops) {
            val target = resolveFileTarget(op.path, resolvePath)
            if (!touchedSources.add(target.file)) {
                throw WorkEnvFileException("补丁对同一文件重复操作: ${op.path}")
            }
            when (op) {
                is PatchOp.Add -> {
                    val st = PrivilegedFileOps.stat(target.file, bridge)
                    if (st.exists && target.file !in deletedFiles) {
                        throw WorkEnvFileException("文件已存在，无法新增: ${op.path}")
                    }
                    if (!createdTargets.add(target.file)) {
                        throw WorkEnvFileException("多个操作写入同一目标路径: ${op.path}")
                    }
                    val content = if (op.lines.isEmpty()) "" else op.lines.joinToString("\n") + "\n"
                    requireWriteSize(content, op.path)
                    planned += PlannedOp.Write(
                        target = target,
                        content = content,
                        change = AppliedFileChange(
                            kind = AppliedFileChange.Kind.ADD,
                            path = op.path,
                            addedLines = op.lines.size,
                        ),
                    )
                }

                is PatchOp.Delete -> {
                    val st = PrivilegedFileOps.stat(target.file, bridge)
                    if (!st.exists) {
                        throw WorkEnvFileException("待删除文件不存在: ${op.path}")
                    }
                    if (st.isDirectory) {
                        throw WorkEnvFileException("目标是目录，补丁仅支持删除文件: ${op.path}")
                    }
                    deletedFiles += target.file
                    planned += PlannedOp.Delete(
                        target = target,
                        change = AppliedFileChange(
                            kind = AppliedFileChange.Kind.DELETE,
                            path = op.path,
                        ),
                    )
                }

                is PatchOp.Update -> {
                    val current = PrivilegedFileOps.readText(
                        target.root,
                        target.rel,
                        maxBytes = WorkEnvLimits.WRITE_MAX_BYTES.toInt(),
                        bridge = bridge,
                    )
                    if (current.truncated) {
                        throw WorkEnvFileException(
                            "文件超过 ${WorkEnvLimits.WRITE_MAX_BYTES / (1024 * 1024)}MB 补丁上限，无法处理: ${op.path}",
                        )
                    }
                    val patched = applyHunksToText(current.text, op.path, op.hunks)
                    requireWriteSize(patched.text, op.moveTo ?: op.path)

                    val movePath = op.moveTo
                    val dest = movePath?.let { mp ->
                        val resolvedDest = resolveFileTarget(mp, resolvePath)
                        if (PrivilegedFileOps.safeCanonical(target.root) != PrivilegedFileOps.safeCanonical(resolvedDest.root)) {
                            throw WorkEnvFileException("补丁暂不支持跨挂载根移动: ${op.path} -> $mp")
                        }
                        resolvedDest
                    }
                    if (dest != null && dest.file != target.file) {
                        val dstStat = PrivilegedFileOps.stat(dest.file, bridge)
                        if (dstStat.exists && dest.file !in deletedFiles) {
                            throw WorkEnvFileException("移动目标已存在（不覆盖）: $movePath")
                        }
                        if (!createdTargets.add(dest.file)) {
                            throw WorkEnvFileException("多个操作写入同一目标路径: $movePath")
                        }
                        deletedFiles += target.file
                        planned += PlannedOp.MoveWrite(
                            source = target,
                            destination = dest,
                            content = patched.text,
                            change = AppliedFileChange(
                                kind = AppliedFileChange.Kind.MOVE,
                                path = op.path,
                                movedTo = movePath,
                                addedLines = patched.added,
                                removedLines = patched.removed,
                            ),
                        )
                    } else {
                        planned += PlannedOp.Write(
                            target = target,
                            content = patched.text,
                            change = AppliedFileChange(
                                kind = AppliedFileChange.Kind.UPDATE,
                                path = op.path,
                                addedLines = patched.added,
                                removedLines = patched.removed,
                            ),
                        )
                    }
                }
            }
        }
        return planned
    }

    private fun commit(plan: List<PlannedOp>, bridge: PrivilegedFileBridge?): PatchApplyResult {
        for (op in plan) {
            when (op) {
                is PlannedOp.Write -> PrivilegedFileOps.write(op.target.root, op.target.rel, op.content, bridge)
                is PlannedOp.MoveWrite -> {
                    PrivilegedFileOps.write(op.destination.root, op.destination.rel, op.content, bridge)
                    PrivilegedFileOps.delete(op.source.root, op.source.rel, bridge)
                }
                is PlannedOp.Delete -> PrivilegedFileOps.delete(op.target.root, op.target.rel, bridge)
            }
        }
        return PatchApplyResult(changes = plan.map { it.change })
    }

    private fun resolveFileTarget(rawPath: String, resolvePath: (String) -> ResolvedPath): ResolvedTarget {
        val resolved = resolvePath(rawPath)
        if (resolved.rel.isEmpty()) {
            throw WorkEnvFileException("补丁路径不能指向根目录: $rawPath")
        }
        val file = FileOps.resolveOrThrow(resolved.root, resolved.rel).canonicalFile
        if (file == resolved.root.canonicalFile) {
            throw WorkEnvFileException("补丁路径不能指向根目录: $rawPath")
        }
        return ResolvedTarget(
            root = resolved.root.canonicalFile,
            rel = resolved.rel,
            file = file,
            displayPath = rawPath,
        )
    }

    private fun requireWriteSize(content: String, path: String) {
        val bytes = content.toByteArray(Charsets.UTF_8).size.toLong()
        if (bytes > WorkEnvLimits.WRITE_MAX_BYTES) {
            throw WorkEnvFileException(
                "文件 \"$path\" 写入内容过大（$bytes 字节），超过上限 ${WorkEnvLimits.WRITE_MAX_BYTES} 字节",
            )
        }
    }

    private data class HunkApplication(
        val text: String,
        val added: Int,
        val removed: Int,
    )

    private fun applyHunksToText(rawText: String, filePath: String, hunks: List<PatchHunk>): HunkApplication {
        if (hunks.isEmpty()) return HunkApplication(rawText, added = 0, removed = 0)

        val eol = if (rawText.contains("\r\n")) "\r\n" else "\n"
        val normalized = rawText.replace("\r\n", "\n")
        val hadTrailingNewline = normalized.endsWith("\n")
        val lines = when {
            normalized.isEmpty() -> mutableListOf()
            hadTrailingNewline -> normalized.dropLast(1).split('\n').toMutableList()
            else -> normalized.split('\n').toMutableList()
        }

        var cursor = 0
        var addedTotal = 0
        var removedTotal = 0

        hunks.forEachIndexed { idx, hunk ->
            val hunkNo = idx + 1
            val headerStart = hunk.header?.let { findHeaderLine(lines, it, cursor) }
            val effectiveStart = headerStart?.plus(1) ?: cursor

            val matchIndex = if (hunk.oldLines.isEmpty()) {
                if (hunk.isEndOfFile) lines.size else effectiveStart.coerceAtMost(lines.size)
            } else {
                locateHunk(
                    lines = lines,
                    pattern = hunk.oldLines,
                    primaryStart = effectiveStart,
                    fallbackStart = cursor,
                    eof = hunk.isEndOfFile,
                    filePath = filePath,
                    hunkNo = hunkNo,
                )
            }

            repeat(hunk.oldLines.size) { lines.removeAt(matchIndex) }
            lines.addAll(matchIndex, hunk.newLines)
            cursor = matchIndex + hunk.newLines.size

            val commonPrefix = countSharedEdgeLines(hunk.oldLines, hunk.newLines)
            addedTotal += (hunk.newLines.size - commonPrefix).coerceAtLeast(0)
            removedTotal += (hunk.oldLines.size - commonPrefix).coerceAtLeast(0)
        }

        val rebuilt = if (lines.isEmpty()) {
            ""
        } else {
            lines.joinToString(eol) + if (hadTrailingNewline) eol else ""
        }
        return HunkApplication(text = rebuilt, added = addedTotal, removed = removedTotal)
    }

    private fun countSharedEdgeLines(oldLines: List<String>, newLines: List<String>): Int {
        var prefix = 0
        val minSize = minOf(oldLines.size, newLines.size)
        while (prefix < minSize && oldLines[prefix] == newLines[prefix]) prefix++
        var suffix = 0
        while (suffix < minSize - prefix &&
            oldLines[oldLines.lastIndex - suffix] == newLines[newLines.lastIndex - suffix]
        ) {
            suffix++
        }
        return prefix + suffix
    }

    private fun findHeaderLine(lines: List<String>, header: String, startIndex: Int): Int? {
        for (tier in MatchTiers) {
            val target = tier(header)
            for (i in startIndex until lines.size) {
                if (tier(lines[i]) == target) return i
            }
        }
        return null
    }

    private fun locateHunk(
        lines: List<String>,
        pattern: List<String>,
        primaryStart: Int,
        fallbackStart: Int,
        eof: Boolean,
        filePath: String,
        hunkNo: Int,
    ): Int {
        if (eof && lines.size >= pattern.size) {
            val eofIdx = lines.size - pattern.size
            if (eofIdx >= fallbackStart) {
                for (tier in MatchTiers) {
                    if (matchesAt(lines, pattern, eofIdx, tier)) return eofIdx
                }
            }
        }

        val primary = findMatches(lines, pattern, primaryStart)
        if (primary.size == 1) return primary.first()
        if (primary.size > 1) {
            throw WorkEnvFileException(
                "文件 \"$filePath\" 第 $hunkNo 个 hunk 匹配到 ${primary.size} 处，请补充更多上下文行使其唯一。",
            )
        }

        if (fallbackStart < primaryStart) {
            val fallback = findMatches(lines, pattern, fallbackStart)
            if (fallback.size == 1) return fallback.first()
            if (fallback.size > 1) {
                throw WorkEnvFileException(
                    "文件 \"$filePath\" 第 $hunkNo 个 hunk 匹配到 ${fallback.size} 处，请补充更多上下文行使其唯一。",
                )
            }
        }

        throw WorkEnvFileException(
            "文件 \"$filePath\" 第 $hunkNo 个 hunk 未找到匹配上下文（零磁盘写入）。",
        )
    }

    private fun findMatches(lines: List<String>, pattern: List<String>, startIndex: Int): List<Int> {
        val lastStart = lines.size - pattern.size
        if (lastStart < startIndex) return emptyList()
        for (tier in MatchTiers) {
            val hits = mutableListOf<Int>()
            for (i in startIndex..lastStart) {
                if (matchesAt(lines, pattern, i, tier)) hits += i
            }
            if (hits.isNotEmpty()) return hits
        }
        return emptyList()
    }

    private fun matchesAt(
        lines: List<String>,
        pattern: List<String>,
        offset: Int,
        normalize: (String) -> String,
    ): Boolean {
        for (j in pattern.indices) {
            if (normalize(lines[offset + j]) != normalize(pattern[j])) return false
        }
        return true
    }

    // 四级匹配阶梯（严格优先，按序降级）：exact → trimEnd → trim → Unicode 标点/空白归一化。
    private val MatchTiers: List<(String) -> String> = listOf(
        { it },
        { it.trimEnd() },
        { it.trim() },
        { normalizeUnicodePunctuation(it.trim()) },
    )

    private fun normalizeUnicodePunctuation(s: String): String = buildString(s.length) {
        for (ch in s) {
            when (ch) {
                '\u2018', '\u2019', '\u201A', '\u201B' -> append('\'')
                '\u201C', '\u201D', '\u201E', '\u201F' -> append('"')
                '\u2010', '\u2011', '\u2012', '\u2013', '\u2014', '\u2015', '\u2212' -> append('-')
                '\u00A0', '\u2002', '\u2003', '\u2009', '\u202F', '\u205F', '\u3000' -> append(' ')
                else -> append(ch)
            }
        }
    }
}
