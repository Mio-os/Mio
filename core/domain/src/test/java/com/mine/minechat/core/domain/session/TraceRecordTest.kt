package com.mine.minechat.core.domain.session

import com.mine.minechat.core.model.session.SessionEvent
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class TraceRecordTest {
    private var seq = 0L
    private fun line(type: String, run: String? = "r", step: Int = 1, task: String? = null,
        request: String? = null, compression: String? = null, role: String? = null): HistoryLine {
        val event = SessionEvent(++seq, seq * 100, "s", type, buildJsonObject {
            put("runId", run); put("step", step); put("flowTaskId", task)
            put("requestId", request); put("compressionId", compression); put("role", role)
        })
        return HistoryLine("event:$seq", event)
    }

    @Test fun associatesActualAttemptsWithoutMixingParallelStepsOrCompression() {
        val a = line("prompt/assembled", task = "A")
        val b = line("prompt/assembled", task = "B")
        val rows = traceRecords(listOf(a, b,
            line("request/start", task = "A", request = "1"),
            line("request/start", task = "B", request = "2"),
            line("request/first", task = "B", request = "2"),
            line("request/end", task = "A", request = "1"),
            line("request/start", task = "A", request = "3", compression = "c"),
            line("request/start", task = "A", request = "4"),
            line("request/start", run = "other", task = "A", request = "5"),
            line("request/start", step = 2, task = "A", request = "6"),
            line("assistant/message", task = "A")))
        assertEquals(listOf(a, b, null, a, null, null, null), rows.map { it.prompt })
        assertEquals(listOf("request/end"), rows[0].requestEvents.map { it.event.type })
        assertEquals(listOf("request/first"), rows[1].requestEvents.map { it.event.type })
        assertEquals(TraceActor.Compression, rows[2].actor)
    }

    @Test fun legacyResponsesOnlyUseTheirOwnTurnAndStep() {
        val prompt = line("prompt/assembled", run = null)
        val rows = traceRecords(listOf(line("turn/start", run = null), prompt,
            line("assistant/message", run = null), line("turn/end", run = null),
            line("turn/start", run = null), line("assistant/message", run = null)))
        assertEquals(listOf(prompt, null), rows.map { it.prompt })
        assertTrue(traceRecords(listOf(prompt)).isEmpty())
    }

    @Test fun preservesActorOrderAndReadsPartialRequestWithTheSameKey() {
        val start = line("request/start", request = "1")
        val end = line("request/end", request = "1")
        val rows = traceRecords(listOf(line("session/created"), line("message/stored", role = "User"),
            line("step/start"), start, end, line("tool/call"), line("compression/start"),
            line("message/committed", role = "Assistant")))
        assertEquals(listOf(TraceActor.User, TraceActor.Assistant, TraceActor.Tool, TraceActor.Compression, TraceActor.Assistant),
            rows.map { it.actor })
        assertEquals(rows[1].key, traceRecords(listOf(end)).single().key)
    }

    @Test fun focusedRunKeepsLifecycleEventsAndNestsThePrompt() {
        val prompt = line("prompt/assembled")
        val records = traceRecords(listOf(line("step/start"), prompt, line("request/start", request = "q"),
            line("node/output"), line("step/end")), includeRuntime = true)
        assertEquals(listOf("step/start", "request/start", "node/output", "step/end"), records.map { it.line.event.type })
        assertEquals(prompt, records[1].prompt)
    }
}
