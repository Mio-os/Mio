package com.mine.mio.core.plugin

import com.mine.mio.core.domain.lifecycle.TurnErrorContext
import com.mine.mio.core.domain.prompt.pipeline.PromptContributionContext
import com.mine.mio.core.domain.prompt.pipeline.PromptSection
import com.mine.mio.core.domain.prompt.pipeline.PromptSlot
import com.mine.mio.core.domain.tool.PermissionHookDecision
import com.mine.mio.core.domain.tool.PermissionRequestContext
import com.mine.mio.core.domain.tool.PostStepDecision
import com.mine.mio.core.domain.tool.RequestDecision
import com.mine.mio.core.model.PromptMessage
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

// P2-1D 新增插件钩子编解码（step.after / turn.error / permission.request / request.before 改参 / prompt.contribute / 消息无损改写）。
internal object PluginHookExtraCoders {
    private val json = Json { ignoreUnknownKeys = true }
    const val MAX_HOOK_MESSAGES = 64
    const val MAX_HOOK_MESSAGE_CHARS = 4_000

    fun encodeTurnError(ctx: TurnErrorContext): String = buildJsonObject {
        put("sessionId", ctx.turn.sessionId)
        ctx.turn.runId?.let { put("runId", it) }
        put("assistantId", ctx.turn.assistant.id)
        put("error", ctx.error.message ?: ctx.error.javaClass.simpleName)
        put("aborted", ctx.aborted)
    }.toString()

    fun decodePostStep(raw: String?, originalMessages: List<PromptMessage> = emptyList()): PostStepDecision {
        val obj = parseObject(raw) ?: return PostStepDecision.Keep
        val rewritten = decodeMessages(obj["rewriteMessages"] as? JsonArray, originalMessages) ?: return PostStepDecision.Keep
        return PostStepDecision.Rewrite(rewritten)
    }

    fun encodePromptContribute(ctx: PromptContributionContext): String = buildJsonObject {
        ctx.sessionId?.let { put("sessionId", it) }
        put("assistantId", ctx.assistant.id)
        put("assistantName", ctx.assistant.name)
        put("modelWireId", ctx.modelWireId)
        put("userInputText", ctx.userInputText)
        put("usingPreset", ctx.usingPreset)
        put("toolNames", buildJsonArray { ctx.toolNames.sorted().forEach { add(JsonPrimitive(it)) } })
    }.toString()

    fun decodePromptContribute(raw: String?, hookId: String): List<PromptSection> {
        val obj = parseObject(raw) ?: return emptyList()
        val arr = obj["sections"] as? JsonArray
        if (arr != null) {
            return arr.mapIndexedNotNull { idx, elem ->
                val item = elem as? JsonObject ?: return@mapIndexedNotNull null
                val content = item.str("content")?.takeIf { it.isNotBlank() } ?: return@mapIndexedNotNull null
                val key = item.str("key")?.takeIf { it.isNotBlank() } ?: "$hookId#$idx"
                val slot = when (item.str("slot")?.lowercase()) {
                    "dynamic_tail", "tail" -> PromptSlot.DYNAMIC_TAIL
                    else -> PromptSlot.STATIC_PREFIX
                }
                val role = item.str("role")?.takeIf { it in setOf("system", "user", "developer") } ?: "system"
                PromptSection(key = key, content = content, slot = slot, role = role)
            }
        }
        val single = obj.str("content")?.takeIf { it.isNotBlank() } ?: return emptyList()
        val slot = when (obj.str("slot")?.lowercase()) {
            "dynamic_tail", "tail" -> PromptSlot.DYNAMIC_TAIL
            else -> PromptSlot.STATIC_PREFIX
        }
        val role = obj.str("role")?.takeIf { it in setOf("system", "user", "developer") } ?: "system"
        return listOf(PromptSection(key = obj.str("key")?.takeIf { it.isNotBlank() } ?: hookId, content = single, slot = slot, role = role))
    }

    fun encodeMessagesWindow(messages: List<PromptMessage>): JsonArray {
        val startOffset = (messages.size - MAX_HOOK_MESSAGES).coerceAtLeast(0)
        return buildJsonArray {
            for (idx in startOffset until messages.size) {
                val msg = messages[idx]
                add(buildJsonObject {
                    put("index", idx)
                    put("role", msg.role)
                    put("text", msg.texts.joinToString("\n").take(MAX_HOOK_MESSAGE_CHARS))
                    if (msg.toolCalls.isNotEmpty()) put("hasToolCalls", true)
                    if (msg.images.isNotEmpty()) put("hasImages", true)
                    if (msg.videos.isNotEmpty()) put("hasVideos", true)
                    if (msg.nativeBlocks.isNotEmpty()) put("hasNativeBlocks", true)
                    msg.toolCallId?.let { put("toolCallId", it) }
                    msg.toolName?.let { put("toolName", it) }
                })
            }
        }
    }

