package com.mine.mio.core.tools.local

import com.mine.mio.core.domain.tool.BackgroundJobCenter
import com.mine.mio.core.domain.tool.BackgroundJobSnapshot
import com.mine.mio.core.domain.tool.JOB_TOOL_ID
import com.mine.mio.core.domain.tool.JobCancelAction
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.ToolSource
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

private const val DEFAULT_OUTPUT_LIMIT = 8_000
private const val MAX_OUTPUT_LIMIT = 20_000
private const val MAX_WAIT_SECONDS = 60

// 会话隔离规则：作业声明了归属 sessionId 时，仅对同会话可见；无归属（全局/旧数据）或直调空会话放行。
internal fun BackgroundJobSnapshot.visibleTo(callerSessionId: String): Boolean =
    callerSessionId.isBlank() || sessionId.isNullOrBlank() || sessionId == callerSessionId

// 统一后台作业三件套：job_list + job_output + job_cancel
fun backgroundJobTools(center: BackgroundJobCenter): List<Tool> = listOf(
    JobListTool(center),
    JobOutputTool(center),
    JobCancelTool(center),
)

// 读取当前会话后台作业的输出正文（支持 offset/limit 分片、tail_chars 尾读、wait_seconds 阻塞等待）。
class JobOutputTool(private val center: BackgroundJobCenter) : Tool {

    override val definition = ToolDefinition(
        name = TOOL_NAME,
        description = "跨类型后台输出读取：按 job_id 分片读取当前会话后台作业（MCP / 生图 / 生视频 / Shell）的完整输出或回执正文，" +
            "支持 offset+limit 切片、tail_chars 尾读与 wait_seconds 阻塞等待。终端进程交互输入（stdin/Ctrl+C）请用 workenv_process。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("job_id", buildJsonObject {
                    put("type", "string")
                    put("description", "后台作业 id（来自 job_list 或提交回执）")
                })
                put("offset", buildJsonObject {
                    put("type", "integer")
                    put("description", "字符起始偏移，默认 0")
                })
                put("limit", buildJsonObject {
                    put("type", "integer")
                    put("description", "本次最多读取字符数，默认 8000，上限 20000")
                })
                put("tail_chars", buildJsonObject {
                    put("type", "integer")
                    put("description", "可选：直接读取末尾 N 字符（1..20000；设置后忽略 offset/limit）")
                })
                put("wait_seconds", buildJsonObject {
                    put("type", "integer")
                    put("description", "可选：若作业仍在运行，最多等待 N 秒（0..60，默认 0 不等待）再读输出")
                })
            })
            put("required", buildJsonArray { add(JsonPrimitive("job_id")) })
        },
        source = ToolSource.LOCAL,
        group = JOB_TOOL_ID,
        access = com.mine.mio.core.model.ToolAccess.READ,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        com.mine.mio.core.tools.ToolArgGuards.rejectUnknownKeys(arguments, ALLOWED_KEYS, TOOL_NAME)?.let { return it }
        val id = (arguments["job_id"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim().orEmpty()
        if (id.isEmpty()) return ToolResultContent("缺少参数 job_id。", isError = true)
        var snapshot = center.jobs.value.firstOrNull { it.id == id && it.visibleTo(call.sessionId) }
            ?: return ToolResultContent("未找到后台作业 $id（进程重启后内存作业会清空，或作业不属于当前会话）。", isError = true)

        val waitSeconds = com.mine.mio.core.tools.ToolArgGuards.optNonNegativeInt(arguments, "wait_seconds", 0)
            .coerceAtMost(MAX_WAIT_SECONDS)
        if (waitSeconds > 0 && snapshot.state == "running") {
            withTimeoutOrNull(waitSeconds * 1_000L) {
                center.jobs.first { list ->
                    val cur = list.firstOrNull { it.id == id && it.visibleTo(call.sessionId) }
                    cur == null || cur.state != "running"
                }
            }
            snapshot = center.jobs.value.firstOrNull { it.id == id && it.visibleTo(call.sessionId) } ?: snapshot
        }

        val offset = com.mine.mio.core.tools.ToolArgGuards.optNonNegativeInt(arguments, "offset", 0)
        val limit = com.mine.mio.core.tools.ToolArgGuards.optPositiveInt(arguments, "limit", DEFAULT_OUTPUT_LIMIT, MAX_OUTPUT_LIMIT)
        val tailChars = com.mine.mio.core.tools.ToolArgGuards.optPositiveIntOrNull(arguments, "tail_chars", MAX_OUTPUT_LIMIT)
        val full = center.readOutput(id)
        if (full.isEmpty()) {
            val hint = when {
                snapshot.state == "running" -> "作业 $id 仍在运行中，暂无输出。"
                !snapshot.error.isNullOrBlank() -> "作业 $id 已结束（${snapshot.state}）：${snapshot.error}"
                snapshot.artifacts.isNotEmpty() ->
                    "作业 $id 已完成，产物：${snapshot.artifacts.joinToString(", ") { it.uri }}"
                else -> "作业 $id（${snapshot.state}）无正文输出。"
            }
            return ToolResultContent(hint)
        }
        if (tailChars != null) {
            val start = (full.length - tailChars).coerceAtLeast(0)
            val slice = full.substring(start)
            val prefix = if (start > 0) "（已截取末尾 ${slice.length} / 共 ${full.length} 字符）\n" else ""
            return ToolResultContent(prefix + slice)
        }
        val start = offset.coerceAtMost(full.length)
        val end = (start + limit).coerceAtMost(full.length)
        val slice = full.substring(start, end)
        val footer = if (end < full.length) "\n\n（已读 $start..$end / 共 ${full.length} 字符，可传 offset=$end 续读）" else ""
        return ToolResultContent(slice + footer)
    }

    companion object {
        const val TOOL_NAME = "job_output"
        private val ALLOWED_KEYS = setOf("job_id", "offset", "limit", "tail_chars", "wait_seconds")
    }
}

