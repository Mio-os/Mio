package com.mine.mio.core.model

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class NativeStateModelTest {

    @OptIn(ExperimentalSerializationApi::class)
    private val wireJson = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
        classDiscriminator = "type"
    }

    @Test
    fun `canonicalProviderOrigin normalizes whitespace trailing slashes and case`() {
        assertEquals(
            "6:prov-1@https://api.anthropic.com/v1",
            canonicalProviderOrigin("  prov-1 ", "  HTTPS://API.Anthropic.COM/v1///  "),
        )
        assertEquals(
            "0:@https://generativelanguage.googleapis.com/v1",
            canonicalProviderOrigin("", "https://generativelanguage.googleapis.com/v1/"),
        )
    }

    @Test
    fun `canonicalProviderOrigin is collision-proof when providerId contains delimiters`() {
        val left = canonicalProviderOrigin("a@b", "https://c")
        val right = canonicalProviderOrigin("a", "https://b@c")
        assertNotEquals(left, right)
        assertEquals("3:a@b@https://c", left)
        assertEquals("1:a@https://b@c", right)

        val pipeLeft = canonicalProviderOrigin("p|1:x", "https://api.example.com/")
        val pipeRight = canonicalProviderOrigin("p", "1:x@https://api.example.com")
        assertNotEquals(pipeLeft, pipeRight)
    }

    @Test
    fun `NativeState and Tool thoughtSignature roundtrip polymorphically with expected defaults`() {
        val toolWithSig: ChatMessagePart = ChatMessagePart.Tool(
            name = "search",
            content = "ok",
            arguments = """{"q":"mio"}""",
            toolCallId = "call_1",
            thoughtSignature = "gem_thought_sig_abc+/==",
        )
        val encodedTool = wireJson.encodeToString(ChatMessagePart.serializer(), toolWithSig)
        assertEquals(toolWithSig, wireJson.decodeFromString(ChatMessagePart.serializer(), encodedTool))

        val toolWithoutSig: ChatMessagePart = ChatMessagePart.Tool(name = "ping")
        val encodedNoSig = wireJson.encodeToString(ChatMessagePart.serializer(), toolWithoutSig)
        assertFalse(encodedNoSig.contains("thoughtSignature"))
        assertNull((wireJson.decodeFromString(ChatMessagePart.serializer(), encodedNoSig) as ChatMessagePart.Tool).thoughtSignature)

        val nativePart: ChatMessagePart = ChatMessagePart.NativeState(
            protocol = "claude",
            originProviderId = canonicalProviderOrigin("p|1", "https://api.anthropic.com/v1"),
            originModelId = "claude-sonnet-4-6",
            payload = buildJsonObject {
                put("type", "redacted_thinking")
                put("data", "opaque|\"line1\nline2\"")
            },
            blockOrder = listOf("native", "text"),
        )
        val encodedNative = wireJson.encodeToString(ChatMessagePart.serializer(), nativePart)
        assertEquals("native_state", wireJson.parseToJsonElement(encodedNative).jsonObject["type"]?.jsonPrimitive?.content)
        assertEquals(nativePart, wireJson.decodeFromString(ChatMessagePart.serializer(), encodedNative))

        val minimalNative = wireJson.decodeFromString(
            ChatMessagePart.serializer(),
            """{"type":"native_state","protocol":"openai_responses","payload":{"id":"resp_1"}}""",
        ) as ChatMessagePart.NativeState
        assertEquals("", minimalNative.originProviderId)
        assertEquals("", minimalNative.originModelId)
        assertNull(minimalNative.blockOrder)
    }
}
