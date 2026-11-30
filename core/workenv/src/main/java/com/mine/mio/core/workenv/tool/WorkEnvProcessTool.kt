package com.mine.mio.core.workenv.tool

import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.domain.tool.WORKENV_TOOL_ID
import com.mine.mio.core.model.ToolAccess
import com.mine.mio.core.model.ToolApprovalPolicy
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.ToolSource
import com.mine.mio.core.workenv.process.ProcessLogReader
import com.mine.mio.core.workenv.process.ProcessState
import com.mine.mio.core.workenv.process.SendInputOutcome
import com.mine.mio.core.workenv.tool.WorkEnvToolContext.Companion.err
import com.mine.mio.core.workenv.tool.WorkEnvToolContext.Companion.plain
import com.mine.mio.core.workenv.tool.WorkEnvToolContext.Companion.str
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

// workenv_process：统一终端进程控制原语（list / read / input / stop）。
// 运行中即可实时按 offset 或 tail_chars 增量读日志、向 stdin 发输入或 Ctrl+C、随时终止进程树。
// 进程启动本身已过 workenv_shell 审批，此处采用 ToolAccess.WRITE + ALLOW，避免读取/交互反复弹窗。
class WorkEnvProcessTool(
    private val ctx: WorkEnvToolContext,
) : Tool {

    override val definition = ToolDefinition(
        name = TOOL_NAME,
        access = ToolAccess.WRITE,
        description = ctx.engine.defaultDescriptor().bgToolSummary,
        inputSchema = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject {
                    put(
                        "action",
                        buildJsonObject {
                            put("type", "string")
                            put("enum", buildJsonArray { add("list"); add("read"); add("input"); add("stop") })
                            put("description", "操作类型：list（列出本会话进程）/ read（实时增量或尾读日志）/ input（向运行中进程发 stdin 或信号）/ stop（终止进程树）")
                        },
                    )
                    put("process_id", prop("workenv_shell 返回的 process_id（read / input / stop 必填）"))
                    put("offset", prop("read 时的字节起始偏移（缺省 0；续读传上次返回的 nextOffset）", type = "integer"))
                    put("tail_chars", prop("read 时仅看日志末尾 N 字符（设置后忽略 offset，适合查看实时进度）", type = "integer"))
                    put("limit", prop("read 时最多返回字符数（默认 8000，上限 20000）", type = "integer"))
                    put("input", prop("input 时要写入标准输入的文本（如密码、确认 y、交互命令）"))
                    put("append_newline", prop("input 时是否自动补换行符 \\n（缺省 true）", type = "boolean"))
                    put(
                        "signal",
                        buildJsonObject {
                            put("type", "string")
                            put("enum", buildJsonArray { add("ctrl_c"); add("eof") })
                            put("description", "input 时可选控制信号：ctrl_c（发送中断字符 0x03）/ eof（关闭 stdin）")
                        },
                    )
                },
            )
            put("required", buildJsonArray { add("action") })
        },
        source = ToolSource.LOCAL,
        group = WORKENV_TOOL_ID,
        approval = ToolApprovalPolicy.ALLOW,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent = ctx.run {
        val action = str(arguments, "action")?.lowercase()
            ?: return@run err("缺少参数 action（list / read / input / stop）。")
        when (action) {
            "list" -> plain(ProcessResultText.list(ctx.engine.processes.listForSession(call.sessionId)))
            "read" -> handleRead(arguments, call.sessionId)
            "input" -> handleInput(arguments, call.sessionId)
            "stop" -> handleStop(arguments, call.sessionId)
            else -> err("不支持的 action：$action（仅支持 list / read / input / stop）。")
        }
    }

    private fun handleRead(arguments: JsonObject, sessionId: String): ToolResultContent {
        val id = str(arguments, "process_id") ?: return err("缺少参数 process_id。")
        val snap = ctx.engine.processes.find(id, sessionId)
            ?: return err("未找到进程 $id（进程重启后内存记录会丢失）。")
        val offset = arguments["offset"]?.jsonPrimitive?.longOrNull?.coerceAtLeast(0L) ?: 0L
        val tailChars = arguments["tail_chars"]?.jsonPrimitive?.intOrNull
        val limit = arguments["limit"]?.jsonPrimitive?.intOrNull ?: ProcessLogReader.DEFAULT_LIMIT_CHARS
        val slice = ctx.engine.processes.readOutput(id, offsetBytes = offset, limitChars = limit, tailChars = tailChars)
            ?: return err("读取进程 $id 日志失败。")
        return plain(ProcessResultText.readOutput(snap, slice, tailMode = tailChars != null))
    }

    private fun handleInput(arguments: JsonObject, sessionId: String): ToolResultContent {
        val id = str(arguments, "process_id") ?: return err("缺少参数 process_id。")
        ctx.engine.processes.find(id, sessionId)
            ?: return err("未找到进程 $id（进程重启后内存记录会丢失）。")
        // input 允许空字符串（比如单独发一个回车），不 trim
        val rawInput = arguments["input"]?.jsonPrimitive?.contentOrNull
        val appendNewline = arguments["append_newline"]?.jsonPrimitive?.booleanOrNull ?: true
        val signal = str(arguments, "signal")
        return when (val out = ctx.engine.processes.sendInput(id, rawInput, appendNewline, signal)) {
            is SendInputOutcome.Sent -> plain("✅ ${out.note}（process_id=$id）。随后可用 action=\"read\" 查看响应。")
            is SendInputOutcome.Rejected -> err(out.reason)
        }
    }

    private fun handleStop(arguments: JsonObject, sessionId: String): ToolResultContent {
        val id = str(arguments, "process_id") ?: return err("缺少参数 process_id。")
        val before = ctx.engine.processes.find(id, sessionId)
            ?: return err("未找到进程 $id（进程重启后内存记录会丢失）。")
        val wasRunning = before.state == ProcessState.RUNNING
        val after = ctx.engine.processes.stop(id) ?: before
        return plain(ProcessResultText.stopResult(after, wasRunning))
    }

    private fun prop(description: String, type: String = "string") = buildJsonObject {
        put("type", type)
        put("description", description)
    }

    companion object {
        const val TOOL_NAME = "workenv_process"
    }
}