// 依据提供者声明的动作取消请求或停止跟踪（严守当前会话隔离），不支持时直接返回能力限制。
class JobCancelTool(private val center: BackgroundJobCenter) : Tool {

    override val definition = ToolDefinition(
        name = TOOL_NAME,
        description = "跨类型后台作业取消：停止当前会话的后台作业（MCP 请求取消、HTTP 生图停止本地作业、Shell 终止进程；" +
            "视频仅停止跟踪不取消远端生成，ComfyUI 生图暂不支持取消）。仅需控制终端进程时也可用 workenv_process(action=\"stop\")。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("job_id", buildJsonObject {
                    put("type", "string")
                    put("description", "后台作业 id")
                })
            })
            put("required", buildJsonArray { add(JsonPrimitive("job_id")) })
        },
        source = ToolSource.LOCAL,
        group = JOB_TOOL_ID,
        access = com.mine.mio.core.model.ToolAccess.CHANGE,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        com.mine.mio.core.tools.ToolArgGuards.rejectUnknownKeys(arguments, setOf("job_id"), TOOL_NAME)?.let { return it }
        val id = (arguments["job_id"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim().orEmpty()
        if (id.isEmpty()) return ToolResultContent("缺少参数 job_id。", isError = true)
        val snapshot = center.jobs.value.firstOrNull { it.id == id && it.visibleTo(call.sessionId) }
            ?: return ToolResultContent("未找到后台作业 $id。", isError = true)
        if (snapshot.state != "running") {
            return ToolResultContent("作业 $id 已处于 ${snapshot.state}，无需取消。")
        }
        if (snapshot.cancelAction == JobCancelAction.UNSUPPORTED) {
            return ToolResultContent("作业 $id 当前不支持取消，未发送取消请求。", isError = true)
        }
        center.cancel(id)
        return ToolResultContent(when (snapshot.cancelAction) {
            JobCancelAction.STOP_TRACKING -> "已请求停止跟踪作业 $id，远端生成不会因此取消。"
            else -> "已请求取消后台作业 $id。"
        })
    }

    companion object {
        const val TOOL_NAME = "job_cancel"
    }
}
