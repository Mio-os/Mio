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
import com.mine.minechat.core.workenv.tool.WorkEnvToolContext.Companion.plain
import com.mine.minechat.core.workenv.tool.WorkEnvToolContext.Companion.str
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

// workenv_list_files：列目录（目录带 / 后缀；≤500 条；path 缺省 = 工作区根）
class WorkEnvListFilesTool(
    private val ctx: WorkEnvToolContext,
) : Tool {

    override val definition = ToolDefinition(
        name = TOOL_NAME,
        description = "列出工作环境目录内容：返回 path 下的文件与子目录（目录以 / 后缀），" +
            "path 省略 = 工作区根目录。路径三根：默认工作区；ext/ 前缀 = 外部目录（需开启）；" +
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
                            put("description", "相对工作区根的目录路径，省略 = 根目录")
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
            when (val root = ctx.resolveRoot(call.sessionId)) {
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

// workenv_read_file：读文本（超 512KB 头部截断并提示剩余字节数）
class WorkEnvReadFileTool(
    private val ctx: WorkEnvToolContext,
) : Tool {

    override val definition = ToolDefinition(
        name = TOOL_NAME,
        description = "读取工作环境中的文本文件：返回全文；超过 ${WorkEnvLimits.READ_MAX_BYTES / 1024}KB " +
            "时只返回开头部分并提示剩余字节数。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject {
                    put(
                        "path",
                        buildJsonObject {
                            put("type", "string")
                            put("description", "相对工作区根的文件路径")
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
            when (val root = ctx.resolveRoot(call.sessionId)) {
                is WorkEnvToolContext.Root.Err -> root.content
                is WorkEnvToolContext.Root.Ok -> {
                    val path = str(arguments, "path") ?: return@run err("缺少路径参数 path。")
                    val resolved = ctx.resolvePath(root, path)
                    val text = FileOps.readText(resolved.root, resolved.rel)
                    if (!text.truncated) return@run plain(text.text)
                    val remaining = text.totalBytes - text.text.toByteArray(Charsets.UTF_8).size
                    plain(
                        text.text + "\n\n……（已截断：文件共 ${fmtBytes(text.totalBytes)}，" +
                            "只返回了开头 ${fmtBytes(text.totalBytes - remaining)}，剩余 ${fmtBytes(remaining)}）",
                    )
                }
            }
        }
    }

    companion object {
        const val TOOL_NAME = "workenv_read_file"
    }
}
