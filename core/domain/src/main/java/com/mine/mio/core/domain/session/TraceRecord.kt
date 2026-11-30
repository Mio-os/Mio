package com.mine.mio.core.domain.session

import com.mine.mio.core.model.session.SessionEvent

enum class TraceActor { User, Assistant, Tool, Compression, Runtime }

data class TraceRecord(
    val line: HistoryLine,
    val actor: TraceActor,
    val prompt: HistoryLine? = null,
    val requestEvents: List<HistoryLine> = emptyList(),
    val toolEvents: List<HistoryLine> = emptyList(),
) {
    val key = when {
        line.event.type.startsWith("request/") -> line.event.field("requestId")?.let { "request:$it" } ?: line.key
        line.event.isToolLifecycle() -> line.event.field("callId")?.let { "tool:$it" } ?: line.key
        else -> line.key
    }
    val allEvents: List<HistoryLine>
        get() = listOfNotNull(line, prompt) + requestEvents + toolEvents
}

private data class PromptStep(val run: String?, val reply: String?, val task: String?, val step: String)

/** 只用同一执行步骤中已经发生的组装。压缩请求有独立输入，同一步的普通重试共用组装记录。 */
internal fun traceRecords(lines: List<HistoryLine>, includeRuntime: Boolean = false, complete: Boolean = true): List<TraceRecord> {
    val covered = if (complete) coveredTraceReplies(lines) else emptySet()
    val storedReplies = mutableSetOf<String>()
    val prompts = mutableMapOf<PromptStep, HistoryLine>()
    val requested = mutableSetOf<PromptStep>()
    val requests = lines.filter { it.event.type.startsWith("request/") && it.event.field("requestId") != null }
        .groupBy { it.event.field("requestId")!! }
    val toolCalls = lines.filter { it.event.isToolLifecycle() && it.event.field("callId") != null }
        .groupBy { it.event.field("callId")!! }
    return buildList {
        for (line in lines) {
            val event = line.event
            if (event.isStoredMessage() && event.field("role") == "Assistant") {
                val id = event.field("messageId")
                if (!complete || (id != null && (id in covered || !storedReplies.add(id)))) continue
            }
            val run = event.field("runId")
            val reply = event.field("replyId")
            val step = event.field("step")?.takeIf { run != null || reply != null }?.let {
                PromptStep(run, reply, event.field("flowTaskId"), it)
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
                "tool/call", "tool/dispatch/start", "tool/dispatch/end", "tool/result", "tool/image-result" -> {
                    val phases = event.field("callId")?.let(toolCalls::get).orEmpty()
                    if (phases.isNotEmpty() && phases.first().key != line.key) continue
                    add(TraceRecord(line, TraceActor.Tool, toolEvents = phases.drop(1)))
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

internal fun SessionEvent.isStoredMessage() = type == "message/committed" || type == "message/stored"
internal fun SessionEvent.isToolLifecycle() =
    type == "tool/call" || type == "tool/dispatch/start" || type == "tool/dispatch/end" ||
        type == "tool/result" || type == "tool/image-result"

private fun SessionEvent.traceActor(): TraceActor? = when {
    isStoredMessage() -> when (field("role")) {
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
