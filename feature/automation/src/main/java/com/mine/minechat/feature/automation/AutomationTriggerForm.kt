package com.mine.minechat.feature.automation

import com.mine.minechat.core.model.AutomationTrigger
import com.mine.minechat.core.automation.trigger.CronExpression
import java.time.Instant
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

// 触发器表单纯函数（编辑器消费，单测直钉）：六档触发器的表单态 → AutomationTrigger 集合；
// 解析失败 = 该档 null（编辑器给可读提示，不落库）。时区一律系统缺省（M2 口径）。
// 2026-11-09 v2：单触发 → 多选集合；Event 档退役；新增 Rounds（每 N 轮）档。

internal val EveryWeekday = (1..7).toSet()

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
internal fun parseDaily(text: String, zone: String = ZoneId.systemDefault().id): AutomationTrigger.Daily? = try {
    AutomationTrigger.Daily(LocalTime.parse(text.trim(), TIME_PARSE).format(TIME_FORMAT), zone)
} catch (e: Throwable) {
    null
}

// 每周墙钟（H:mm + ISO 星期集合 1-7 → Weekly；坏时刻/空集合 = null）
internal fun parseWeekly(
    text: String, weekdays: Set<Int>, zone: String = ZoneId.systemDefault().id,
): AutomationTrigger.Weekly? {
    if (weekdays.isEmpty()) return null
    return try {
        AutomationTrigger.Weekly(LocalTime.parse(text.trim(), TIME_PARSE).format(TIME_FORMAT), zone, weekdays)
    } catch (e: Throwable) {
        null
    }
}

// cron（五段表达式 → Cron；合法性由 CronExpression.nextMatch 实测——能算出未来时刻才算合法）
internal fun parseCron(expression: String, zone: String = ZoneId.systemDefault().id): AutomationTrigger.Cron? =
    cronNext(expression, zone, Instant.now())?.let { AutomationTrigger.Cron(expression.trim(), zone) }

internal fun cronNext(expression: String, zone: String, from: Instant): Long? =
    CronExpression.nextMatch(expression, zone, from)

// 每 N 轮（正整数 → Rounds；非法 = null）
internal fun parseRounds(text: String): AutomationTrigger.Rounds? =
    text.trim().toIntOrNull()?.takeIf { it > 0 }?.let { AutomationTrigger.Rounds(it) }

// ── 多档表单态 → 触发器集合（编辑器「保存」消费）──

// 六档表单态（每档独立开关 + 参数；启用档至少一个才能保存）
internal data class TriggerFormState(
    // 一次性（At/AFTER 两形态合一档）
    val onceEnabled: Boolean = false,
    val onceByClock: Boolean = true, // true = 指定时刻 / false = 延迟分钟
    val onceAtText: String = "",
    val onceAfterMinutes: String = "",
    // 固定间隔
    val everyEnabled: Boolean = false,
    val everyMinutes: String = "",
    // 每日
    val dailyEnabled: Boolean = false,
    val dailyTime: String = "",
    val dailyZone: String = ZoneId.systemDefault().id,
    // 每周
    val weeklyEnabled: Boolean = false,
    val weeklyTime: String = "",
    val weeklyWeekdays: Set<Int> = emptySet(),
    val weeklyZone: String = ZoneId.systemDefault().id,
    // cron
    val cronEnabled: Boolean = false,
    val cronExpr: String = "",
    val cronZone: String = ZoneId.systemDefault().id,
    // 每 N 轮
    val roundsEnabled: Boolean = false,
    val roundsEvery: String = "",
)

