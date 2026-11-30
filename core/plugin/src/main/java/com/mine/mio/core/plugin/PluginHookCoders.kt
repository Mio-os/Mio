package com.mine.mio.core.plugin

import com.mine.mio.core.domain.lifecycle.FlowAfterContext
import com.mine.mio.core.domain.lifecycle.FlowAfterResult
import com.mine.mio.core.domain.lifecycle.FlowBeforeContext
import com.mine.mio.core.domain.lifecycle.FlowBeforeResult
import com.mine.mio.core.domain.lifecycle.FlowNodeAfterContext
import com.mine.mio.core.domain.lifecycle.FlowNodeAfterResult
import com.mine.mio.core.domain.lifecycle.FlowNodeBeforeResult
import com.mine.mio.core.domain.lifecycle.FlowNodeContext
import com.mine.mio.core.domain.lifecycle.SessionLifecycleInput
import com.mine.mio.core.domain.lifecycle.TurnAfterContext
import com.mine.mio.core.domain.lifecycle.TurnAfterResult
import com.mine.mio.core.domain.lifecycle.TurnBeforeContext
import com.mine.mio.core.domain.lifecycle.TurnBeforeResult
import com.mine.mio.core.domain.lifecycle.TurnCommittedContext
import com.mine.mio.core.domain.lifecycle.TurnStoppingInput
import com.mine.mio.core.domain.lifecycle.TurnStoppingResult
import com.mine.mio.core.domain.tool.CompactBeforeDecision
import com.mine.mio.core.domain.tool.PreStepDecision
import com.mine.mio.core.domain.tool.RequestDecision
import com.mine.mio.core.domain.tool.RequestErrorContext
import com.mine.mio.core.domain.tool.RequestErrorDecision
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.domain.tool.ToolGateDecision
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.PromptMessage
import com.mine.mio.core.model.ToolResultContent
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

// 插件运行时钩子载荷编解码器：将宿主强类型上下文序列化为紧凑 JSON 交给 JS 沙箱，并将返回 JSON 解析为宿主决策。
internal object PluginHookCoders {
    private val json = Json { ignoreUnknownKeys = true }

    fun encodeTurnBefore(ctx: TurnBeforeContext): String = buildJsonObject {
        put("sessionId", ctx.turn.sessionId)
        ctx.turn.runId?.let { put("runId", it) }
        ctx.turn.replyId?.let { put("replyId", it) }
        put("assistantId", ctx.turn.assistant.id)
        put("assistantName", ctx.turn.assistant.name)
        put("modelId", ctx.turn.modelId)
        put("runMode", ctx.turn.runMode.name)
        put("isMainSession", ctx.turn.isMainSession)
        put("inputText", textOf(ctx.turn.input))
        put("promptAdditions", buildJsonArray { ctx.accumulatedPromptAdditions.forEach { add(JsonPrimitive(it)) } })
    }.toString()

    fun decodeTurnBefore(raw: String?): TurnBeforeResult {
        val obj = parseObject(raw) ?: return TurnBeforeResult.PASS
        if (obj.str("action") == "short_circuit") {
            val reply = obj.str("replyText") ?: obj.str("text") ?: ""
            return TurnBeforeResult.ShortCircuit(listOf(ChatMessagePart.Text(reply)))
        }
        val promptAdditions = obj.strList("promptAdditions")
        val materials = obj.strList("materialTexts").map { ChatMessagePart.Text(it) }
        val modelImages = obj.strList("modelImages")
        val overrideInputText = obj.str("overrideInputText")
        return if (promptAdditions.isEmpty() && materials.isEmpty() && modelImages.isEmpty() && overrideInputText == null) {
            TurnBeforeResult.PASS
        } else {
            TurnBeforeResult.Continue(
                materials = materials,
                promptAdditions = promptAdditions,
                modelImages = modelImages,
                overrideInputText = overrideInputText,
            )
        }
    }

    fun encodeTurnStopping(input: TurnStoppingInput): String = buildJsonObject {
        put("sessionId", input.turn.sessionId)
        input.turn.runId?.let { put("runId", it) }
        put("assistantId", input.turn.assistant.id)
        put("step", input.step)
        put("continuationCount", input.continuationCount)
        put("lastAssistantText", input.lastAssistantText)
        put("toolCallCount", input.toolCallCount)
    }.toString()

