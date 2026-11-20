package com.mine.minechat.core.session

import com.mine.minechat.core.model.session.SessionEventDraft
import java.io.File
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onEach
import kotlinx.serialization.json.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class SessionLogIndexTest {
    @TempDir lateinit var root: File
    @Test fun rotationCatchUpAndReopen() = runBlocking {
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val log = JsonlSessionLog(root, scope, maxBytes = 500)
        val source = FileSessionLogSource(root)
        fun append(i: Int) = log.append(SessionEventDraft("a", "assistant/message",
            buildJsonObject { put("text", "正文".repeat(90)); put("step",i) }, 1000L + i))
        repeat(60, ::append)
        val seen = mutableListOf<Long>()
        withTimeout(8000) {
            source.observe("a").onEach { batch ->
                seen += batch.map { it.event.seq }
                for (entry in batch) {
                    assertFalse(entry.event.payload.containsKey("text"))
                    assertEquals("正文".repeat(50), entry.event.payload["preview"]!!.jsonPrimitive.content)
                    assertEquals("正文".repeat(90),source.detail("a",entry)!!.payload["text"]!!.jsonPrimitive.content)
                }
                if (seen.size == 60) { repeat(15) { append(60 + it) } }
            }.first { seen.size == 75 }
        }
        log.close()
        val reopened = source.observe("a").first()
        assertEquals((0L..74L).toList(),seen)
        assertEquals(seen,reopened.map { it.event.seq }); assertEquals(1074L,reopened.last().event.ts)
        val tail = source.pageBefore("a", null, 11)
        val older = source.pageBefore("a", tail.first(), 11)
        assertEquals((53L..74L).toList(), (older + tail).map { it.event.seq })
        assertTrue(source.observe("another").first().isEmpty())
    }

    @Test fun resumesAfterLargeLastRecord() {
        val scope = CoroutineScope(Dispatchers.Unconfined)
        JsonlSessionLog(root,scope).also { log ->
            log.append(SessionEventDraft("a","large", buildJsonObject { put("text","x".repeat(100_000)) })); log.close()
        }
        JsonlSessionLog(root,scope).also { log -> log.append(SessionEventDraft("a","next")); log.close() }
        assertEquals(listOf(0L,1L),FileSessionLogSource(root).read("a").map { it.seq })
    }
}
