package com.mine.minechat.core.tools.local

import com.mine.minechat.core.domain.tool.BackgroundJobCenter
import com.mine.minechat.core.domain.tool.JOB_TOOL_ID
import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.domain.tool.ToolCallContext
import com.mine.minechat.core.model.ToolDefinition
import com.mine.minechat.core.model.ToolResultContent
import com.mine.minechat.core.model.ToolSource
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

// 后台作业清单工具 job_list（#72 M5-B）：绑 BackgroundJobCenter（#70 后台中心同一数据源）——
// 模型侧的统一作业视图：容器后台命令等全部登记作业的状态一表可查。
// v1 只读：作业详情/取消走各家族既有工具（workenv_bg_status/output/cancel 等）。
class JobListTool(private val center: BackgroundJobCenter) : Tool {

    override val definition = ToolDefinition(
        name = TOOL_NAME,
        description = "列出当前进程内的全部后台作业及状态（running/finished/failed/cancelled，新作业在前）。" +
            "适合确认自己起的后台命令跑完没有。作业状态不持久：进程重启即清空。" +
            "容器作业的详情与取消用 workenv_bg_status / workenv_bg_output / workenv_bg_cancel。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {})
        },
        source = ToolSource.LOCAL,
        group = JOB_TOOL_ID,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        val jobs = center.jobs.value
        if (jobs.isEmpty()) return ToolResultContent("当前没有后台作业。")
        val running = jobs.count { it.state == "running" }
        val lines = jobs.take(LIST_CAP).joinToString("\n") { j ->
            val err = j.error
            val tail = when {
                err != null -> "（${err.take(60)}）"
                j.exit != null && j.state != "running" -> "（exit=${j.exit}）"
                else -> ""
            }
            "· ${j.id} [${j.state}] ${j.command.take(60)}$tail"
        }
        val more = if (jobs.size > LIST_CAP) "\n（共 ${jobs.size} 个，仅列最近 $LIST_CAP 个）" else ""
        return ToolResultContent("后台作业 ${jobs.size} 个（运行中 $running）：\n$lines$more")
    }

    companion object {
        const val TOOL_NAME = "job_list"
        const val LIST_CAP = 20
    }
}