    fun decodeTurnStopping(raw: String?): TurnStoppingResult {
        val obj = parseObject(raw) ?: return TurnStoppingResult.AllowStop
        if (obj.str("action") == "continue") {
            val prompt = obj.str("prompt")?.takeIf { it.isNotBlank() } ?: return TurnStoppingResult.AllowStop
            return TurnStoppingResult.Continue(prompt = prompt, reason = obj.str("reason"))
        }
        return TurnStoppingResult.AllowStop
    }

    fun encodeTurnAfter(ctx: TurnAfterContext): String = buildJsonObject {
        put("sessionId", ctx.turn.sessionId)
        ctx.turn.runId?.let { put("runId", it) }
        ctx.turn.replyId?.let { put("replyId", it) }
        put("assistantId", ctx.turn.assistant.id)
        put("candidateText", textOf(ctx.candidate))
        put("candidatePartsCount", ctx.candidate.size)
    }.toString()

    fun decodeTurnAfter(raw: String?): TurnAfterResult {
        val obj = parseObject(raw) ?: return TurnAfterResult.Keep
        return when (obj.str("action")) {
            "append" -> obj.str("text")?.takeIf { it.isNotEmpty() }
                ?.let { TurnAfterResult.Append(listOf(ChatMessagePart.Text(it))) }
                ?: TurnAfterResult.Keep
            "replace" -> obj.str("text")
                ?.let { TurnAfterResult.Replace(listOf(ChatMessagePart.Text(it))) }
                ?: TurnAfterResult.Keep
            else -> TurnAfterResult.Keep
        }
    }

    fun encodeTurnCommitted(ctx: TurnCommittedContext): String = buildJsonObject {
        put("sessionId", ctx.sessionId)
        put("replyId", ctx.replyId)
        put("text", textOf(ctx.parts))
        put("userInitiated", ctx.context.userInitiated)
        ctx.source?.let { put("source", it.name) }
    }.toString()

    fun encodePreStep(step: Int, messages: List<PromptMessage>): String = buildJsonObject {
        put("step", step)
        put("messageCount", messages.size)
        messages.lastOrNull()?.let { last ->
            put("lastRole", last.role)
            put("lastText", last.texts.joinToString("\n"))
        }
        put("messages", PluginHookExtraCoders.encodeMessagesWindow(messages))
    }.toString()

    fun decodePreStep(raw: String?, originalMessages: List<PromptMessage> = emptyList()): PreStepDecision {
        val obj = parseObject(raw) ?: return PreStepDecision.Allow
        if (obj.str("action") == "reject") {
            return PreStepDecision.Reject(obj.str("reason") ?: "插件拒绝执行当前步")
        }
        val rewritten = PluginHookExtraCoders.decodeMessages(obj["rewriteMessages"] as? JsonArray, originalMessages)
        if (rewritten != null) {
            return PreStepDecision.Continue(rewrittenMessages = rewritten)
        }
        val appended = buildList {
            (obj["appendMessages"] as? JsonArray)?.forEach { elem ->
                val item = elem as? JsonObject ?: return@forEach
                val text = item.str("text")?.takeIf { it.isNotEmpty() } ?: return@forEach
                val role = item.str("role")?.takeIf { it in setOf("user", "system", "assistant") } ?: "user"
                add(PromptMessage(role = role, texts = listOf(text)))
            }
            obj.str("appendText")?.takeIf { it.isNotEmpty() }?.let {
                add(PromptMessage(role = "user", texts = listOf(it)))
            }
        }
        return if (appended.isNotEmpty()) PreStepDecision.Continue(appendedMessages = appended) else PreStepDecision.Allow
    }

    fun encodeRequestError(context: RequestErrorContext): String =
        buildJsonObject {
            put("step", context.step)
            context.modelId?.let { put("model", it) }
            put("error", context.error.message ?: context.error.javaClass.simpleName)
            put("attempt", context.attempt)
            put("sawContent", context.sawContent)
            put("keepTailMessages", context.keepTailMessages)
            context.sessionId?.let { put("sessionId", it) }
            context.assistantId?.let { put("assistantId", it) }
            context.runId?.let { put("runId", it) }
            put("messageCount", context.messages.size)
            put("messages", PluginHookExtraCoders.encodeMessagesWindow(context.messages))
        }.toString()

