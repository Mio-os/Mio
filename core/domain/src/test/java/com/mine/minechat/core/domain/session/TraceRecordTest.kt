package com.mine.minechat.core.domain.session

import com.mine.minechat.core.model.session.SessionEvent
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class TraceRecordTest {
    private var seq = 0L
    private fun line(type: String, run: String? = "r", step: Int = 1, task: String? = null,
        request: String? = null, compression: String? = null, role: String? = null,
        reply: String? = null, message: String? = null): HistoryLine {
        val event = SessionEvent(++seq, seq * 100, "s", type, buildJsonObject {
            put("runId", run); put("step", step); put("flowTaskId", task)
            put("requestId", request); put("compressionId", compression); put("role", role)
            put("replyId", reply); put("messageId", message)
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

    @Test fun stepsReplaceOnlyTheirOwnStoredReplyAcrossAllTraceViews() {
        val user = line("message/committed", role = "User", message = "user")
        val first = line("assistant/message", reply = "a")
        val tool = line("tool/result", reply = "a")
        val second = line("assistant/message", step = 2, reply = "a")
        val stored = line("message/committed", role = "Assistant", message = "a", step = 3)
        val other = line("message/committed", role = "Assistant", message = "b", step = 3)
        val end = line("run/end", message = "a")
        val page = HistoryPage(listOf(user, first, tool, second, stored, other, end),
            SessionMetrics(emptyList()), emptyList(), emptyList())
        assertEquals(listOf(user, first, tool, second, other), page.trace.map { it.line })
        assertEquals(listOf(user, first, tool, second, other, end), page.focusedTrace("r", null).map { it.line })
        assertEquals(listOf(other), page.focusedTrace("r", "3").map { it.line })
    }

    @Test fun tailWaitsForOlderPagesBeforeUsingStoredReply() {
        val stored = line("message/committed", role = "Assistant", message = "answer")
        val repeatedCommit = line("message/committed", role = "Assistant", message = "answer")
        val tail = HistoryPage(listOf(stored, repeatedCommit), SessionMetrics(emptyList()), emptyList(), emptyList(), complete = false)
        assertTrue(tail.trace.isEmpty())
        assertEquals(listOf(stored), tail.copy(complete = true).trace.map { it.line })
        val step = line("assistant/message", reply = "answer")
        assertEquals(listOf(step), tail.copy(rows = listOf(stored, step), complete = true).trace.map { it.line })
    }

    private fun saved(id: String, start: Long, end: Long) =
        HistoryMessage(id, "Assistant", start, end, "正文", null, null, null, null, null, null, null)

    @Test fun storedVersionUsesKernelResultAndKeepsVersionsWithoutSteps() {
        val output = line("assistant/message").event
        val requestOnly = line("request/start", run = "old").event
        val page = projectHistory("s", listOf(output, requestOnly).map { IndexedSessionEvent(it, 1, 0, 1) },
            listOf(saved("new", 1, 500), saved("old-reply", 1, 500), saved("copy", 1, 500)),
            listOf(HistoryRun("r", 1, "completed", "USER", "new"), HistoryRun("old", 1, "completed", "USER", "old-reply")), null)
        assertEquals(listOf("old-reply", "copy"), page.trace.mapNotNull { it.line.message?.id })
        assertEquals(listOf("old-reply"), page.focusedTrace("old", null).mapNotNull { it.line.message?.id })
    }

    @Test fun legacyStepOnlyCoversAnUnambiguousGenerationInterval() {
        val first = line("assistant/message", run = null).event
        val overlap = line("assistant/message", run = null).event
        val page = projectHistory("s", listOf(first, overlap).map { IndexedSessionEvent(it, 1, 0, 1) },
            listOf(saved("covered", 50, 100), saved("a", 150, 210), saved("b", 160, 220), saved("old", 300, 400)),
            emptyList(), null)
        assertEquals(listOf("a", "b", "old"), page.trace.mapNotNull { it.line.message?.id })
        assertEquals(listOf(first, overlap), page.trace.filter { it.line.event.type == "assistant/message" }.map { it.line.event })
    }

    @Test fun legacyStepCanFinishWritingAfterItsReplyWasSaved() {
        val start = line("step/start", run = null).event
        val output = line("assistant/message", run = null).event
        val page = projectHistory("s", listOf(start, output).map { IndexedSessionEvent(it, 1, 0, 1) },
            listOf(saved("reply", 50, 150), saved("old", 250, 350)), emptyList(), null)
        assertEquals(listOf("old"), page.trace.mapNotNull { it.line.message?.id })
        assertEquals(listOf(output), page.trace.filter { it.line.event.type == "assistant/message" }.map { it.line.event })
    }
}
