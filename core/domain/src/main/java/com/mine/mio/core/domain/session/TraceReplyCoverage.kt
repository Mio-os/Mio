package com.mine.mio.core.domain.session

import com.mine.mio.core.model.session.SessionEvent

/** 哪些已保存的回复已由助手步骤呈现。一次运行在插话后可以包含多条独立回复。 */
internal fun coveredTraceReplies(lines: List<HistoryLine>): Set<String> {
    val covered = mutableSetOf<String>()
    val unlinkedRuns = mutableSetOf<Pair<String, String?>>()
    for (line in lines) {
        val event = line.event
        if (event.type == "assistant/message") {
            val id = event.field("replyId") ?: event.field("messageId")
            val run = event.outputScope()
            when {
                id != null -> covered.add(id)
                run != null -> unlinkedRuns.add(run)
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
    return covered
}

private fun SessionEvent.outputScope() = field("runId")?.let { it to field("flowTaskId") }
