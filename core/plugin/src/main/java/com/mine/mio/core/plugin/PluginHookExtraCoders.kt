package com.mine.mio.core.plugin

import com.mine.mio.core.domain.lifecycle.SubagentEndContext
import com.mine.mio.core.domain.lifecycle.SubagentStartContext
import com.mine.mio.core.domain.lifecycle.SubagentStartDecision
import com.mine.mio.core.domain.lifecycle.TurnErrorContext
import com.mine.mio.core.domain.lifecycle.TurnSettledContext
import com.mine.mio.core.domain.prompt.pipeline.PromptContributionContext
import com.mine.mio.core.domain.prompt.pipeline.PromptSection
import com.mine.mio.core.domain.prompt.pipeline.PromptSlot
import com.mine.mio.core.domain.tool.CompactErrorContext
import com.mine.mio.core.domain.tool.PermissionHookDecision
import com.mine.mio.core.domain.tool.PermissionRequestContext
import com.mine.mio.core.domain.tool.PostStepDecision
import com.mine.mio.core.domain.tool.RequestAfterContext
import com.mine.mio.core.domain.tool.RequestDecision
import com.mine.mio.core.model.ChatMessagePart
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

    fun encodeTurnSettled(ctx: TurnSettledContext): String = buildJsonObject {
        put("sessionId", ctx.sessionId)
        put("lastRunId", ctx.lastRunId)
        put("terminalState", ctx.terminalState)
        ctx.assistantId?.let { put("assistantId", it) }
    }.toString()

    fun encodeRequestAfter(ctx: RequestAfterContext): String = buildJsonObject {
        put("step", ctx.step)
        ctx.modelId?.let { put("modelId", it) }
        put("textLength", ctx.textLength)
        put("toolCallCount", ctx.toolCallCount)
        put("promptTokens", ctx.promptTokens)
        put("completionTokens", ctx.completionTokens)
        put("totalTokens", ctx.totalTokens)
        put("durationMs", ctx.durationMs)
        ctx.sessionId?.let { put("sessionId", it) }
        ctx.assistantId?.let { put("assistantId", it) }
        ctx.runId?.let { put("runId", it) }
    }.toString()

    fun encodeCompactError(ctx: CompactErrorContext): String = buildJsonObject {
        put("step", ctx.step)
        put("messageCount", ctx.messageCount)
        put("error", ctx.error)
        ctx.sessionId?.let { put("sessionId", it) }
        ctx.assistantId?.let { put("assistantId", it) }
        ctx.runId?.let { put("runId", it) }
    }.toString()

    fun encodeSubagentStart(ctx: SubagentStartContext): String = buildJsonObject {
        put("sessionId", ctx.sessionId)
        ctx.parentSessionId?.let { put("parentSessionId", it) }
        ctx.assistantId?.let { put("assistantId", it) }
        put("title", ctx.title)
        put("modelId", ctx.modelId)
        put("source", ctx.source.name)
        put("inputText", ctx.input.filterIsInstance<ChatMessagePart.Text>().joinToString("\n") { it.content })
        ctx.rolePromptOverride?.let { put("rolePromptOverride", it) }
        ctx.maxSteps?.let { put("maxSteps", it) }
        ctx.allowedToolNames?.let { names ->
            put("allowedToolNames", buildJsonArray { names.sorted().forEach { add(JsonPrimitive(it)) } })
        }
    }.toString()

    fun decodeSubagentStart(raw: String?): SubagentStartDecision {
        val obj = parseObject(raw) ?: return SubagentStartDecision.Allow
        if (obj.str("action")?.lowercase() == "block") {
            return SubagentStartDecision.Block(obj.str("reason") ?: "插件钩子阻断子代理启动")
        }
        val overrideInputText = obj.str("overrideInputText")
        val rolePromptOverride = obj.str("rolePromptOverride")
        val maxSteps = (obj["maxSteps"] as? JsonPrimitive)?.intOrNull?.takeIf { it > 0 }
        return if (overrideInputText != null || rolePromptOverride != null || maxSteps != null) {
            SubagentStartDecision.Modify(
                overrideInputText = overrideInputText,
                rolePromptOverride = rolePromptOverride,
                maxSteps = maxSteps,
            )
        } else {
            SubagentStartDecision.Allow
        }
    }

    fun encodeSubagentEnd(ctx: SubagentEndContext): String = buildJsonObject {
        put("sessionId", ctx.sessionId)
        ctx.parentSessionId?.let { put("parentSessionId", it) }
        ctx.assistantId?.let { put("assistantId", it) }
        put("title", ctx.title)
        put("status", ctx.status)
        put("resultText", ctx.resultText)
        ctx.error?.let { put("error", it) }
        put("durationMs", ctx.durationMs)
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
        put("usingPreset", true)
        put("toolNames", buildJsonArray { ctx.toolNames.sorted().forEach { add(JsonPrimitive(it)) } })
    }.toString()

    fun encodePromptTransform(ctx: PromptContributionContext, messages: List<PromptMessage>): String = buildJsonObject {
        ctx.sessionId?.let { put("sessionId", it) }
        put("assistantId", ctx.assistant.id)
        put("assistantName", ctx.assistant.name)
        put("modelWireId", ctx.modelWireId)
        put("userInputText", ctx.userInputText)
        put("messages", encodeMessagesWindow(messages))
    }.toString()

    fun decodePromptTransform(raw: String?, originalMessages: List<PromptMessage>): List<PromptMessage> {
        if (raw.isNullOrBlank()) return originalMessages
        val elem = runCatching { json.parseToJsonElement(raw) }.getOrNull() ?: return originalMessages
        val arr = when (elem) {
            is JsonArray -> elem
            is JsonObject -> (elem["messages"] as? JsonArray) ?: (elem["rewriteMessages"] as? JsonArray)
            else -> null
        } ?: return originalMessages
        return decodeMessages(arr, originalMessages) ?: originalMessages
    }

    fun encodePromptPrefixRevision(
        sessionId: String?,
        assistant: com.mine.mio.core.model.Assistant,
        config: com.mine.mio.core.model.SessionConfig,
        modelWireId: String,
    ): String = buildJsonObject {
        sessionId?.let { put("sessionId", it) }
        put("assistantId", assistant.id)
        put("assistantName", assistant.name)
        put("presetId", config.presetId)
        put("modelWireId", modelWireId)
    }.toString()

    fun decodePromptPrefixRevision(raw: String?): String? {
        if (raw.isNullOrBlank() || raw == "null") return null
        val elem = runCatching { json.parseToJsonElement(raw) }.getOrNull() ?: return raw.trim().ifEmpty { null }
        return when (elem) {
            is JsonPrimitive -> elem.contentOrNull?.takeIf { it.isNotBlank() }
            is JsonObject -> elem.str("revision")?.takeIf { it.isNotBlank() } ?: elem.toString()
            else -> elem.toString()
        }
    }

    fun decodePromptMacros(raw: String?): Map<String, String> {
        val obj = parseObject(raw) ?: return emptyMap()
        val source = (obj["macros"] as? JsonObject) ?: obj
        return buildMap {
            source.forEach { (k, v) ->
                val name = k.trim()
                val value = (v as? JsonPrimitive)?.contentOrNull
                if (name.isNotEmpty() && value != null) put(name, value)
            }
        }
    }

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
