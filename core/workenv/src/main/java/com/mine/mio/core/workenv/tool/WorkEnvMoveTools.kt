package com.mine.mio.core.workenv.tool

import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.domain.tool.WORKENV_TOOL_ID
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.ToolSource
import com.mine.mio.core.workenv.env.PrivilegedFileOps
import com.mine.mio.core.workenv.tool.WorkEnvToolContext.Companion.err
import com.mine.mio.core.workenv.tool.WorkEnvToolContext.Companion.ok
import com.mine.mio.core.workenv.tool.WorkEnvToolContext.Companion.str
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

// workenv_delete_file：删文件或目录（递归），返回删除条目数；拒绝删根
class WorkEnvDeleteFileTool(
    private val ctx: WorkEnvToolContext,
) : Tool {

    override val definition = ToolDefinition(
        name = TOOL_NAME,
        access = com.mine.mio.core.model.ToolAccess.CHANGE,
        description = "删除工作环境中的文件或目录：目录会连同其下全部内容递归删除，返回删除的条目数。" +
            "操作不可恢复，请确认路径。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject {
                    put(
                        "path",
                        buildJsonObject {
                            put("type", "string")
                            put("description", "相对会话工作目录或已授权共享存储的文件/目录路径")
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
            when (val root = ctx.resolveRoot(call)) {
                is WorkEnvToolContext.Root.Err -> root.content
                is WorkEnvToolContext.Root.Ok -> {
                    val path = str(arguments, "path") ?: return@run err("缺少路径参数 path。")
                    val resolved = ctx.resolvePath(root, path)
                    val targetFile = ctx.targetFile(resolved)
                    val count = PrivilegedFileOps.delete(resolved.root, resolved.rel, ctx.engine.privilegedFileBridge)
                    ctx.clearFileRead(call.sessionId, targetFile)
                    ok(if (count > 1) "已删除 $path（含 $count 个条目）" else "已删除 $path")
                }
            }
        }
    }

    companion object {
        const val TOOL_NAME = "workenv_delete_file"
    }
}

// workenv_move_file：移动/重命名（目标已存在拒绝，防误覆盖）
class WorkEnvMoveFileTool(
    private val ctx: WorkEnvToolContext,
) : Tool {

    override val definition = ToolDefinition(
        name = TOOL_NAME,
        access = com.mine.mio.core.model.ToolAccess.CHANGE,
        description = "在工作区及已授权宿主机目录内移动或重命名文件/目录（不支持与 skills 目录互相移动）。目标路径已存在时会拒绝（不覆盖），" +
            "目标父目录不存在会自动创建。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject {
                    put(
                        "source",
                        buildJsonObject {
                            put("type", "string")
                            put("description", "相对会话工作目录或已授权目录的源路径")
                        },
                    )
                    put(
                        "destination",
                        buildJsonObject {
                            put("type", "string")
                            put("description", "相对会话工作目录或已授权目录的目标路径（不得已存在）")
                        },
                    )
                },
            )
            put("required", buildJsonArray { add("source"); add("destination") })
        },
        source = ToolSource.LOCAL,
        group = WORKENV_TOOL_ID,
    )

    override suspend fun invoke(arguments: JsonObject, call: com.mine.mio.core.domain.tool.ToolCallContext): ToolResultContent = withContext(Dispatchers.IO) {
        ctx.run {
            when (val root = ctx.resolveRoot(call)) {
                is WorkEnvToolContext.Root.Err -> root.content
                is WorkEnvToolContext.Root.Ok -> {
                    val source = str(arguments, "source") ?: return@run err("缺少源路径参数 source。")
                    val destination = str(arguments, "destination")
                        ?: return@run err("缺少目标路径参数 destination。")
                    val src = ctx.resolvePath(root, source)
                    val dst = ctx.resolvePath(root, destination)
                    if (src.skills != dst.skills) {
                        return@run err("暂不支持在工作区与 skills 技能目录之间移动；请先复制到目标目录再删除源文件。")
                    }
                    val srcFile = ctx.targetFile(src)
                    val dstFile = ctx.targetFile(dst)
                    PrivilegedFileOps.moveAcrossRoots(src.root, src.rel, dst.root, dst.rel, ctx.engine.privilegedFileBridge)
                    ctx.clearFileRead(call.sessionId, srcFile)
                    ctx.recordFileRead(call.sessionId, dstFile)
                    ok("已移动：$source → $destination")
                }
            }
        }
    }

    companion object {
        const val TOOL_NAME = "workenv_move_file"
    }
}
