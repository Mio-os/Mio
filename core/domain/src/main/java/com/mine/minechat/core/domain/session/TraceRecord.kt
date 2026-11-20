package com.mine.minechat.core.domain.session

import com.mine.minechat.core.model.session.SessionEvent

enum class TraceActor { User, Assistant, Tool, Compression, Runtime }

data class TraceRecord(
    val line: HistoryLine,
    val actor: TraceActor,
    val prompt: HistoryLine? = null,
    val requestEvents: List<HistoryLine> = emptyList(),
) {
    val key = if (line.event.type.startsWith("request/")) line.event.field("requestId")?.let { "request:$it" } ?: line.key else line.key
}

private data class PromptStep(val run: String?, val reply: String?, val task: String?, val step: String, val legacyTurn: String?)

/** 只用同一执行步骤中已经发生的组装。压缩请求有独立输入，同一步的普通重试共用组装记录。 */
fun traceRecords(lines: List<HistoryLine>, includeRuntime: Boolean = false): List<TraceRecord> {
    val prompts = mutableMapOf<PromptStep, HistoryLine>()
    val requested = mutableSetOf<PromptStep>()
    val requests = lines.filter { it.event.type.startsWith("request/") && it.event.field("requestId") != null }
        .groupBy { it.event.field("requestId")!! }
    var legacyTurn: String? = null
    return buildList {
        for (line in lines) {
            val event = line.event
            val run = event.field("runId")
            val reply = event.field("replyId")
            if (run == null && reply == null) {
                when (event.type) {
                    "turn/start" -> legacyTurn = line.key
                    "turn/end" -> legacyTurn = null
                }
            }
            val step = event.field("step")?.takeIf { run != null || reply != null || legacyTurn != null }?.let {
                PromptStep(run, reply, event.field("flowTaskId"), it, legacyTurn.takeIf { run == null && reply == null })
            }
            when (event.type) {
                "step/start", "step/end" -> {
                    if (step != null) {
                        prompts.remove(step)
                        requested.remove(step)
                    }
                    if (includeRuntime) add(TraceRecord(line, TraceActor.Runtime))
                }
                "prompt/assembled" -> if (step != null) prompts[step] = line
                "request/start", "request/first", "request/end" -> {
                    val phases = requests[event.field("requestId")].orEmpty()
                    if (phases.isNotEmpty() && phases.first().key != line.key) continue
                    val compression = event.field("compressionId") != null
                    if (!compression && step != null) requested.add(step)
                    add(TraceRecord(line, if (compression) TraceActor.Compression else TraceActor.Assistant,
                        prompts[step].takeUnless { compression }, phases.drop(1)))
                }
                "assistant/message" -> add(TraceRecord(line, TraceActor.Assistant, prompts[step].takeIf { step !in requested }))
                else -> {
                    val actor = event.traceActor() ?: if (includeRuntime) TraceActor.Runtime else continue
                    add(TraceRecord(line, actor))
                }
            }
        }
    }
}

private fun SessionEvent.traceActor(): TraceActor? = when {
    type == "message/committed" || type == "message/stored" -> when (field("role")) {
        "User" -> TraceActor.User
        "Assistant" -> TraceActor.Assistant
        else -> null
    }
    type.startsWith("tool/") || type.startsWith("approval/") -> TraceActor.Tool
    type.startsWith("compression/") -> TraceActor.Compression
    type.startsWith("retry/") -> TraceActor.Assistant
    type == "run/end" && field("status") in setOf("failed", "interrupted", "cancelled") -> TraceActor.Assistant
    else -> null
}
