package com.mine.minechat.core.workenv.tool

import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.domain.tool.WORKENV_TOOL_ID
import com.mine.minechat.core.model.ToolDefinition
import com.mine.minechat.core.model.ToolResultContent
import com.mine.minechat.core.model.ToolSource
import com.mine.minechat.core.workenv.filecore.EditPatcher
import com.mine.minechat.core.workenv.filecore.FileOps
import com.mine.minechat.core.workenv.filecore.WorkEnvLimits
import com.mine.minechat.core.workenv.tool.WorkEnvToolContext.Companion.err
import com.mine.minechat.core.workenv.tool.WorkEnvToolContext.Companion.fmtBytes
import com.mine.minechat.core.workenv.tool.WorkEnvToolContext.Companion.ok
import com.mine.minechat.core.workenv.tool.WorkEnvToolContext.Companion.str
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

// workenv_write_file：整文件覆盖写（自动建父目录；超 2MB 拒绝，可读报错）
class WorkEnvWriteFileTool(
    private val ctx: WorkEnvToolContext,
) : Tool {

    override val definition = ToolDefinition(
        name = TOOL_NAME,
        access = com.mine.minechat.core.model.ToolAccess.WRITE,
        description = "写入文本文件到工作环境：整文件覆盖，父目录不存在会自动创建；" +
            "单次写入不超过 ${WorkEnvLimits.WRITE_MAX_BYTES / (1024 * 1024)}MB。局部修改请用 workenv_edit_file。",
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
                        "content",
                        buildJsonObject {
                            put("type", "string")
                            put("description", "要写入的完整文本内容")
                        },
                    )
                },
            )
            put("required", buildJsonArray { add("path"); add("content") })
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
                    // content 允许空串（清空文件），不走 str() 的 trim 语义

                    val content = arguments["content"]?.jsonPrimitive?.contentOrNull
                        ?: return@run err("缺少内容参数 content。")
                    val resolved = ctx.resolvePath(root, path)
                    FileOps.write(resolved.root, resolved.rel, content)
                    ok("已写入 $path（${fmtBytes(content.toByteArray(Charsets.UTF_8).size.toLong())}）")
                }
            }
        }
    }

    companion object {
        const val TOOL_NAME = "workenv_write_file"
    }
}

// workenv_edit_file：old_text 逐字唯一匹配替换；匹配数 ≠1 且未开 replace_all 拒绝并报数
class WorkEnvEditFileTool(
    private val ctx: WorkEnvToolContext,
) : Tool {

    override val definition = ToolDefinition(
        name = TOOL_NAME,
        access = com.mine.minechat.core.model.ToolAccess.WRITE,
        description = "精确替换工作环境文件中的文本：old_text 必须与原文逐字一致（含空白与换行）且唯一，" +
            "否则返回匹配数并拒绝修改；replace_all=true 可替换全部匹配。整文件覆盖请用 workenv_write_file。",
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
                        "old_text",
                        buildJsonObject {
                            put("type", "string")
                            put("description", "要被替换的原文片段（逐字匹配，非正则）")
                        },
                    )
                    put(
                        "new_text",
                        buildJsonObject {
                            put("type", "string")
                            put("description", "替换后的新文本（可为空串 = 删除该片段）")
                        },
                    )
                    put(
                        "replace_all",
                        buildJsonObject {
                            put("type", "boolean")
                            put("description", "true = 替换全部匹配；缺省 false（要求唯一匹配）")
                        },
                    )
                },
            )
            put("required", buildJsonArray { add("path"); add("old_text"); add("new_text") })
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
                    // old_text/new_text 不做 trim：逐字语义，空白就是内容
                    val oldText = arguments["old_text"]?.jsonPrimitive?.contentOrNull
                        ?: return@run err("缺少 old_text 参数。")
                    val newText = arguments["new_text"]?.jsonPrimitive?.contentOrNull
                        ?: return@run err("缺少 new_text 参数。")
                    val replaceAll = WorkEnvToolContext.bool(arguments, "replace_all")
                    val resolved = ctx.resolvePath(root, path)
                    val current = FileOps.readText(
                        resolved.root,
                        resolved.rel,
                        maxBytes = WorkEnvLimits.WRITE_MAX_BYTES.toInt(),
                    )
                    if (current.truncated) {
                        return@run err(
                            "文件超过 ${WorkEnvLimits.WRITE_MAX_BYTES / (1024 * 1024)}MB 编辑上限，" +
                                "无法整读改写；请用 workenv_write_file 覆盖或拆分处理。",
                        )
                    }
                    val patched = EditPatcher.apply(current.text, oldText, newText, replaceAll)
                    FileOps.write(resolved.root, resolved.rel, patched)
                    val count = if (replaceAll) EditPatcher.countMatches(current.text, oldText) else 1
                    ok("已编辑 $path（替换 $count 处）")
                }
            }
        }
    }

    companion object {
        const val TOOL_NAME = "workenv_edit_file"
    }
}
