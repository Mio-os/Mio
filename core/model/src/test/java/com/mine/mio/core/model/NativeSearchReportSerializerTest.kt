package com.mine.mio.core.model

import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class NativeSearchReportSerializerTest {

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }

    @Test
    fun `decodes legacy Rust SearchUpdate payload without channel or used fields`() {
        val rustPayload = """
            {
              "type": "web_search",
              "report": {
                "provider": "claude",
                "status": "completed",
                "queries": ["mio timeline", "rust"],
                "sources": [{"title": "Rust Docs", "url": "https://doc.rust-lang.org"}]
              }
            }
        """.trimIndent()

        val part = json.decodeFromString(ChatMessagePart.serializer(), rustPayload)
        val ws = part as ChatMessagePart.WebSearch
        assertEquals(NativeWebSearch.CLAUDE, ws.report.channel)
        assertTrue(ws.report.used)
        assertFalse(ws.report.running)
        assertEquals(listOf("mio timeline", "rust"), ws.report.queries)
        assertEquals(1, ws.report.citations.size)
        assertEquals("https://doc.rust-lang.org", ws.report.citations[0].url)
        assertEquals("Rust Docs", ws.report.citations[0].title)
    }

    @Test
    fun `decodes searching status as running and roundtrips canonical JVM report`() {
        val searchingPayload = """
            {"provider":"gemini","status":"searching","queries":["weather"],"sources":[]}
        """.trimIndent()
        val live = json.decodeFromString(NativeSearchReport.serializer(), searchingPayload)
        assertEquals(NativeWebSearch.GEMINI, live.channel)
        assertTrue(live.running)
        assertTrue(live.used)

        val canonical = NativeSearchReport(
            channel = NativeWebSearch.OPENAI,
            used = true,
            citations = listOf(WebCitation("https://openai.com", "OpenAI", quote = "excerpt")),
            running = false,
            queries = listOf("openai responses"),
        )
        val encoded = json.encodeToString(NativeSearchReport.serializer(), canonical)
        val decoded = json.decodeFromString(NativeSearchReport.serializer(), encoded)
        assertEquals(canonical, decoded)
    }
}
