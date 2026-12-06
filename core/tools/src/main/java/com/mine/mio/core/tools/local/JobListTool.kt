package com.mine.mio.core.tools.local

import com.mine.mio.core.domain.tool.BackgroundJobCenter
import com.mine.mio.core.domain.tool.JOB_TOOL_ID
import com.mine.mio.core.domain.tool.JobKind
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.ToolSource
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

// 后台作业统一清单工具 job_list：聚合 Shell / MCP / 媒体等全部 JobProvider 状态一表可查。
class JobListTool(private val center: BackgroundJobCenter) : Tool {

    override val definition = ToolDefinition(
        name = TOOL_NAME,
        description = "跨类型后台总管：列出当前会话最近 20 个后台作业（聚合 MCP / 生图 / 生视频 / Shell）的 ID、状态及产物摘要，新作业在前。" +
            "若只需操作终端进程（读实时日志、发 stdin 或 Ctrl+C），优先用 workenv_process。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {})
        },
        source = ToolSource.LOCAL,
        group = JOB_TOOL_ID,
        access = com.mine.mio.core.model.ToolAccess.READ,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        val jobs = center.jobs.value.filter { it.visibleTo(call.sessionId) }
        if (jobs.isEmpty()) return ToolResultContent("当前没有后台作业。")
        val running = jobs.count { it.state == "running" }
        val lines = jobs.take(LIST_CAP).joinToString("\n") { j ->
            val kind = when (j.kind) {
                JobKind.SHELL -> "命令"
                JobKind.MCP -> "MCP"
                JobKind.MEDIA -> "媒体"
            }
            val title = j.title.ifBlank { j.command }.take(60)
            val err = j.error
            val tail = when {
                !err.isNullOrBlank() -> "（${err.take(60)}）"
                j.artifacts.isNotEmpty() && j.state == "finished" ->
                    "（产物：${j.artifacts.joinToString(", ") { it.uri }.take(80)}）"
                j.summary.isNotBlank() && j.state != "running" -> "（${j.summary.take(60)}）"
                j.exit != null && j.state != "running" -> "（exit=${j.exit}）"
                else -> ""
            }
            "· ${j.id} [${j.state}] ($kind) $title$tail"
        }
        val more = if (jobs.size > LIST_CAP) "\n（共 ${jobs.size} 个，仅列最近 $LIST_CAP 个）" else ""
        return ToolResultContent("后台作业 ${jobs.size} 个（运行中 $running）：\n$lines$more")
    }

    companion object {
        const val TOOL_NAME = "job_list"
        const val LIST_CAP = 20
    }
}
