package com.mine.minechat.core.tools.local

import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.repository.ScheduleRepository
import com.mine.minechat.core.domain.schedule.ScheduleMath
import com.mine.minechat.core.domain.tool.SCHEDULE_TOOL_ID
import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.domain.tool.ToolCallContext
import com.mine.minechat.core.model.Schedule
import com.mine.minechat.core.model.ScheduleKind
import com.mine.minechat.core.model.ToolDefinition
import com.mine.minechat.core.model.ToolResultContent
import com.mine.minechat.core.model.ToolSource
import java.util.UUID
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

// 定时唤醒工具组基类（schedule_create/list/update/delete）：到点由宿主把 Schedule.message 作为显式
// 用户消息注入会话并拉起一轮（v1 进程内定时器，被杀不响、下次打开补投）。条目落 JSON 文件，按会话隔离。
open class ScheduleToolBase(
    protected val repo: ScheduleRepository,
    protected val selection: ChatSelection,
) {
    // 会话归属读调用身份（生成链显式下传）；空串 = 无会话直调
    protected fun sessionId(call: ToolCallContext): String? =
        call.sessionId.takeIf { it.isNotBlank() } ?: selection.selectedSessionId.value?.takeIf { it.isNotBlank() }

    protected fun err(text: String) = ToolResultContent("❌ $text", isError = true)

    protected fun SessionTiming.describe(): String = when (kind) {
        ScheduleKind.ONCE -> "一次性 ${ScheduleMath.format(runAt!!)}"
        ScheduleKind.DAILY -> "每天 ${timeOfDay}"
        ScheduleKind.WEEKLY -> "每周 " + weekdays.joinToString("、") { ScheduleMath.weekdayName(it) } + " ${timeOfDay}"
        ScheduleKind.CRON -> "cron「$cron」"
    }

    protected data class SessionTiming(
        val kind: ScheduleKind,
        val runAt: Long,
        val timeOfDay: String? = null,
        val weekdays: List<Int> = emptyList(),
        val cron: String? = null,
    )

    // 解析五档时机参数（恰好一种）：非法 = null（调用方转可读错误）。
    protected fun parseTiming(args: JsonObject, now: Long): SessionTiming? {
        val afterSeconds = args["after_seconds"]?.jsonPrimitive?.contentOrNull?.toLongOrNull()
        val at = args["at"]?.jsonPrimitive?.contentOrNull?.trim()
        val daily = args["daily"]?.jsonPrimitive?.contentOrNull?.trim()
        val weekly = args["weekly"]?.jsonObject
        val cron = args["cron"]?.jsonPrimitive?.contentOrNull?.trim()
        val forms = listOfNotNull(afterSeconds, at?.takeIf { it.isNotEmpty() }, daily?.takeIf { it.isNotEmpty() }, weekly, cron?.takeIf { it.isNotEmpty() })
        if (forms.size != 1) return null
        return when {
            afterSeconds != null -> {
                if (afterSeconds < 5) return null
                SessionTiming(ScheduleKind.ONCE, now + afterSeconds * 1000)
            }
            at != null -> SessionTiming(ScheduleKind.ONCE, ScheduleMath.parseDateTime(at) ?: return null)
            daily != null -> {
                val runAt = ScheduleMath.nextRunAt(ScheduleKind.DAILY, now, timeOfDay = daily) ?: return null
                SessionTiming(ScheduleKind.DAILY, runAt, timeOfDay = daily)
            }
            weekly != null -> {
                val time = weekly["time"]?.jsonPrimitive?.contentOrNull ?: return null
                val days = weekly["weekdays"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull?.toIntOrNull() }.orEmpty()
                val runAt = ScheduleMath.nextRunAt(ScheduleKind.WEEKLY, now, timeOfDay = time, weekdays = days) ?: return null
                SessionTiming(ScheduleKind.WEEKLY, runAt, timeOfDay = time, weekdays = days)
            }
            else -> {
                val runAt = ScheduleMath.nextRunAt(ScheduleKind.CRON, now, cron = cron) ?: return null
                SessionTiming(ScheduleKind.CRON, runAt, cron = cron)
            }
        }
    }

    protected fun scheduleJson(): JsonObject = buildJsonObject {
        put("type", "object")
        put(
            "properties",
            buildJsonObject {
                put("message", buildJsonObject { put("type", "string"); put("description", "到点注入会话的显式用户消息（会拉起一轮对话）") })
                put("after_seconds", buildJsonObject { put("type", "integer"); put("description", "N 秒后（一次性，≥5）") })
                put("at", buildJsonObject { put("type", "string"); put("description", "一次性绝对时间 yyyy-MM-dd HH:mm") })
                put("daily", buildJsonObject { put("type", "string"); put("description", "每天 HH:mm") })
                put(
                    "weekly",
                    buildJsonObject {
                        put("type", "object")
                        put("description", "每周：{time: HH:mm, weekdays: [1..7]}（1=周一）")
                    },
                )
                put("cron", buildJsonObject { put("type", "string"); put("description", "五字段 cron（分 时 日 月 周）") })
            },
        )
        put("required", buildJsonArray { add("message") })
    }
}