    fun decodeRequestError(raw: String?, originalMessages: List<PromptMessage> = emptyList()): RequestErrorDecision {
        val obj = parseObject(raw) ?: return RequestErrorDecision.Propagate
        if (obj.str("action") == "retry") {
            val delayMs = (obj["delayMs"] as? JsonPrimitive)?.contentOrNull?.toLongOrNull()?.coerceIn(0L, 60_000L) ?: 0L
            return RequestErrorDecision.Retry(
                delayMs = delayMs,
                reason = obj.str("reason"),
                rewrittenMessages = PluginHookExtraCoders.decodeMessages(obj["rewriteMessages"] as? JsonArray, originalMessages),
                fallbackModelId = obj.str("fallbackModelId")?.takeIf { it.isNotBlank() },
                consumeTransientAttempt = obj.bool("consumeTransientAttempt") ?: true,
            )
        }
        return RequestErrorDecision.Propagate
    }

    fun encodeBeforeCompact(step: Int, messageCount: Int): String = buildJsonObject {
        put("step", step)
        put("messageCount", messageCount)
    }.toString()

    fun decodeBeforeCompact(raw: String?): CompactBeforeDecision {
        val obj = parseObject(raw) ?: return CompactBeforeDecision.Allow
        if (obj.str("action") == "skip") return CompactBeforeDecision.Skip
        val note = obj.str("additionalInstruction")?.trim()?.takeIf { it.isNotEmpty() }
        return if (note != null) CompactBeforeDecision.Modify(note) else CompactBeforeDecision.Allow
    }

    fun encodeRequest(step: Int, model: String?): String = buildJsonObject {
        put("step", step)
        model?.let { put("model", it) }
    }.toString()

    fun decodeRequest(raw: String?): RequestDecision {
        val obj = parseObject(raw) ?: return RequestDecision.Allow
        return when (obj.str("action")) {
            "block" -> RequestDecision.Block(obj.str("reason") ?: "插件拦截模型请求")
            else -> PluginHookExtraCoders.decodeRequestModify(obj)
        }
    }

    fun encodeToolPre(call: ToolCallContext): String = buildJsonObject {
        put("sessionId", call.sessionId)
        call.callId?.let { put("callId", it) }
        put("name", call.name)
        put("arguments", call.arguments)
        put("source", call.tool.definition.source.name)
    }.toString()

    fun decodeToolPre(raw: String?): ToolGateDecision? {
        val obj = parseObject(raw) ?: return null
        return when (obj.str("action")) {
            "deny" -> ToolGateDecision.Deny(obj.str("reason") ?: "插件拒绝调用该工具")
            "allow" -> ToolGateDecision.Allow
            "modify" -> {
                val updatedArgs = obj["arguments"] as? JsonObject
                val contexts = obj.strList("additionalContexts")
                val allow = obj.bool("allow") ?: false
                if (updatedArgs == null && contexts.isEmpty() && !allow) null
                else ToolGateDecision.Modify(updatedArgs, contexts, allow)
            }
            else -> null
        }
    }

    fun encodeToolPost(call: ToolCallContext, result: ToolResultContent): String = buildJsonObject {
        put("sessionId", call.sessionId)
        call.callId?.let { put("callId", it) }
        put("name", call.name)
        put("arguments", call.arguments)
        put("output", result.text)
        put("isError", result.isError)
    }.toString()

    fun decodeToolPost(raw: String?, current: ToolResultContent): ToolResultContent? {
        val obj = parseObject(raw) ?: return null
        val nextText = obj.str("output")
        val nextError = obj.bool("isError")
        val extra = obj.strList("additionalContexts")
        if (nextText == null && nextError == null && extra.isEmpty()) return null
        return current.copy(
            text = nextText ?: current.text,
            isError = nextError ?: current.isError,
            additionalContexts = (current.additionalContexts + extra).distinct(),
        )
    }

