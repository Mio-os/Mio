package com.mine.minechat.core.browser

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class BrowserFrameRelayTest {
    private val messages = mutableListOf<Pair<Any, JsonObject>>()
    private val frames = BrowserFrameRelay<Any>(actionPending = { it == 42 }) { proxy, raw ->
        messages += proxy to Json.parseToJsonElement(raw).jsonObject
    }
    private val origin = "https://supplier.test"
    private fun handle(event: String, source: String, proxy: Any, message: JsonObject) =
        frames.handle(event, source, proxy, message, origin)

    private val root = Any()
    private val child = Any()
    private val empty = JsonObject(emptyMap())
    private val body = buildJsonObject {
        put("op", "snapshot")
        put("origin", "https://untrusted.test")
    }
    private val message = buildJsonObject {
        put("to", "root")
        put("from", "untrusted-field")
        put("body", body)
    }

    @Test
    fun `registered frames receive only the body and the authenticated sender`() {
        handle("frameOnline", "root", root, empty)
        handle("frameOnline", "child", child, empty)
        handle("frameRelay", "child", child, message)
        val (recipient, delivered) = messages.single()
        assertEquals(root, recipient)
        assertEquals("frameRelay", delivered.string("op"))
        assertEquals("child", delivered.string("from"))
        assertEquals(origin, delivered.getValue("body").jsonObject.string("origin"))
        assertFalse(handle("snapshot", "child", child, message))
    }

    @Test
    fun `only the owner can relay from or unregister an active channel`() {
        val other = Any()
        handle("frameOnline", "root", root, empty)
        handle("frameOnline", "child", child, empty)
        handle("frameOnline", "child", other, empty)
        handle("frameRelay", "child", other, message)
        handle("frameOffline", "child", other, empty)
        assertTrue(messages.isEmpty())
        handle("frameRelay", "child", child, message)
        handle("frameOffline", "child", child, empty)
        handle("frameRelay", "child", child, message)
        assertEquals(1, messages.size)
    }

    @Test
    fun `reset discards destinations and senders across top level navigation`() {
        handle("frameOnline", "root", root, empty)
        handle("frameOnline", "child", child, empty)
        frames.clear()
        handle("frameRelay", "child", child, message)
        handle("frameOnline", "child", child, empty)
        handle("frameRelay", "child", child, message)
        assertTrue(messages.isEmpty())
    }

    @Test
    fun `late frame actions cannot continue after their tool request has ended`() {
        handle("frameOnline", "root", root, empty)
        handle("frameOnline", "child", child, empty)
        for (id in listOf(null, 41, 42)) {
            val request = buildJsonObject {
                put("to", "child")
                put("body", buildJsonObject {
                    put("op", "request")
                    put("command", buildJsonObject { put("op", "act") })
                    id?.let { put("requestId", it) }
                })
            }
            handle("frameRelay", "root", root, request)
        }
        assertEquals(listOf(root, root, child), messages.map { it.first })
        for ((_, reply) in messages.take(2)) {
            assertEquals("result_unconfirmed", reply.getValue("body").jsonObject.getValue("result").jsonObject.string("status"))
        }
    }
}
