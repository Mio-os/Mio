package com.mine.minechat.core.domain.session

import com.mine.minechat.core.model.session.SessionEvent

/** 哪些已保存的回复已由助手步骤呈现。一次运行在插话后可以包含多条独立回复。 */
internal fun coveredTraceReplies(lines: List<HistoryLine>): Set<String> {
    val covered = mutableSetOf<String>()
    val unlinkedRuns = mutableSetOf<Pair<String, String?>>()
    val legacyTimes = mutableListOf<Long>()
    var legacyTurnStart: Int? = null
    var legacyStep: SessionEvent? = null
    for (line in lines) {
        val event = line.event
        when (event.type) {
            "assistant/message" -> {
                val id = event.field("replyId") ?: event.field("messageId")
                val run = event.outputScope()
                when {
                    id != null -> covered.add(id)
                    run != null -> unlinkedRuns.add(run)
                    else -> {
                        // 早期日志在异步落盘时取时间，输出可能晚于回复保存。步骤开始落在该回复的生成区间。
                        val start = legacyStep?.takeIf { it.field("step") == event.field("step") }
                        legacyTimes.add(start?.ts ?: event.ts)
                        legacyStep = null
                    }
                }
            }
            "step/start" -> if (event.unscoped()) legacyStep = event
            "step/end" -> if (event.unscoped()) legacyStep = null
            "turn/start" -> if (event.unscoped()) {
                legacyTurnStart = legacyTimes.size
                legacyStep = null
            }
            "turn/end" -> if (event.unscoped()) {
                val start = legacyTurnStart
                val message = event.field("messageId")
                if (start != null && start < legacyTimes.size && message != null) {
                    covered.add(message)
                    legacyTimes.subList(start, legacyTimes.size).clear()
                }
                legacyTurnStart = null
                legacyStep = null
            }
        }
    }
    if (unlinkedRuns.isNotEmpty()) {
        val candidates = mutableMapOf<Pair<String, String?>, MutableSet<String>>()
        for (line in lines) {
            val event = line.event
            val run = event.outputScope() ?: continue
            if (run !in unlinkedRuns) continue
            val id = when (event.type) {
                "assistant/message" -> event.field("replyId") ?: event.field("messageId")
                "message/committed", "message/stored" -> event.field("messageId").takeIf { event.field("role") == "Assistant" }
                "turn/end", "run/end", "run/record" -> event.field("messageId")
                else -> null
            } ?: continue
            candidates.getOrPut(run) { mutableSetOf() }.add(id)
        }
        for (ids in candidates.values) ids.singleOrNull()?.let(covered::add)
    }
    if (legacyTimes.isNotEmpty()) covered += legacyTraceReplies(lines, legacyTimes)
    return covered
}

private fun SessionEvent.outputScope() = field("runId")?.let { it to field("flowTaskId") }
private fun SessionEvent.unscoped() = field("runId") == null && field("replyId") == null

/** 无关联 ID 的早期日志只匹配落在唯一一条回复生成区间内的输出。 */
private fun legacyTraceReplies(lines: List<HistoryLine>, times: MutableList<Long>): Set<String> {
    val byStart = lines.mapNotNull { it.message }.filter { it.role == "Assistant" && it.ended != null && it.ended >= it.time }
        .distinctBy { it.id }.sortedBy { it.time }
    val byEnd = byStart.sortedBy { it.ended }
    val active = mutableSetOf<String>()
    times.sort()
    var start = 0
    var end = 0
    return buildSet {
        for (ts in times) {
            while (start < byStart.size && byStart[start].time <= ts) active.add(byStart[start++].id)
            while (end < byEnd.size && requireNotNull(byEnd[end].ended) < ts) active.remove(byEnd[end++].id)
            active.singleOrNull()?.let(::add)
        }
    }
}
