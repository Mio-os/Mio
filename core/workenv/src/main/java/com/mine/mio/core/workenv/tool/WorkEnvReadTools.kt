package com.mine.mio.core.workenv.tool

import com.mine.mio.core.domain.attachment.filekind.FileClassifier
import com.mine.mio.core.domain.attachment.filekind.FileKind
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.domain.tool.WORKENV_TOOL_ID
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.ToolSource
import com.mine.mio.core.workenv.env.PrivilegedFileOps
import com.mine.mio.core.workenv.env.ResolvedPath
import com.mine.mio.core.workenv.filecore.WorkEnvLimits
import com.mine.mio.core.workenv.tool.WorkEnvToolContext.Companion.err
import com.mine.mio.core.workenv.tool.WorkEnvToolContext.Companion.fmtBytes
import com.mine.mio.core.workenv.tool.WorkEnvToolContext.Companion.int
import com.mine.mio.core.workenv.tool.WorkEnvToolContext.Companion.plain
import com.mine.mio.core.workenv.tool.WorkEnvToolContext.Companion.str
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

// workenv_list_files：列目录（目录带 / 后缀；≤500 条；path 缺省 = 会话工作目录）
class WorkEnvListFilesTool(
    private val ctx: WorkEnvToolContext,
) : Tool {

    override val definition = ToolDefinition(
        name = TOOL_NAME,
        access = com.mine.mio.core.model.ToolAccess.READ,
        description = "列出工作环境目录内容：返回 path 下的文件与子目录（目录以 / 后缀），" +
            "path 省略 = 会话工作目录。${ctx.engine.defaultDescriptor().rootHint}。" +
            "单次最多 ${WorkEnvLimits.LIST_MAX_ENTRIES} 条。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject {
                    put(
                        "path",
                        buildJsonObject {
                            put("type", "string")
                            put("description", "相对会话工作目录的目录路径，省略 = 当前工作目录")
                        },
                    )
                },
            )
        },
        source = ToolSource.LOCAL,
        group = WORKENV_TOOL_ID,
    )

    override suspend fun invoke(arguments: JsonObject, call: com.mine.mio.core.domain.tool.ToolCallContext): ToolResultContent = withContext(Dispatchers.IO) {
        ctx.run {
            when (val root = ctx.resolveRoot(call)) {
                is WorkEnvToolContext.Root.Err -> root.content
                is WorkEnvToolContext.Root.Ok -> {
                    val relPath = str(arguments, "path").orEmpty()
                    val resolved = ctx.resolvePath(root, relPath)
                    val entries = PrivilegedFileOps.list(resolved.root, resolved.rel, ctx.engine.privilegedFileBridge)
                        .map { root.paths.prefix(it, resolved) }
                    if (entries.isEmpty()) return@run plain("（目录为空：${relPath.ifBlank { "/" }}）")
                    val lines = entries.map { entry ->
                        if (entry.isDirectory) {
                            "${entry.relPath}/"
                        } else {
                            "${entry.relPath} (${fmtBytes(entry.sizeBytes)})"
                        }
                    }
                    val cap = entries.size >= WorkEnvLimits.LIST_MAX_ENTRIES
                    val head = "目录 ${relPath.ifBlank { "/" }} 共 ${entries.size} 条" +
                        if (cap) "（已达上限 ${WorkEnvLimits.LIST_MAX_ENTRIES}，可能截断）" else ""
                    plain(head + "\n" + lines.joinToString("\n"))
                }
            }
        }
    }

    companion object {
        const val TOOL_NAME = "workenv_list_files"
    }
}

