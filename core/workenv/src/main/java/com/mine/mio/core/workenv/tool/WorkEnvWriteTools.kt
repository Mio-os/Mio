package com.mine.mio.core.workenv.tool

import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.domain.tool.WORKENV_TOOL_ID
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.ToolSource
import com.mine.mio.core.workenv.env.PrivilegedFileOps
import com.mine.mio.core.workenv.filecore.EditPatcher
import com.mine.mio.core.workenv.filecore.WorkEnvLimits
import com.mine.mio.core.workenv.tool.WorkEnvToolContext.Companion.err
import com.mine.mio.core.workenv.tool.WorkEnvToolContext.Companion.fmtBytes
import com.mine.mio.core.workenv.tool.WorkEnvToolContext.Companion.ok
import com.mine.mio.core.workenv.tool.WorkEnvToolContext.Companion.str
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
        access = com.mine.mio.core.model.ToolAccess.WRITE,
        description = "新建或整文件覆盖写入文本文件（自动建父目录，上限 ${WorkEnvLimits.WRITE_MAX_BYTES / (1024 * 1024)}MB）。" +
            "单文件局部修改请用 workenv_edit_file，多文件联动修改请用 workenv_apply_patch；把本会话已输出的大段代码落盘请用 context_export_file。",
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

    override suspend fun invoke(arguments: JsonObject, call: com.mine.mio.core.domain.tool.ToolCallContext): ToolResultContent = withContext(Dispatchers.IO) {
        ctx.run {
            when (val root = ctx.resolveRoot(call)) {
                is WorkEnvToolContext.Root.Err -> root.content
                is WorkEnvToolContext.Root.Ok -> {
                    val path = str(arguments, "path") ?: return@run err("缺少路径参数 path。")
                    // content 允许空串（清空文件），不走 str() 的 trim 语义

                    val content = arguments["content"]?.jsonPrimitive?.contentOrNull
                        ?: return@run err("缺少内容参数 content。")
                    val resolved = ctx.resolvePath(root, path)
                    val targetFile = ctx.targetFile(resolved)
                    ctx.checkNotStale(call.sessionId, targetFile, path)?.let { return@run err(it) }
                    PrivilegedFileOps.write(resolved.root, resolved.rel, content, ctx.engine.privilegedFileBridge)
                    ctx.recordFileRead(call.sessionId, targetFile)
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
        access = com.mine.mio.core.model.ToolAccess.WRITE,
        description = "单文件局部文本替换：优先逐字精确唯一匹配，自动容错换行符与行尾空白（多匹配且未设 replace_all=true 拒绝并报数），返回起始行号与 diff 预览。" +
            "多文件联动或大块补丁请用 workenv_apply_patch，整文件覆盖请用 workenv_write_file。",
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

    override suspend fun invoke(arguments: JsonObject, call: com.mine.mio.core.domain.tool.ToolCallContext): ToolResultContent = withContext(Dispatchers.IO) {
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
                    val targetFile = ctx.targetFile(resolved)
                    ctx.checkNotStale(call.sessionId, targetFile, path)?.let { return@run err(it) }
                    val current = PrivilegedFileOps.readText(
                        resolved.root,
                        resolved.rel,
                        maxBytes = WorkEnvLimits.WRITE_MAX_BYTES.toInt(),
                        bridge = ctx.engine.privilegedFileBridge,
                    )
                    if (current.truncated) {
                        return@run err(
                            "文件超过 ${WorkEnvLimits.WRITE_MAX_BYTES / (1024 * 1024)}MB 编辑上限，" +
                                "无法整读改写；请用 workenv_write_file 覆盖或拆分处理。",
                        )
                    }
                    val edit = EditPatcher.applyDetailed(current.text, oldText, newText, replaceAll)
                    PrivilegedFileOps.write(resolved.root, resolved.rel, edit.newText, ctx.engine.privilegedFileBridge)
                    ctx.recordFileRead(call.sessionId, targetFile)
                    val tolerance = when (edit.matchKind) {
                        EditPatcher.MatchKind.EXACT -> ""
                        EditPatcher.MatchKind.CRLF_NORMALIZED -> "，已自动容错换行符"
                        EditPatcher.MatchKind.TRAILING_WHITESPACE -> "，已自动容错行尾空白"
                    }
                    ok("已编辑 $path（替换 ${edit.replacements} 处，起始行 L${edit.firstChangedLine}$tolerance）\n${edit.diffPreview}")
                }
            }
        }
    }

    companion object {
        const val TOOL_NAME = "workenv_edit_file"
    }
}
