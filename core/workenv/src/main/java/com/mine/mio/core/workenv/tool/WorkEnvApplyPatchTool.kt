package com.mine.mio.core.workenv.tool

import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.domain.tool.WORKENV_TOOL_ID
import com.mine.mio.core.model.ToolAccess
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.ToolSource
import com.mine.mio.core.workenv.filecore.AppliedFileChange
import com.mine.mio.core.workenv.filecore.PatchApplier
import com.mine.mio.core.workenv.filecore.PatchOp
import com.mine.mio.core.workenv.filecore.PatchParser
import com.mine.mio.core.workenv.filecore.WorkEnvLimits
import com.mine.mio.core.workenv.tool.WorkEnvToolContext.Companion.err
import com.mine.mio.core.workenv.tool.WorkEnvToolContext.Companion.ok
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

// workenv_apply_patch：两阶段原子多文件结构化补丁工具（Add / Update 多 hunk / Move to / Delete）。
// 先全量解析并校验所有路径、二进制/2MB 限额与上下文唯一匹配，全部通过后才落盘，任一失败磁盘零改动。
class WorkEnvApplyPatchTool(
    private val ctx: WorkEnvToolContext,
) : Tool {

    override val definition = ToolDefinition(
        name = TOOL_NAME,
        access = ToolAccess.WRITE,
        description = "对工作环境应用原子多文件结构化补丁（全量预校验，任一失败零写入；自动保留原换行符，单文件上限 " +
            "${WorkEnvLimits.WRITE_MAX_BYTES / (1024 * 1024)}MB）。适合跨文件或多处联动修改；单处小改优先用 workenv_edit_file。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject {
                    put(
                        "patch_text",
                        buildJsonObject {
                            put("type", "string")
                            put(
                                "description",
                                "完整补丁文本，须以 *** Begin Patch 开头、*** End Patch 结尾；" +
                                    "Add 行以 '+' 开头，Update 块以 '@@' 开头并用空格/'-'/'+' 标示上下文与变更。",
                            )
                        },
                    )
                },
            )
            put("required", buildJsonArray { add("patch_text") })
        },
        source = ToolSource.LOCAL,
        group = WORKENV_TOOL_ID,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent =
        withContext(Dispatchers.IO) {
            ctx.run {
                when (val root = ctx.resolveRoot(call)) {
                    is WorkEnvToolContext.Root.Err -> root.content
                    is WorkEnvToolContext.Root.Ok -> {
                        val patchText = arguments["patch_text"]?.jsonPrimitive?.contentOrNull
                            ?.takeIf { it.isNotBlank() }
                            ?: return@run err("缺少补丁参数 patch_text。")
                        val parsedOps = PatchParser.parse(patchText)
                        for (op in parsedOps) {
                            if (op is PatchOp.Update || op is PatchOp.Delete) {
                                val target = ctx.targetFile(ctx.resolvePath(root, op.path))
                                ctx.checkNotStale(call.sessionId, target, op.path)?.let { return@run err(it) }
                            }
                        }
                        val result = PatchApplier.apply(patchText, ctx.engine.privilegedFileBridge) { rawPath ->
                            ctx.resolvePath(root, rawPath)
                        }
                        for (change in result.changes) {
                            when (change.kind) {
                                AppliedFileChange.Kind.ADD,
                                AppliedFileChange.Kind.UPDATE -> {
                                    ctx.recordFileRead(call.sessionId, ctx.targetFile(ctx.resolvePath(root, change.path)))
                                }
                                AppliedFileChange.Kind.MOVE -> {
                                    ctx.clearFileRead(call.sessionId, ctx.targetFile(ctx.resolvePath(root, change.path)))
                                    change.movedTo?.let { dest ->
                                        ctx.recordFileRead(call.sessionId, ctx.targetFile(ctx.resolvePath(root, dest)))
                                    }
                                }
                                AppliedFileChange.Kind.DELETE -> {
                                    ctx.clearFileRead(call.sessionId, ctx.targetFile(ctx.resolvePath(root, change.path)))
                                }
                            }
                        }
                        ok(result.formatSummary())
                    }
                }
            }
        }

    companion object {
        const val TOOL_NAME = "workenv_apply_patch"
    }
}
