package com.mine.minechat.core.workenv.tool

import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.domain.tool.WORKENV_TOOL_ID
import com.mine.minechat.core.model.ToolDefinition
import com.mine.minechat.core.model.ToolResultContent
import com.mine.minechat.core.model.ToolSource
import com.mine.minechat.core.workenv.filecore.FileOps
import com.mine.minechat.core.workenv.filecore.RootResolver
import com.mine.minechat.core.workenv.filecore.WorkEnvLimits
import com.mine.minechat.core.workenv.tool.WorkEnvToolContext.Companion.err
import com.mine.minechat.core.workenv.tool.WorkEnvToolContext.Companion.fmtBytes
import com.mine.minechat.core.workenv.tool.WorkEnvToolContext.Companion.int
import com.mine.minechat.core.workenv.tool.WorkEnvToolContext.Companion.plain
import com.mine.minechat.core.workenv.tool.WorkEnvToolContext.Companion.str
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
        access = com.mine.minechat.core.model.ToolAccess.READ,
        description = "列出工作环境目录内容：返回 path 下的文件与子目录（目录以 / 后缀），" +
            "path 省略 = 会话工作目录。/workspace 指向私有目录，/ext 指向已挂载的共享存储；" +
            "skills/ 前缀 = 全局技能目录（可读可写）。单次最多 ${WorkEnvLimits.LIST_MAX_ENTRIES} 条。",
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

    override suspend fun invoke(arguments: JsonObject, call: com.mine.minechat.core.domain.tool.ToolCallContext): ToolResultContent = withContext(Dispatchers.IO) {
        ctx.run {
            when (val root = ctx.resolveRoot(call)) {
                is WorkEnvToolContext.Root.Err -> root.content
                is WorkEnvToolContext.Root.Ok -> {
                    val relPath = str(arguments, "path").orEmpty()
                    val resolved = ctx.resolvePath(root, relPath)
                    val entries = FileOps.list(resolved.root, resolved.rel)
                        .map { RootResolver.prefix(it, resolved) }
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
        access = com.mine.minechat.core.model.ToolAccess.READ,
        description = "读取工作环境中的文本文件：不带 offset/limit 返回全文（超过 ${WorkEnvLimits.READ_MAX_BYTES / 1024}KB " +
            "时只返回开头部分并提示剩余字节数，此时改用 offset/limit 分段续读）；" +
            "带 offset（起始行号，1 起）/limit（行数）按行分段读，输出每行带行号并尾注总行数与返回区间。" +
            "图片/视频/音频/压缩包等二进制文件不支持文本读取（返回可读错误并注明类型），不要对其重试。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject {
                    put(
                        "path",
                        buildJsonObject {
                            put("type", "string")
                            put("description", "相对会话工作目录的文件路径")
                        },
                    )
                    put(
                        "offset",
                        buildJsonObject {
                            put("type", "integer")
                            put("description", "起始行号（1 = 第一行）；文件太大读不完时从上次的结束行续读")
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

    override suspend fun invoke(arguments: JsonObject, call: com.mine.minechat.core.domain.tool.ToolCallContext): ToolResultContent = withContext(Dispatchers.IO) {
        ctx.run {
            when (val root = ctx.resolveRoot(call)) {
                is WorkEnvToolContext.Root.Err -> root.content
                is WorkEnvToolContext.Root.Ok -> {
                    val path = str(arguments, "path") ?: return@run err("缺少路径参数 path。")
                    val resolved = ctx.resolvePath(root, path)
                    val offset = int(arguments, "offset")
                    val limit = int(arguments, "limit")
                    if (offset != null || limit != null) {
                        readRange(resolved, offset, limit)
                    } else {
                        readWhole(resolved)
                    }
                }
            }
        }
    }

    // 整读（现状语义不变；截断提示改指 offset 续读）
    private fun readWhole(resolved: RootResolver.Resolved): ToolResultContent {
        val text = FileOps.readText(resolved.root, resolved.rel)
        if (!text.truncated) return plain(text.text)
        val remaining = text.totalBytes - text.text.toByteArray(Charsets.UTF_8).size
        return plain(
            text.text + "\n\n……（已截断：文件共 ${fmtBytes(text.totalBytes)}，" +
                "只返回了开头 ${fmtBytes(text.totalBytes - remaining)}，剩余 ${fmtBytes(remaining)}；" +
                "请改用 offset/limit 按行分段读取后半部分）",
        )
    }

    // 分段读：行号前缀 + 尾注（共 X 行，返回 a–b 行）
    private fun readRange(resolved: RootResolver.Resolved, offset: Int?, limit: Int?): ToolResultContent {
        val start = (offset ?: 1).coerceAtLeast(1)
        val lineCount = limit?.coerceAtLeast(1) ?: Int.MAX_VALUE
        val range = FileOps.readTextRange(resolved.root, resolved.rel, start, lineCount)
        if (range.lines.isEmpty()) return plain("（第 $start 行起无内容：文件共 ${range.totalLines} 行）")
        val body = range.lines.mapIndexed { i, line -> RANGE_LINE.format(start + i, line) }.joinToString("\n")
        val end = range.startLine + range.lines.size - 1
        val note = "（共 ${range.totalLines} 行，返回 $start–$end 行" +
            (if (end < range.totalLines) "；还有剩余行可用 offset=${end + 1} 续读" else "") +
            (if (range.truncatedByBytes) "；输出超 ${WorkEnvLimits.READ_MAX_BYTES / 1024}KB 截断，请减小 limit 或后移 offset" else "") +
            "）"
        return plain("$body\n$note")
    }

    companion object {
        const val TOOL_NAME = "workenv_read_file"
        private val RANGE_LINE = "%6d  %s"
    }
}