    fun decodeStringList(raw: String?, key: String = "contexts"): List<String> {
        val elem = parseElement(raw) ?: return emptyList()
        return when (elem) {
            is JsonPrimitive -> listOfNotNull(elem.contentOrNull?.trim()?.takeIf { it.isNotEmpty() })
            is JsonArray -> elem.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { s -> s.isNotEmpty() } }
            is JsonObject -> elem.strList(key).ifEmpty { elem.strList("additionalContexts") }
        }
    }

    fun encodeSessionEvent(input: SessionLifecycleInput): String = buildJsonObject {
        put("sessionId", input.sessionId)
        put("assistantId", input.assistantId)
        put("source", input.source.name.lowercase())
        put("foldedCount", input.foldedCount)
    }.toString()

    fun encodeFlowBefore(ctx: FlowBeforeContext): String = buildJsonObject {
        put("runId", ctx.runId)
        put("sessionId", ctx.sessionId)
        put("flowId", ctx.graph.id)
        put("flowName", ctx.graph.name)
        ctx.userInput?.let { put("userInput", it) }
    }.toString()

    fun decodeFlowBefore(raw: String?): FlowBeforeResult {
        val obj = parseObject(raw) ?: return FlowBeforeResult.PASS
        if (obj.str("action") == "short_circuit") {
            return FlowBeforeResult.ShortCircuit(obj.str("output") ?: "")
        }
        return if ("userInput" in obj) {
            FlowBeforeResult.Continue(userInput = obj.str("userInput"), overrideInput = true)
        } else {
            FlowBeforeResult.PASS
        }
    }

    fun encodeFlowNodeBefore(ctx: FlowNodeContext): String = buildJsonObject {
        put("runId", ctx.runId)
        put("sessionId", ctx.sessionId)
        put("flowId", ctx.graph.id)
        put("nodeId", ctx.node.id)
        put("nodeName", ctx.node.name)
        ctx.input?.let { put("input", it) }
        put("isFinal", ctx.isFinal)
        put("ledger", buildJsonObject { ctx.ledger.forEach { (k, v) -> put(k, v) } })
    }.toString()

    fun decodeFlowNodeBefore(raw: String?): FlowNodeBeforeResult {
        val obj = parseObject(raw) ?: return FlowNodeBeforeResult.PASS
        if (obj.str("action") == "skip") {
            return FlowNodeBeforeResult.SkipNode(obj.str("output") ?: "")
        }
        return if ("input" in obj) {
            FlowNodeBeforeResult.Continue(input = obj.str("input"), overrideInput = true)
        } else {
            FlowNodeBeforeResult.PASS
        }
    }

    fun encodeFlowNodeAfter(ctx: FlowNodeAfterContext): String = buildJsonObject {
        put("runId", ctx.runId)
        put("sessionId", ctx.sessionId)
        put("flowId", ctx.graph.id)
        put("nodeId", ctx.node.id)
        put("nodeName", ctx.node.name)
        ctx.input?.let { put("input", it) }
        put("output", ctx.output)
        put("isFinal", ctx.isFinal)
        ctx.chosenRoute?.let { put("chosenRoute", it) }
        put("availableRoutes", buildJsonArray { ctx.availableRoutes.forEach { add(JsonPrimitive(it)) } })
        put("ledger", buildJsonObject { ctx.ledger.forEach { (k, v) -> put(k, v) } })
    }.toString()

    fun decodeFlowNodeAfter(raw: String?): FlowNodeAfterResult {
        val obj = parseObject(raw) ?: return FlowNodeAfterResult.PASS
        val output = obj.str("output")
        val route = obj.str("overrideRoute")
        return if (output == null && route == null) FlowNodeAfterResult.PASS else FlowNodeAfterResult(output, route)
    }

    fun encodeFlowAfter(ctx: FlowAfterContext): String = buildJsonObject {
        put("runId", ctx.runId)
        put("sessionId", ctx.sessionId)
        put("flowId", ctx.graph.id)
        ctx.userInput?.let { put("userInput", it) }
        put("finalOutput", ctx.finalOutput)
        put("ledger", buildJsonObject { ctx.ledger.forEach { (k, v) -> put(k, v) } })
    }.toString()

    fun decodeFlowAfter(raw: String?): FlowAfterResult {
        val obj = parseObject(raw) ?: return FlowAfterResult.PASS
        return obj.str("finalOutput")?.let { FlowAfterResult(finalOutput = it) } ?: FlowAfterResult.PASS
    }

    private fun textOf(parts: List<ChatMessagePart>): String =
        parts.filterIsInstance<ChatMessagePart.Text>().joinToString("\n") { it.content }

    private fun parseElement(raw: String?): JsonElement? =
        raw?.trim()?.takeIf { it.isNotEmpty() }?.let { runCatching { json.parseToJsonElement(it) }.getOrNull() }

    private fun parseObject(raw: String?): JsonObject? = parseElement(raw) as? JsonObject

    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

    private fun JsonObject.bool(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull

    private fun JsonObject.strList(key: String): List<String> =
        (this[key] as? JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { s -> s.isNotEmpty() } }
            .orEmpty()
}
