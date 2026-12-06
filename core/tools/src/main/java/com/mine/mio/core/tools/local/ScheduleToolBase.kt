package com.mine.mio.core.tools.local

import com.mine.mio.core.domain.ChatSelection
import com.mine.mio.core.domain.repository.AutomationRepository
import com.mine.mio.core.domain.schedule.ScheduleMath
import com.mine.mio.core.domain.tool.SCHEDULE_TOOL_ID
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.model.AutomationKind
import com.mine.mio.core.model.AutomationTask
import com.mine.mio.core.model.AutomationTrigger
import com.mine.mio.core.model.ExecutionKind
import com.mine.mio.core.model.ScheduleKind
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.ToolSource
import java.time.ZoneId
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

// 定时唤醒工具组基类（schedule_create/list/update/delete）：后端 = AutomationRepository（SESSION_WAKE 轨任务）。
// 到点由 TimeTriggerEngine 派发 → AutomationDeliverWiring 注入会话拉起一轮。
open class ScheduleToolBase(
    protected val repo: AutomationRepository,
    protected val selection: ChatSelection,
) {
    // 会话归属读调用身份（生成链显式下传）；空串 = 无会话直调
    protected fun sessionId(call: ToolCallContext): String? =
        call.sessionId.takeIf { it.isNotBlank() } ?: selection.selectedSessionId.value?.takeIf { it.isNotBlank() }

    protected fun err(text: String) = ToolResultContent("❌ $text", isError = true)

    protected data class SessionTiming(
        val trigger: AutomationTrigger,
        val nextFireAt: Long,
        val describe: String,
    )

    // 解析五档时机参数（恰好一种）→ AutomationTrigger；非法 = null
    protected fun parseTiming(args: JsonObject, now: Long): SessionTiming? {
        val afterSeconds = args["after_seconds"]?.jsonPrimitive?.contentOrNull?.toLongOrNull()
        val at = args["at"]?.jsonPrimitive?.contentOrNull?.trim()
        val daily = args["daily"]?.jsonPrimitive?.contentOrNull?.trim()
        val weekly = args["weekly"]?.jsonObject
        val cron = args["cron"]?.jsonPrimitive?.contentOrNull?.trim()
        val zone = ZoneId.systemDefault().id
        val forms = listOfNotNull(
            afterSeconds, at?.takeIf { it.isNotEmpty() }, daily?.takeIf { it.isNotEmpty() },
            weekly, cron?.takeIf { it.isNotEmpty() },
        )
        if (forms.size != 1) return null
        return when {
            afterSeconds != null -> {
                if (afterSeconds < 5) return null
                SessionTiming(
                    trigger = AutomationTrigger.After(delaySeconds = afterSeconds),
                    nextFireAt = now + afterSeconds * 1000,
                    describe = "N 秒后（${afterSeconds}s）",
                )
            }
            at != null -> {
                val runAt = ScheduleMath.parseDateTime(at) ?: return null
                SessionTiming(
                    trigger = AutomationTrigger.At(instant = runAt),
                    nextFireAt = runAt,
                    describe = "一次性 ${ScheduleMath.format(runAt)}",
                )
            }
            daily != null -> {
                val runAt = ScheduleMath.nextRunAt(ScheduleKind.DAILY, now, timeOfDay = daily) ?: return null
                SessionTiming(
                    trigger = AutomationTrigger.Daily(time = "$daily:00", zone = zone),
                    nextFireAt = runAt,
                    describe = "每天 $daily",
                )
            }
            weekly != null -> {
                val time = weekly["time"]?.jsonPrimitive?.contentOrNull ?: return null
                val days = weekly["weekdays"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull?.toIntOrNull() }.orEmpty()
                val runAt = ScheduleMath.nextRunAt(ScheduleKind.WEEKLY, now, timeOfDay = time, weekdays = days) ?: return null
                SessionTiming(
                    trigger = AutomationTrigger.Weekly(time = "$time:00", zone = zone, weekdays = days.toSet()),
                    nextFireAt = runAt,
                    describe = "每周 " + days.joinToString("、") { ScheduleMath.weekdayName(it) } + " $time",
                )
            }
            else -> {
                val runAt = ScheduleMath.nextRunAt(ScheduleKind.CRON, now, cron = cron) ?: return null
                SessionTiming(
                    trigger = AutomationTrigger.Cron(expression = cron!!, zone = zone),
                    nextFireAt = runAt,
                    describe = "cron「$cron」",
                )
            }
        }
    }

    protected fun scheduleJson(): JsonObject = buildJsonObject {
        put("type", "object")
        put(
            "properties",
            buildJsonObject {
                put("prompt", buildJsonObject {
                    put("type", "string")
                    put("description", "到点唤醒时作为用户消息送入本会话的指令正文（与 preset_id 至少填一个；不填 preset_id 时沿用当前会话预设）")
                })
                put("preset_id", buildJsonObject {
                    put("type", "string")
                    put("description", "可选：该轮唤醒临时套用的任务预设 ID；省略则沿用当前会话预设")
                })
                put("title", buildJsonObject { put("type", "string"); put("description", "任务名称（可省略）") })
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
                put("max_runs", buildJsonObject {
                    put("type", "integer")
                    put("description", "可选：周期任务最多执行次数（≥1），达到后自动停用；防止无限循环消耗额度")
                })
                put("cancel_on_job_id", buildJsonObject {
                    put("type", "string")
                    put("description", "可选（仅一次性延时/定点任务）：绑定后台作业/子代理 ID 或 \"*\"（本会话任意后台终态事件），对方提前结束时自动撤销本定时任务")
                })
            },
        )
    }
}
