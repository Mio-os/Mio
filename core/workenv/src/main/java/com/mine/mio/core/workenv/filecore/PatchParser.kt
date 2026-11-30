package com.mine.mio.core.workenv.filecore

// 多文件结构化补丁语法模型（workenv_apply_patch）：支持 Add / Update（含多 hunk 与 Move to）/ Delete。
sealed interface PatchOp {
    val path: String

    data class Add(
        override val path: String,
        val lines: List<String>,
    ) : PatchOp

    data class Delete(
        override val path: String,
    ) : PatchOp

    data class Update(
        override val path: String,
        val moveTo: String? = null,
        val hunks: List<PatchHunk>,
    ) : PatchOp
}

data class PatchHunk(
    val header: String? = null,
    val oldLines: List<String>,
    val newLines: List<String>,
    val isEndOfFile: Boolean = false,
)

// 补丁文本解析器（纯函数，无 IO）：严格校验 *** Begin Patch / *** End Patch 信封与每段操作语法。
object PatchParser {

    const val BEGIN_MARKER = "*** Begin Patch"
    const val END_MARKER = "*** End Patch"
    const val ADD_PREFIX = "*** Add File:"
    const val DELETE_PREFIX = "*** Delete File:"
    const val UPDATE_PREFIX = "*** Update File:"
    const val MOVE_PREFIX = "*** Move to:"
    const val EOF_MARKER = "*** End of File"

    fun parse(patchText: String): List<PatchOp> {
        val rawLines = patchText.replace("\r\n", "\n").replace('\r', '\n').split('\n')
        var start = 0
        while (start < rawLines.size && rawLines[start].isBlank()) start++
        var end = rawLines.lastIndex
        while (end >= start && rawLines[end].isBlank()) end--

        if (start > end) {
            throw WorkEnvFileException("补丁内容不能为空。")
        }
        if (rawLines[start].trim() != BEGIN_MARKER) {
            throw WorkEnvFileException("补丁缺少起始标记 \"$BEGIN_MARKER\"（第 ${start + 1} 行）。")
        }
        if (rawLines[end].trim() != END_MARKER) {
            throw WorkEnvFileException("补丁缺少结束标记 \"$END_MARKER\"（第 ${end + 1} 行）。")
        }

        val ops = mutableListOf<PatchOp>()
        var i = start + 1
        while (i < end) {
            val line = rawLines[i]
            if (line.isBlank()) {
                i++
                continue
            }
            when {
                line.startsWith(ADD_PREFIX) -> {
                    val path = requirePath(line.removePrefix(ADD_PREFIX), "Add File", i + 1)
                    i++
                    val added = mutableListOf<String>()
                    while (i < end && !isSectionHeader(rawLines[i])) {
                        val bodyLine = rawLines[i]
                        if (!bodyLine.startsWith('+')) {
                            throw WorkEnvFileException(
                                "新增文件 \"$path\" 第 ${i + 1} 行必须以 '+' 开头: ${preview(bodyLine)}",
                            )
                        }
                        added += bodyLine.substring(1)
                        i++
                    }
                    ops += PatchOp.Add(path = path, lines = added)
                }

                line.startsWith(DELETE_PREFIX) -> {
                    val path = requirePath(line.removePrefix(DELETE_PREFIX), "Delete File", i + 1)
                    i++
                    while (i < end && !isSectionHeader(rawLines[i])) {
                        if (rawLines[i].isNotBlank()) {
                            throw WorkEnvFileException(
                                "删除文件 \"$path\" 不应包含正文内容（第 ${i + 1} 行）: ${preview(rawLines[i])}",
                            )
                        }
                        i++
                    }
                    ops += PatchOp.Delete(path = path)
                }

                line.startsWith(UPDATE_PREFIX) -> {
                    val path = requirePath(line.removePrefix(UPDATE_PREFIX), "Update File", i + 1)
                    i++
                    var moveTo: String? = null
                    if (i < end && rawLines[i].startsWith(MOVE_PREFIX)) {
                        moveTo = requirePath(rawLines[i].removePrefix(MOVE_PREFIX), "Move to", i + 1)
                        i++
                    }
                    val (hunks, nextIndex) = parseHunks(rawLines, i, end, path)
                    i = nextIndex
                    if (hunks.isEmpty() && moveTo == null) {
                        throw WorkEnvFileException("更新文件 \"$path\" 缺少 @@ 变更块（hunk）。")
                    }
                    ops += PatchOp.Update(path = path, moveTo = moveTo, hunks = hunks)
                }

                else -> throw WorkEnvFileException(
                    "无法识别的补丁段落头（第 ${i + 1} 行）: ${preview(line)}",
                )
            }
        }

        if (ops.isEmpty()) {
            throw WorkEnvFileException("补丁未包含任何文件操作（Add / Update / Delete）。")
        }
        return ops
    }

