package com.mine.minechat.core.network.chat

import com.mine.minechat.core.domain.session.SessionTrace
import com.mine.minechat.core.model.ChatStreamEvent
import kotlinx.serialization.json.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class RequestTimingTest {
    @Test fun ignoresPlaceholdersAndTimesOnlyActualOutput() {
        var clock = 0L
        val events = mutableListOf<Pair<String, JsonObject>>()
        val trace = SessionTrace("s",{ type, payload -> events += type to payload }, { buildJsonObject {} }, { clock * 1_000_000 })
        val timing = RequestTiming(trace)
        timing.accept(ChatStreamEvent.ToolCallStart("get"))
        timing.accept(ChatStreamEvent.TextDelta(""))
        clock = 120; timing.accept(ChatStreamEvent.ThinkingDelta("思"))
        clock = 220; timing.accept(ChatStreamEvent.TextDelta("答"))
        clock = 500; timing.accept(ChatStreamEvent.Done()); timing.finish(false)
        assertEquals(listOf("request/first","request/end"), events.map { it.first })
        val end = events.last().second
        assertEquals(120, end["firstMs"]!!.jsonPrimitive.int); assertEquals(220,end["lastMs"]!!.jsonPrimitive.int)
        assertEquals(100,end["decodeMs"]!!.jsonPrimitive.int); assertEquals(500,end["durationMs"]!!.jsonPrimitive.int)
        assertNull(end["input"]?.jsonPrimitive?.contentOrNull)
    }
    @Test fun observedHttpFailureSurvivesDownstreamCancellation() {
        val statuses = mutableListOf<String>()
        val trace = SessionTrace("s", { _, fields -> statuses += fields.getValue("status").jsonPrimitive.content }, { buildJsonObject {} })
        RequestTiming(trace).apply { accept(ChatStreamEvent.Failed("限流", 429)); finish(cancelled = true) }
        RequestTiming(trace).finish(cancelled = true)
        assertEquals(listOf("failed", "cancelled"), statuses)
    }
    @Test fun claudeSeparatesCacheWritesAcrossFramesAndPreservesReportedZero() {
        val start = ClaudeStreamFormat.parseUsage("""{"type":"message_start","message":{"usage":{"input_tokens":70,"cache_read_input_tokens":20,"cache_creation_input_tokens":10}}}""")!!
        val end = ClaudeStreamFormat.parseUsage("""{"type":"message_delta","usage":{"output_tokens":0}}""")!!
        val usage = start.reported!!.merge(end.reported!!).usage()
        assertEquals(100,usage.promptTokens); assertEquals(20,usage.cachedTokens)
        assertEquals(10,usage.reported!!.write); assertEquals(0,usage.reported!!.output)
        assertNull(end.reported!!.input)
    }
}
