package com.mine.minechat.core.domain.session

import com.mine.minechat.core.model.session.SessionEvent
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

fun SessionEvent.field(name: String) = (payload[name] as? JsonPrimitive)?.contentOrNull
fun SessionEvent.number(name: String) = field(name)?.toLongOrNull()
fun SessionEvent.stepKey() = field("step")?.let { listOfNotNull(field("flowTaskId"), it).joinToString(" · ") }

class SessionMetrics(events: List<SessionEvent>) {
    private val groups = events.groupBy { it.type }
    private fun of(type: String) = groups[type].orEmpty()
    private val ends = of("request/end")
    private val tools = of("tool/dispatch/end")
    private val legacy = of("step/end").filter { it.field("runId") == null }
    val legacySteps = legacy.size
    val legacyInput = sum(legacy, "promptTokens")
    val legacyOutput = sum(legacy, "completionTokens")
    val attempts = of("request/start").size
    val steps = of("step/start").size
    val calls = of("tool/dispatch/start").size
    val failures = ends.count { it.field("status") == "failed" }
    val retries = of("retry/start").size
    private fun sum(rows: List<SessionEvent>, field: String) = rows.mapNotNull { it.number(field) }.takeIf { it.isNotEmpty() }?.sum()
    val runMs = sum(of("run/end"), "durationMs")
    val requestMs = sum(ends, "durationMs")
    val toolMs = sum(tools, "durationMs")
    val waitMs = sum(of("approval/end"), "durationMs")
    val retryMs = sum(of("retry/end"), "durationMs")
    val compressionMs = sum(of("compression/end"), "durationMs")
    val input = sum(ends, "input")
    val output = sum(ends, "output")
    val cacheRead = sum(ends, "cacheRead")
    val cacheWrite = sum(ends, "cacheWrite")
    val usageSamples = ends.count { it.number("input") != null || it.number("output") != null }
    private val cache = ends.filter { it.number("input") != null && it.number("cacheRead") != null }
    val cacheSamples = cache.size
    val cacheRatio = sum(cache, "input")?.takeIf { it > 0 }?.let { sum(cache, "cacheRead")!!.toDouble() / it }
    private val decodes = ends.filter { it.field("status") == "completed" && (it.number("decodeMs") ?: 0) > 0 && it.number("output") != null }
    val speed = sum(decodes, "decodeMs")?.let { sum(decodes, "output")!! * 1000.0 / it }
    val decodeMs = sum(ends, "decodeMs")
    val lastContext = ends.lastOrNull { it.number("input") != null }?.number("input")
    val intervals = (ends + tools).mapNotNull { event ->
        val start = event.number("startOffsetMs") ?: return@mapNotNull null
        val duration = event.number("durationMs") ?: return@mapNotNull null
        TimedActivity(event.field("name") ?: event.field("model") ?: event.type, start, start + duration, event.type == "tool/dispatch/end")
    }.sortedBy { it.start }

    private val stepGroups = events.filter { it.stepKey() != null }.groupBy { it.field("runId") to it.stepKey() }
    private val firsts = stepGroups.values.mapNotNull { group ->
        val start = group.firstOrNull { it.type == "step/start" }?.number("offsetMs") ?: return@mapNotNull null
        group.firstOrNull { it.type == "request/first" && it.field("compressionId") == null }?.number("offsetMs")?.minus(start)
    }
    val firstSamples = firsts.size
    val firstMs = firsts.takeIf { it.isNotEmpty() }?.average()
    val intervalMs = tools.groupBy { it.field("runId") }.values.mapNotNull { group ->
        unionMillis(group.mapNotNull { event ->
            val start = event.number("startOffsetMs") ?: return@mapNotNull null
            event.number("durationMs")?.let { start to start + it }
        })
    }.takeIf { it.isNotEmpty() }?.sum()
    val spanMs = events.takeIf { it.size >= 2 }?.let { rows -> rows.maxOf { it.ts } - rows.minOf { it.ts } }
}

internal fun unionMillis(intervals: List<Pair<Long, Long>>): Long? {
    if (intervals.isEmpty()) return null
    val sorted = intervals.sortedBy { it.first }
    var previousEnd = sorted.first().first
    var total = 0L
    for ((start, end) in sorted) {
        total += (end - maxOf(start, previousEnd)).coerceAtLeast(0)
        previousEnd = maxOf(previousEnd, end)
    }
    return total
}

data class TimedActivity(val label: String, val start: Long, val end: Long, val tool: Boolean)
data class StepTransition(val gapMs: Long?, val contextDelta: Long?)

internal fun transitions(events: List<SessionEvent>): Map<String, StepTransition> = buildMap {
    events.filter { it.stepKey() != null }.groupBy { it.field("flowTaskId") }.values.forEach { branch ->
        var previousEnd: Long? = null
        var previousInput: Long? = null
        branch.groupBy { it.stepKey()!! }.forEach { (step, group) ->
            val start = group.firstOrNull { it.type == "step/start" }?.number("offsetMs")
            val input = group.lastOrNull { it.type == "request/end" }?.number("input")
            put(step, StepTransition(previousEnd?.let { end -> start?.minus(end) }, previousInput?.let { old -> input?.minus(old) }))
            previousEnd = group.mapNotNull { it.number("offsetMs") }.maxOrNull()
            previousInput = input
        }
    }
}