    // 轻量路径提取：供工具调用前工作区项目指令（run.touch）核对；畸形文本返回空列表由 parse 报精确错误。
    fun extractPaths(patchText: String): List<String> {
        val result = linkedSetOf<String>()
        patchText.replace("\r\n", "\n").replace('\r', '\n').lineSequence().forEach { line ->
            val raw = when {
                line.startsWith(ADD_PREFIX) -> line.removePrefix(ADD_PREFIX)
                line.startsWith(DELETE_PREFIX) -> line.removePrefix(DELETE_PREFIX)
                line.startsWith(UPDATE_PREFIX) -> line.removePrefix(UPDATE_PREFIX)
                line.startsWith(MOVE_PREFIX) -> line.removePrefix(MOVE_PREFIX)
                else -> null
            }?.trim()
            if (!raw.isNullOrEmpty()) result += raw
        }
        return result.toList()
    }

    private fun parseHunks(
        lines: List<String>,
        startIndex: Int,
        endIndex: Int,
        filePath: String,
    ): Pair<List<PatchHunk>, Int> {
        val hunks = mutableListOf<PatchHunk>()
        var i = startIndex
        while (i < endIndex && !isSectionHeader(lines[i])) {
            val headerLine = lines[i]
            if (headerLine.isBlank()) {
                i++
                continue
            }
            if (!headerLine.startsWith("@@")) {
                throw WorkEnvFileException(
                    "更新文件 \"$filePath\" 第 ${i + 1} 行期望 '@@' 块头，实际为: ${preview(headerLine)}",
                )
            }
            val headerContext = headerLine.removePrefix("@@").trim().takeIf { it.isNotEmpty() }
            i++
            val oldLines = mutableListOf<String>()
            val newLines = mutableListOf<String>()
            var isEof = false
            while (i < endIndex && !isSectionHeader(lines[i]) && !lines[i].startsWith("@@")) {
                val hunkLine = lines[i]
                when {
                    hunkLine.trim() == EOF_MARKER -> {
                        isEof = true
                        i++
                        break
                    }
                    hunkLine.startsWith(' ') -> {
                        val content = hunkLine.substring(1)
                        oldLines += content
                        newLines += content
                        i++
                    }
                    hunkLine.isEmpty() -> {
                        // 紧邻段落头/下一块头的空行视作排版分隔跳过；其余空行容错视作空上下文行。
                        if (isTrailingBlankBeforeBoundary(lines, i, endIndex)) {
                            i++
                            break
                        }
                        oldLines += ""
                        newLines += ""
                        i++
                    }
                    hunkLine.startsWith('-') -> {
                        oldLines += hunkLine.substring(1)
                        i++
                    }
                    hunkLine.startsWith('+') -> {
                        newLines += hunkLine.substring(1)
                        i++
                    }
                    else -> throw WorkEnvFileException(
                        "更新文件 \"$filePath\" 第 ${i + 1} 行 hunk 前缀非法（仅允许空格/'+'/'-'）: ${preview(hunkLine)}",
                    )
                }
            }
            if (oldLines.isEmpty() && newLines.isEmpty()) {
                throw WorkEnvFileException("更新文件 \"$filePath\" 包含空的 @@ 变更块（第 ${i} 行附近）。")
            }
            hunks += PatchHunk(
                header = headerContext,
                oldLines = oldLines,
                newLines = newLines,
                isEndOfFile = isEof,
            )
        }
        return hunks to i
    }

    private fun isTrailingBlankBeforeBoundary(lines: List<String>, index: Int, endIndex: Int): Boolean {
        var j = index + 1
        while (j < endIndex && lines[j].isEmpty()) j++
        if (j >= endIndex) return true
        val next = lines[j]
        return isSectionHeader(next) || next.startsWith("@@") || next.trim() == EOF_MARKER
    }

    private fun isSectionHeader(line: String): Boolean =
        line.startsWith(ADD_PREFIX) ||
            line.startsWith(DELETE_PREFIX) ||
            line.startsWith(UPDATE_PREFIX) ||
            line.trim() == END_MARKER

    private fun requirePath(raw: String, opName: String, lineNo: Int): String {
        val path = raw.trim()
        if (path.isEmpty()) {
            throw WorkEnvFileException("$opName 缺少文件路径（第 $lineNo 行）。")
        }
        return path
    }

    private fun preview(line: String): String =
        if (line.length <= 60) line else line.take(60) + "…"
}
