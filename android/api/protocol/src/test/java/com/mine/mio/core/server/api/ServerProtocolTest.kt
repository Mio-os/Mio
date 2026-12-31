package com.mine.mio.core.server.api

import com.mine.mio.core.model.ChatMessagePart
import kotlin.test.Test
import kotlin.test.assertEquals

class ServerProtocolTest {

    @Test
    fun `server event envelope roundtrips polymorphic events`() {
        val envelope = ServerEventEnvelope(
            seq = 42L,
            timestampMs = 1_700_000_000_000L,
            event = ServerEvent.DisplayParts(
                sessionId = "s1",
                replyId = "m1",
                parts = listOf(ChatMessagePart.Text("hello")),
            ),
        )
        val encoded = ServerProtocol.json.encodeToString(envelope)
        val decoded = ServerProtocol.json.decodeFromString<ServerEventEnvelope>(encoded)
        assertEquals(envelope, decoded)
    }

    @Test
    fun `node profile normalizes trailing slash`() {
        val profile = ServerNodeProfile(id = "n1", name = "PC", baseUrl = "  http://192.168.1.5:8765/  ")
        assertEquals("http://192.168.1.5:8765", profile.normalizedBaseUrl())
    }
}