// 从既有触发器集合回填表单态（编辑既有任务）
internal fun formStateOf(triggers: List<AutomationTrigger>): TriggerFormState {
    val at = triggers.filterIsInstance<AutomationTrigger.At>().firstOrNull()
    val after = triggers.filterIsInstance<AutomationTrigger.After>().firstOrNull()
    val every = triggers.filterIsInstance<AutomationTrigger.Every>().firstOrNull()
    val daily = triggers.filterIsInstance<AutomationTrigger.Daily>().firstOrNull()
    val weekly = triggers.filterIsInstance<AutomationTrigger.Weekly>().firstOrNull()
    val cron = triggers.filterIsInstance<AutomationTrigger.Cron>().firstOrNull()
    val rounds = triggers.filterIsInstance<AutomationTrigger.Rounds>().firstOrNull()
    return TriggerFormState(
        onceEnabled = at != null || after != null,
        onceByClock = at != null || (at == null && after == null),
        onceAtText = at?.let {
            LocalDateTime.ofInstant(Instant.ofEpochMilli(it.instant), ZoneId.systemDefault()).format(AT_FORMAT)
        } ?: "",
        onceAfterMinutes = after?.let { (it.delaySeconds / 60).toString() } ?: "",
        everyEnabled = every != null,
        everyMinutes = every?.let { (it.intervalSeconds / 60).toString() } ?: "",
        dailyEnabled = daily != null,
        dailyTime = daily?.time ?: "",
        dailyZone = daily?.zone ?: ZoneId.systemDefault().id,
        weeklyEnabled = weekly != null,
        weeklyTime = weekly?.time ?: "",
        weeklyWeekdays = weekly?.weekdays ?: emptySet(),
        weeklyZone = weekly?.zone ?: ZoneId.systemDefault().id,
        cronEnabled = cron != null,
        cronExpr = cron?.expression ?: "",
        cronZone = cron?.zone ?: ZoneId.systemDefault().id,
        roundsEnabled = rounds != null,
        roundsEvery = rounds?.everyNTurns?.toString() ?: "",
    )
}

// 表单态 → 触发器集合；启用档解析失败 → 该档 null（调用方按档给错误提示）
internal data class TriggerBuildResult(
    val triggers: List<AutomationTrigger>,
    // 解析失败的启用档（给可读错误用；空 = 全部通过）
    val invalid: Boolean,
)

internal fun buildTriggers(state: TriggerFormState): TriggerBuildResult {
    val out = mutableListOf<AutomationTrigger>()
    var invalid = false
    if (state.onceEnabled) {
        val t = if (state.onceByClock) {
            parseAt(state.onceAtText)
        } else {
            state.onceAfterMinutes.trim().toLongOrNull()?.takeIf { it > 0 }?.let(::parseAfter)
        }
        if (t == null) invalid = true else out += t
    }
    if (state.everyEnabled) {
        val t = state.everyMinutes.trim().toLongOrNull()?.takeIf { it > 0 }?.let(::parseEvery)
        if (t == null) invalid = true else out += t
    }
    if (state.dailyEnabled) {
        val t = parseDaily(state.dailyTime, state.dailyZone)
        if (t == null) invalid = true else out += t
    }
    if (state.weeklyEnabled) {
        val t = parseWeekly(state.weeklyTime, state.weeklyWeekdays, state.weeklyZone)
        if (t == null) invalid = true else out += t
    }
    if (state.cronEnabled) {
        val t = parseCron(state.cronExpr, state.cronZone)
        if (t == null) invalid = true else out += t
    }
    if (state.roundsEnabled) {
        val t = parseRounds(state.roundsEvery)
        if (t == null) invalid = true else out += t
    }
    return TriggerBuildResult(out, invalid)
}

// ── 详情页开关（六档逐档开/关）──

// 六档触发器的类型标识：详情页每档一个开关，按档读写同一份 TriggerFormState
internal enum class TriggerKind { ONCE, EVERY, DAILY, WEEKLY, CRON, ROUNDS }

internal fun AutomationTrigger.kind(): TriggerKind = when (this) {
    is AutomationTrigger.At, is AutomationTrigger.After -> TriggerKind.ONCE
    is AutomationTrigger.Every -> TriggerKind.EVERY
    is AutomationTrigger.Daily -> TriggerKind.DAILY
    is AutomationTrigger.Weekly -> TriggerKind.WEEKLY
    is AutomationTrigger.Cron -> TriggerKind.CRON
    is AutomationTrigger.Rounds -> TriggerKind.ROUNDS
}

// 该档当前是否启用
internal fun TriggerFormState.isEnabled(kind: TriggerKind): Boolean = when (kind) {
    TriggerKind.ONCE -> onceEnabled
    TriggerKind.EVERY -> everyEnabled
    TriggerKind.DAILY -> dailyEnabled
    TriggerKind.WEEKLY -> weeklyEnabled
    TriggerKind.CRON -> cronEnabled
    TriggerKind.ROUNDS -> roundsEnabled
}

