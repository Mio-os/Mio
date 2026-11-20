package com.mine.minechat.core.domain.session

import com.mine.minechat.core.model.session.SessionEvent
import kotlinx.serialization.json.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class SessionHistoryMetricsTest {
    private fun event(type: String, vararg fields: Pair<String, Long>) = SessionEvent(1, 1000, "s", type, buildJsonObject {
        put("runId", "r"); put("step", 1); fields.forEach { (k,v) -> put(k,v) }
    })
    @Test fun parallelAndRetry() {
        val data = SessionMetrics(listOf(event("step/start", "offsetMs" to 0),
            event("request/start"), event("retry/start"), event("request/start"), event("request/first", "offsetMs" to 850),
            event("tool/dispatch/end", "startOffsetMs" to 1000, "durationMs" to 1000),
            event("tool/dispatch/end", "startOffsetMs" to 0, "durationMs" to 3000)))
        assertEquals(1, data.steps); assertEquals(2, data.attempts); assertEquals(1, data.retries)
        assertEquals(850.0, data.firstMs); assertEquals(4000L, data.toolMs); assertEquals(3000L, data.intervalMs)
        assertNull(data.input); assertNull(data.speed)
    }
    @Test fun weightedUsageExcludesUnknownAndSingleChunk() {
        fun response(input: Long, read: Long?, output: Int, decode: Int) = event("request/end").let {
            it.copy(payload = buildJsonObject { put("input",input); read?.let { n -> put("cacheRead",n) }
                put("output",output); put("decodeMs",decode); put("status","completed") })
        }
        val metrics = SessionMetrics(listOf(response(100,20,10,1000), response(300,0,50,2000), response(200,null,90,0)))
        assertEquals(0.05, metrics.cacheRatio); assertEquals(2,metrics.cacheSamples)
        assertEquals(20.0, metrics.speed); assertNull(metrics.cacheWrite)
    }
    @Test fun clockAdjustmentPreservesPersistedOrder() {
        val trace = listOf(2000L, 1900L).mapIndexed { i, wall ->
            IndexedSessionEvent(event("tool/result").copy(seq = i.toLong(), ts = wall), 1, i * 100L, 100)
        }
        val page = projectHistory("s", trace, emptyList(), emptyList(), 1800)
        assertEquals(listOf("session","event:0","event:1"), page.rows.map { it.key })
    }
    @Test fun copiedAndUnlinkedMessagesRemainSeparateFromRunAccounting() {
        val msg = HistoryMessage("copy", "Assistant", 5, 9, "", 100, 12, 1, 4L, null,null,null)
        val index = IndexedSessionEvent(event("run/start"), 1, 0, 12)
        val page = projectHistory("s", listOf(index), listOf(msg), listOf(HistoryRun("r",5,"completed","USER",null)), 1)
        assertEquals(listOf(msg),page.legacy); assertNull(page.stats.input)
        assertEquals(1,page.runs.size); assertEquals(3,page.rows.size)
        val legacy = projectHistory("s", emptyList(), listOf(msg), listOf(HistoryRun("old",5,"completed","USER","copy")), 1)
        assertEquals(msg,legacy.runs.single().legacy); assertTrue(legacy.legacy.isEmpty())
    }
}
