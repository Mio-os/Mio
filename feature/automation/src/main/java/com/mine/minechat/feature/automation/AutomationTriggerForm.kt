package com.mine.minechat.feature.automation

import com.mine.minechat.core.model.AutomationTrigger
import java.time.Instant
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

// 触发器表单纯函数（编辑器消费，单测直钉）：七种触发器的字符串参数 → AutomationTrigger；
// 解析失败 = null（编辑器给可读提示，不落库）。时区一律系统缺省（M2 口径）。

internal val AT_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
internal val TIME_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
// 解析用 H:mm（单位数小时也收，如 "9:00"）；归一输出恒 HH:mm
internal val TIME_PARSE: DateTimeFormatter = DateTimeFormatter.ofPattern("H:mm")

// 指定时刻（yyyy-MM-dd HH:mm → At；已过时刻照建——TriggerScheduler 对过期一次性返回不再触发）
internal fun parseAt(text: String): AutomationTrigger.At? = try {
    AutomationTrigger.At(LocalDateTime.parse(text.trim(), AT_FORMAT).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli())
} catch (e: Throwable) {
    null
}

// 相对延迟（分钟 → After 秒）
internal fun parseAfter(minutes: Long): AutomationTrigger.After =
    AutomationTrigger.After(minutes * 60)

// 固定间隔（分钟 → Every 秒；TriggerScheduler 内部钳 ≥60s）
internal fun parseEvery(minutes: Long): AutomationTrigger.Every =
    AutomationTrigger.Every(minutes * 60)

// 每日墙钟（H:mm → Daily；坏时刻 = null）
internal fun parseDaily(text: String): AutomationTrigger.Daily? = try {
    AutomationTrigger.Daily(LocalTime.parse(text.trim(), TIME_PARSE).format(TIME_FORMAT), ZoneId.systemDefault().id)
} catch (e: Throwable) {
    null
}

// 每周墙钟（H:mm + ISO 星期集合 1-7 → Weekly；坏时刻/空集合 = null）
internal fun parseWeekly(text: String, weekdays: Set<Int>): AutomationTrigger.Weekly? {
    if (weekdays.isEmpty()) return null
    return try {
        AutomationTrigger.Weekly(LocalTime.parse(text.trim(), TIME_PARSE).format(TIME_FORMAT), ZoneId.systemDefault().id, weekdays)
    } catch (e: Throwable) {
        null
    }
}

// cron（五段表达式 → Cron；合法性由 CronExpression.nextMatch 实测——能算出未来时刻才算合法）
internal fun parseCron(expression: String): AutomationTrigger.Cron? {
    val expr = expression.trim()
    if (expr.isEmpty()) return null
    val trigger = AutomationTrigger.Cron(expr, ZoneId.systemDefault().id)
    val next = com.mine.minechat.core.automation.trigger.CronExpression
        .nextMatch(expr, trigger.zone, Instant.now())
    return if (next == null) null else trigger
}

// 事件触发（事件名集合；空集 = null）
internal fun parseEvent(events: Set<String>): AutomationTrigger.Event? =
    events.takeIf { it.isNotEmpty() }?.let { AutomationTrigger.Event(it) }

// 触发器描述（列表副标题 + 详情摘要共用）
internal fun triggerDescription(trigger: AutomationTrigger): String = when (trigger) {
    is AutomationTrigger.At -> "一次性 · " + formatTimestamp(trigger.instant)
    is AutomationTrigger.After -> "延迟 ${trigger.delaySeconds / 60} 分钟"
    is AutomationTrigger.Every -> "每 ${trigger.intervalSeconds / 60} 分钟"
    is AutomationTrigger.Daily -> "每日 ${trigger.time}"
    is AutomationTrigger.Weekly -> "每周 ${trigger.weekdays.joinToString()} ${trigger.time}"
    is AutomationTrigger.Cron -> "cron ${trigger.expression}"
    is AutomationTrigger.Event -> "事件触发（OR）"
}

internal fun formatTimestamp(epochMs: Long): String =
    Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault())
        .format(DateTimeFormatter.ofPattern("MM-dd HH:mm"))

// ── 事件触发条件（已接线五件；job_finished 常量保留未接线不进选择器）──

internal val WIRED_EVENTS = listOf(
    com.mine.minechat.core.model.AutomationEvent.TURN_FINISHED,
    com.mine.minechat.core.model.AutomationEvent.SESSION_LEFT,
    com.mine.minechat.core.model.AutomationEvent.CONTEXT_COMPACTED,
    com.mine.minechat.core.model.AutomationEvent.APP_HIDDEN,
    com.mine.minechat.core.model.AutomationEvent.APP_STARTED,
)

// 事件条件人读标签（列表/详情/编辑器共用）
@androidx.compose.runtime.Composable
internal fun eventLabel(event: String): String = androidx.compose.ui.res.stringResource(
    when (event) {
        com.mine.minechat.core.model.AutomationEvent.TURN_FINISHED -> R.string.automation_event_turn_finished
        com.mine.minechat.core.model.AutomationEvent.SESSION_LEFT -> R.string.automation_event_session_left
        com.mine.minechat.core.model.AutomationEvent.CONTEXT_COMPACTED -> R.string.automation_event_context_compacted
        com.mine.minechat.core.model.AutomationEvent.APP_HIDDEN -> R.string.automation_event_app_hidden
        else -> R.string.automation_event_app_started
    },
)
