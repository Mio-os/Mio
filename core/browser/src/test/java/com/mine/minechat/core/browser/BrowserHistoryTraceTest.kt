package com.mine.minechat.core.browser

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class BrowserHistoryTraceTest {
    private val arguments = buildJsonObject { put("action", "back") }
    private val call = BrowserTraceCall("session", "call-17", "browser_act", arguments)
    private val entries = listOf("iana", "form", "example", "iana").map { BrowserHistoryEntry(it, it) }
    private val before = BrowserHistorySample(100, 3, entries, true, false, "iana")
    private val after = before.copy(timestampMs = 200, index = 1, webViewUrl = "form")

    @Test
    fun `replaying the original back automatically captures history and other actions remain opt in`() {
        assertEquals(true, traceBrowserHistory("back", null))
        assertEquals(false, traceBrowserHistory("back", false))
        assertEquals(false, traceBrowserHistory("click", null))
        assertEquals(true, traceBrowserHistory("click", true))
        assertEquals(true, traceBrowserHistory(null, true))
        assertEquals(false, traceBrowserHistory("fill", true))
    }

    @Test
    fun `report correlates raw call and native indices even when URLs repeat`() {
        val trace = call.report(before, after, sameView = true, status = "navigation_observed")
        assertEquals(arguments, trace["arguments"])
        assertEquals("call-17", trace.string("call_id"))
        assertEquals("3", trace.getValue("before").jsonObject.string("index"))
        assertEquals("form", trace.getValue("after").jsonObject.string("webview_url"))
        assertEquals("-2", trace.string("index_delta"))
        assertEquals(listOf("2"), trace.getValue("skipped_indices").jsonArray.map { it.toString() })
    }

    @Test
    fun `a declined back retains evidence of previous entries without claiming a traversal`() {
        val declined = before.copy(canGoBack = false)
        val trace = call.report(declined, declined, sameView = true, status = "no_history")
        assertEquals(false, trace.getValue("before").jsonObject.boolean("can_go_back"))
        assertEquals(4, trace.getValue("before").jsonObject.getValue("entries").jsonArray.size)
        assertEquals("0", trace.string("index_delta"))
        assertNull(trace["skipped_indices"])
    }

    @Test
    fun `changed history or lost view does not claim an index was skipped`() {
        val changed = after.copy(entries = after.entries.dropLast(1))
        assertNull(call.report(before, changed, true, "navigation_observed")["index_delta"])
        assertNull(call.report(before, after, false, "navigation_observed")["skipped_indices"])
        assertEquals(JsonNull, call.report(before, null, false, "renderer_gone")["after"])
    }
}