// 开/关一档：开启时就地补默认参数（开关即生效，绝不落半截配置）；
// 关闭只翻开关，参数留着——再开回来还是上次的值
internal fun TriggerFormState.toggle(
    kind: TriggerKind,
    now: LocalDateTime = LocalDateTime.now(),
): TriggerFormState = when (kind) {
    TriggerKind.ONCE -> if (onceEnabled) {
        copy(onceEnabled = false)
    } else {
        copy(onceEnabled = true, onceAtText = onceAtText.ifBlank { now.plusHours(1).format(AT_FORMAT) })
    }
    TriggerKind.EVERY -> if (everyEnabled) copy(everyEnabled = false)
    else copy(everyEnabled = true, everyMinutes = everyMinutes.ifBlank { "60" })
    TriggerKind.DAILY -> if (dailyEnabled) copy(dailyEnabled = false)
    else copy(dailyEnabled = true, dailyTime = dailyTime.ifBlank { "09:00" })
    TriggerKind.WEEKLY -> if (weeklyEnabled) copy(weeklyEnabled = false)
    else copy(
        weeklyEnabled = true,
        weeklyTime = weeklyTime.ifBlank { "09:00" },
        weeklyWeekdays = weeklyWeekdays.ifEmpty { setOf(1) },
    )
    TriggerKind.CRON -> if (cronEnabled) copy(cronEnabled = false)
    else copy(cronEnabled = true, cronExpr = cronExpr.ifBlank { "0 9 * * *" })
    TriggerKind.ROUNDS -> if (roundsEnabled) copy(roundsEnabled = false)
    else copy(roundsEnabled = true, roundsEvery = roundsEvery.ifBlank { "6" })
}

// 该档参数的人读一行（开关下方那行的副标题）
internal fun TriggerFormState.paramSummary(kind: TriggerKind): String = when (kind) {
    TriggerKind.ONCE -> if (onceByClock) onceAtText else "延迟 $onceAfterMinutes 分钟"
    TriggerKind.EVERY -> "每 $everyMinutes 分钟"
    TriggerKind.DAILY -> "每日 $dailyTime"
    TriggerKind.WEEKLY -> repeatSummary(weeklyWeekdays, weeklyTime)
    TriggerKind.CRON -> cronExpr
    TriggerKind.ROUNDS -> "第 $roundsEvery 轮"
}

// ── 人读描述（列表副标题 + 详情摘要共用）──

internal fun triggerDescription(trigger: AutomationTrigger): String = when (trigger) {
    is AutomationTrigger.At -> "一次性 · " + formatTimestamp(trigger.instant)
    is AutomationTrigger.After -> "延迟 ${trigger.delaySeconds / 60} 分钟"
    is AutomationTrigger.Every -> "每 ${trigger.intervalSeconds / 60} 分钟"
    is AutomationTrigger.Daily -> "每日 ${trigger.time}"
    is AutomationTrigger.Weekly -> repeatSummary(trigger.weekdays, trigger.time)
    is AutomationTrigger.Cron -> "cron ${trigger.expression}"
    is AutomationTrigger.Rounds -> "每 ${trigger.everyNTurns} 轮"
}

private fun repeatSummary(days: Set<Int>, time: String): String =
    if (days == EveryWeekday) "每日 $time"
    else "每周${days.sorted().joinToString("、", transform = ::weekdayLabel)} $time"

// 触发器集合的人读描述（多档顿号连接；空 = 未配置）
internal fun triggersDescription(triggers: List<AutomationTrigger>): String =
    triggers.joinToString("、") { triggerDescription(it) }.ifBlank { "未配置触发" }

internal fun weekdayLabel(iso: Int): String = when (iso) {
    1 -> "一"; 2 -> "二"; 3 -> "三"; 4 -> "四"; 5 -> "五"; 6 -> "六"; else -> "日"
}

internal fun formatTimestamp(epochMs: Long): String =
    Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault())
        .format(DateTimeFormatter.ofPattern("MM-dd HH:mm"))