// workenv_read_file：读文本（超 512KB 头部截断并提示剩余字节数）；
// 带 offset/limit = 按行分段读（输出带行号 + 尾注总行数），大文件续读唯一通道
class WorkEnvReadFileTool(
    private val ctx: WorkEnvToolContext,
) : Tool {

    override val definition = ToolDefinition(
        name = TOOL_NAME,
        access = com.mine.mio.core.model.ToolAccess.READ,
        description = "读取工作环境中的文本文件、图片或短 MP4 视频（文本单次最多 ${WorkEnvLimits.READ_MAX_BYTES / 1024}KB，返回行号与总行数）。" +
            "文本可用 offset（1 起）/limit 按行分段读；单次输出超 24000 字符会自动落盘并返回 spill_id，可用 read_tool_output 分段回查原文。" +
            "图片（含 mio-image:// 图库引用）与 MP4 视频（≤4MB）自动走多模态通道供模型分析；若当前模型未开启读图/读视频能力或格式不支持，会返回明确错误而非中断回合。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject {
                    put(
                        "path",
                        buildJsonObject {
                            put("type", "string")
                            put("description", "相对会话工作目录的文件路径、已授权共享存储路径或 mio-image:// 图库引用（可用 /workspace/、skills/ 前缀指定根）")
                        },
                    )
                    put(
                        "offset",
                        buildJsonObject {
                            put("type", "integer")
                            put("description", "起始行号（1 = 第一行）；完整收到一段后，从结束行 +1 续读")
                        },
                    )
                    put(
                        "limit",
                        buildJsonObject {
                            put("type", "integer")
                            put("description", "读取行数；省略 = 从 offset 读到文件末尾")
                        },
                    )
                },
            )
            put("required", buildJsonArray { add("path") })
        },
        source = ToolSource.LOCAL,
        group = WORKENV_TOOL_ID,
    )

    override suspend fun invoke(arguments: JsonObject, call: com.mine.mio.core.domain.tool.ToolCallContext): ToolResultContent = withContext(Dispatchers.IO) {
        ctx.run {
            val path = str(arguments, "path") ?: return@run err("缺少路径参数 path。")
            if (WorkEnvMediaReader.isLibraryImageRef(path)) {
                return@run WorkEnvMediaReader.readLibraryImage(ctx, path, call)
            }
            when (val root = ctx.resolveRoot(call)) {
                is WorkEnvToolContext.Root.Err -> root.content
                is WorkEnvToolContext.Root.Ok -> {
                    val resolved = ctx.resolvePath(root, path)
                    val target = ctx.targetFile(resolved)
                    if (target.isFile && target.canRead()) {
                        val classification = FileClassifier.classify(target)
                        if (classification.kind != FileKind.Text) {
                            return@run WorkEnvMediaReader.readNonText(ctx, target, path, classification, call)
                        }
                    }
                    val offset = int(arguments, "offset")
                    val limit = int(arguments, "limit")
                    val result = if (offset != null || limit != null) {
                        readRange(resolved, offset, limit)
                    } else {
                        readWhole(resolved)
                    }
                    ctx.recordFileRead(call.sessionId, target)
                    result
                }
            }
        }
    }

    // 整读：统一带行号前缀与总行数尾注；单行超长行内截断，超字节帽截断并指 offset/limit 续读
    private fun readWhole(resolved: ResolvedPath): ToolResultContent {
        val text = PrivilegedFileOps.readText(
            resolved.root,
            resolved.rel,
            bridge = ctx.engine.privilegedFileBridge,
        )
        if (text.text.isEmpty() && !text.truncated) return plain("")
        val rawLines = splitNumberedLines(text.text)
        var longCount = 0
        val lines = rawLines.map { raw ->
            val (clamped, wasLong) = com.mine.mio.core.workenv.filecore.FileOps.clampLineChars(raw, WorkEnvLimits.READ_MAX_LINE_CHARS)
            if (wasLong) longCount++
            clamped
        }
        val body = lines.mapIndexed { i, line -> RANGE_LINE.format(i + 1, line) }.joinToString("\n")
        val longNote = if (longCount > 0) "；其中 $longCount 行超长（>${WorkEnvLimits.READ_MAX_LINE_CHARS} 字符）已行内截断" else ""
        if (!text.truncated) return plain("$body\n（共 ${lines.size} 行$longNote）")
        val extractedBytes = text.text.toByteArray(Charsets.UTF_8).size.toLong()
        val remaining = (text.totalBytes - extractedBytes).coerceAtLeast(0L)
        return plain(
            body + "\n\n……（已按字节截断：文件共 ${fmtBytes(text.totalBytes)}，" +
                "已提取开头 ${fmtBytes(extractedBytes)}，剩余 ${fmtBytes(remaining)}$longNote；" +
                "请改用 offset/limit 按行分段读取后半部分）",
        )
    }

    private fun splitNumberedLines(raw: String): List<String> {
        val normalized = raw.replace("\r\n", "\n")
        val trimmedTail = if (normalized.endsWith('\n')) normalized.dropLast(1) else normalized
        return trimmedTail.split('\n')
    }

    // 分段读：行号前缀 + 尾注（共 X 行，返回 a–b 行）
    private fun readRange(resolved: ResolvedPath, offset: Int?, limit: Int?): ToolResultContent {
        val start = (offset ?: 1).coerceAtLeast(1)
        val lineCount = limit?.coerceAtLeast(1) ?: Int.MAX_VALUE
        val range = PrivilegedFileOps.readTextRange(
            resolved.root,
            resolved.rel,
            start,
            lineCount,
            maxLineChars = WorkEnvLimits.READ_MAX_LINE_CHARS,
            bridge = ctx.engine.privilegedFileBridge,
        )
        if (range.lines.isEmpty()) return plain("（第 $start 行起无内容：文件共 ${range.totalLines} 行）")
        val body = range.lines.mapIndexed { i, line -> RANGE_LINE.format(start + i, line) }.joinToString("\n")
        val end = range.startLine + range.lines.size - 1
        val note = "（共 ${range.totalLines} 行，返回 $start–$end 行" +
            (if (end < range.totalLines) "；还有剩余行可用 offset=${end + 1} 续读" else "") +
            (if (range.truncatedLongLines > 0) "；其中 ${range.truncatedLongLines} 行超长已行内截断" else "") +
            (if (range.truncatedByBytes) "；输出超 ${WorkEnvLimits.READ_MAX_BYTES / 1024}KB 字节截断，请减小 limit 或后移 offset" else "") +
            "）"
        return plain("$body\n$note")
    }

    companion object {
        const val TOOL_NAME = "workenv_read_file"
        private val RANGE_LINE = "%6d  %s"
    }
}
