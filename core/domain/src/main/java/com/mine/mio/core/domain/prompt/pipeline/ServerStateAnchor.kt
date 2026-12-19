package com.mine.mio.core.domain.prompt.pipeline

import com.mine.mio.core.domain.chat.ChainWindow
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.PromptMessage
import com.mine.mio.core.model.ProviderType
import com.mine.mio.core.model.ServerStateResume
import com.mine.mio.core.model.ToolDefinition
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.security.MessageDigest

object ServerStateAnchor {
    const val ANCHOR_KIND = "server_state_anchor"
    const val OPENAI_TTL_MS = 29L * 86_400_000L
    const val GEMINI_TTL_MS = 6L * 86_400_000L

    fun ttlMsOf(protocol: ProviderType): Long? = when (protocol) {
        ProviderType.OpenAIResponses -> OPENAI_TTL_MS
        ProviderType.GeminiInteractions -> GEMINI_TTL_MS
        ProviderType.OpenAI, ProviderType.Claude, ProviderType.Google -> null
    }

    fun isAnchorPayload(payload: JsonElement): Boolean =
        (payload as? JsonObject)?.get("kind")?.jsonPrimitive?.contentOrNull == ANCHOR_KIND

    fun buildPayload(remoteId: String, createdAtMs: Long, ancestorHash: String): JsonObject = buildJsonObject {
        put("kind", ANCHOR_KIND)
        put("remoteId", remoteId)
        put("createdAtMs", createdAtMs)
        put("ancestorHash", ancestorHash)
    }

    fun computeAncestorHash(
        messages: List<PromptMessage>,
        tools: List<ToolDefinition> = emptyList(),
        systemHint: String = "",
    ): String {
        val md = MessageDigest.getInstance("SHA-256")
        fun feedStr(s: String) {
            val bytes = s.toByteArray(Charsets.UTF_8)
            feedLong(md, bytes.size.toLong())
            md.update(bytes)
        }
        md.update("mio-ancestor-v1\n".toByteArray(Charsets.UTF_8))
        feedStr(systemHint)
        feedLong(md, tools.size.toLong())
        for (t in tools) {
            feedStr(t.name)
            feedStr(t.description)
            feedStr(canonicalJson(t.inputSchema))
        }
        feedLong(md, messages.size.toLong())
        for (m in messages) {
            feedStr(m.role)
            feedLong(md, m.texts.size.toLong())
            for (txt in m.texts) feedStr(txt)
            feedLong(md, m.toolCalls.size.toLong())
            for (tc in m.toolCalls) {
                feedStr(tc.id)
                feedStr(tc.name)
                feedStr(canonicalJson(tc.arguments))
            }
            val cid = m.toolCallId
            if (cid != null) {
                md.update(byteArrayOf(1))
                feedStr(cid)
            } else {
                md.update(byteArrayOf(0))
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    fun resolveResume(
        chain: List<ChatMessage>,
        targetProtocol: ProviderType,
        targetProviderOrigin: String,
        targetModelId: String,
        nowMs: Long,
        currentAncestorHash: String,
    ): ServerStateResume? {
        val ttlMs = ttlMsOf(targetProtocol) ?: return null
        if (targetProviderOrigin.isBlank() || targetModelId.isBlank() || currentAncestorHash.isBlank()) return null
        val window = ChainWindow.promptWindow(chain)
        for (msg in window.asReversed()) {
            for (part in msg.parts.asReversed()) {
                if (part !is ChatMessagePart.NativeState) continue
                if (!isAnchorPayload(part.payload)) continue
                val protoOk = part.protocol.replace("_", "").equals(targetProtocol.name, ignoreCase = true)
                if (!protoOk || part.originProviderId != targetProviderOrigin || part.originModelId != targetModelId) {
                    return null
                }
                val obj = part.payload.jsonObject
                val remoteId = obj["remoteId"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() } ?: return null
                val createdAtMs = obj["createdAtMs"]?.jsonPrimitive?.longOrNull ?: return null
                val ancestorHash = obj["ancestorHash"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() } ?: return null
                if (createdAtMs <= 0L || nowMs < createdAtMs || (nowMs - createdAtMs) >= ttlMs) return null
                if (ancestorHash != currentAncestorHash) return null
                return ServerStateResume(previousId = remoteId, ancestorHash = ancestorHash)
            }
        }
        return null
    }

    private fun feedLong(md: MessageDigest, value: Long) {
        val buf = ByteArray(8)
        for (i in 0 until 8) buf[i] = ((value ushr (i * 8)) and 0xFF).toByte()
        md.update(buf)
    }

    private fun canonicalJson(el: JsonElement): String = when (el) {
        is JsonObject -> el.entries.sortedBy { it.key }.joinToString(prefix = "{", postfix = "}") { (k, v) ->
            "\"${k.replace("\\", "\\\\").replace("\"", "\\\"")}\":${canonicalJson(v)}"
        }
        is JsonArray -> el.joinToString(prefix = "[", postfix = "]") { canonicalJson(it) }
        else -> el.toString()
    }
}