    fun decodeRequestModify(obj: JsonObject): RequestDecision {
        val modelId = obj.str("modelId")?.takeIf { it.isNotBlank() }
        val temperature = obj.str("temperature")?.toFloatOrNull()
        val maxTokens = obj.str("maxTokens")?.toIntOrNull()?.takeIf { it > 0 }
        val extraBodyPatch = obj["extraBodyPatch"] as? JsonObject
        val extraHeaders = (obj["extraHeaders"] as? JsonObject)?.entries
            ?.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.contentOrNull?.let { k to it } }
            ?.toMap()
            .orEmpty()
        return if (modelId == null && temperature == null && maxTokens == null && extraBodyPatch == null && extraHeaders.isEmpty()) {
            RequestDecision.Allow
        } else {
            RequestDecision.Modify(
                modelId = modelId,
                temperature = temperature,
                maxTokens = maxTokens,
                extraBodyPatch = extraBodyPatch,
                extraHeaders = extraHeaders,
            )
        }
    }

    fun encodePermissionRequest(ctx: PermissionRequestContext): String = buildJsonObject {
        put("sessionId", ctx.call.sessionId)
        ctx.call.callId?.let { put("callId", it) }
        put("name", ctx.call.name)
        put("arguments", ctx.call.arguments)
        put("source", ctx.call.tool.definition.source.name)
        put("access", ctx.call.tool.definition.access.name)
        put("approval", ctx.call.tool.definition.approval.name)
        put("mode", ctx.mode.name)
        ctx.riskWarning?.let { put("riskWarning", it) }
    }.toString()

    fun decodePermissionRequest(raw: String?): PermissionHookDecision {
        val obj = parseObject(raw) ?: return PermissionHookDecision.Pass
        return when (obj.str("action")?.lowercase()) {
            "deny" -> PermissionHookDecision.Deny(obj.str("reason") ?: "插件审批钩子拒绝执行该操作")
            "allow" -> PermissionHookDecision.Allow
            else -> PermissionHookDecision.Pass
        }
    }

    // 无损消息改写解码：当条目携带原始 index 时保留其 images/videos/toolCalls/nativeBlocks/blockOrder/reasoning/toolCallId/toolName，
    // 仅覆写 JS 修改过的 role 与 text；若消息超过窗口上限且未显式覆盖窗口前条目，则保留窗口前缀不截断。
    fun decodeMessages(
        array: JsonArray?,
        originalMessages: List<PromptMessage> = emptyList(),
    ): List<PromptMessage>? {
        if (array == null) return null
        val allowedRoles = setOf("user", "system", "assistant", "developer", "tool")
        val windowStart = (originalMessages.size - MAX_HOOK_MESSAGES).coerceAtLeast(0)
        var referencedIndex = false
        val decoded = array.mapNotNull { elem ->
            val item = elem as? JsonObject ?: return@mapNotNull null
            val text = item.str("text") ?: return@mapNotNull null
            val idx = (item["index"] as? JsonPrimitive)?.intOrNull
            val base = idx?.takeIf { it in originalMessages.indices }?.let {
                referencedIndex = true
                originalMessages[it]
            }
            val role = item.str("role")?.takeIf { it in allowedRoles } ?: base?.role ?: "user"
            if (base != null) {
                val baseText = base.texts.joinToString("\n").take(MAX_HOOK_MESSAGE_CHARS)
                // 未改动的被截断长文本保持原样，避免回写截断。
                val texts = if (text == baseText) base.texts else listOf(text)
                base.copy(role = role, texts = texts)
            } else {
                PromptMessage(role = role, texts = listOf(text))
            }
        }
        if (decoded.isEmpty()) return null
        return if (referencedIndex && windowStart > 0) {
            originalMessages.subList(0, windowStart) + decoded
        } else {
            decoded
        }
    }

    private fun parseObject(raw: String?): JsonObject? =
        raw?.trim()?.takeIf { it.isNotEmpty() }?.let { runCatching { json.parseToJsonElement(it) as? JsonObject }.getOrNull() }

    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
}
