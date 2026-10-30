package com.mine.minechat.core.network.chat

import com.mine.minechat.core.model.BlockKind
import com.mine.minechat.core.model.ChatStreamEvent
import com.mine.minechat.core.model.ChatStreamRequest
import com.mine.minechat.core.model.PromptMessage
import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.core.model.TokenUsage
import com.mine.minechat.core.network.transport.Auth
import com.mine.minechat.core.network.transport.Endpoint
import com.mine.minechat.core.network.util.deepMerge
import com.mine.minechat.core.network.util.withoutReservedKeys
import com.mine.minechat.core.network.util.jsonObjectOrNull
import com.mine.minechat.core.network.util.jsonPrimitiveOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Claude 原生格式：POST {base}{path}（path 默认 /messages；SSE，`message_stop` 结束）。
 * system 提到顶层字段；tools 用 input_schema；工具调用/结果转 tool_use / tool_result 块（对齐 MR Claude streamText）。
 */
internal object ClaudeStreamFormat : ChatStreamFormat {

    /**
     * Anthropic API 的 max_tokens 为必填（缺失直接 400）：合并链（助手/预设）全都没给时补此值。
     * 暂编码 8192；待模型级自定义参数落地后由其接管，本值只作 Claude 格式的最后兜底。
     */
    private const val FALLBACK_MAX_TOKENS = 8192

    override fun buildRequest(request: ChatStreamRequest): Request = Request.Builder()
        .url(Endpoint.url(request.provider))
        // 鉴权（x-api-key + anthropic-version）收口在 [Auth]——版本号曾是本文件与 RemoteModelRepositoryImpl
        // 的双写字面量，升版改一处漏一处即「聊天通、取模型列表 400」，故一律走常量。
        .apply { Auth.headers(request.provider).forEach { (k, v) -> addHeader(k, v) } }
        // 思考类 beta 能力（前缀绑定 / 进度更新）：**只有模板真的用了该字段才发头**——
        // 缺头该字段会被官方 400 拒，而头没有对应字段则纯属无意义。配对规则一处收口在 [ClaudeBetaHeaders]。
        // ⚠ 它读的是**请求体**，不是 Provider，故留在本能力层，不进 [Auth]。
        .apply { ClaudeBetaHeaders.of(request.extraBody)?.let { addHeader("anthropic-beta", it) } }
        .addHeader("Content-Type", "application/json")
        .post(body(request).toRequestBody(jsonMediaType()))
        .build()

    /** system 提到顶层字段；tools 用 input_schema；assistant 工具调用转 tool_use 块、连续 tool 结果合并成 user 消息的 tool_result 块。 */
    private fun body(request: ChatStreamRequest): String = buildJsonObject {
        put("model", request.modelId)
        put("max_tokens", request.maxTokens ?: FALLBACK_MAX_TOKENS)
        put("stream", true)
        request.temperature?.let { put("temperature", it) }
        request.topP?.let { put("top_p", it) }
        val system = request.messages.asSequence().filter { it.role == "system" }.joinToString("\n") { it.texts.joinToString("\n") }
        if (system.isNotEmpty()) put("system", system)
        if (request.tools.isNotEmpty()) {
            put("tools", buildJsonArray {
                request.tools.forEach { tool ->
                    add(buildJsonObject {
                        put("name", tool.name)
                        put("description", tool.description)
                        put("input_schema", tool.inputSchema)
                    })
                }
            })
        }
        put("messages", messagesJson(request.messages.filter { it.role != "system" }))
    }.deepMerge(request.extraBody?.withoutReservedKeys()).toString()

    /** 归一消息 → Claude 消息数组：assistant(callback toolCalls) → tool_use 块；连续 tool 结果合并为一个 user 消息的 tool_result 块。 */
    private fun messagesJson(messages: List<PromptMessage>): JsonArray = buildJsonArray {
        var i = 0
        while (i < messages.size) {
            val m = messages[i]
            when {
                m.toolCalls.isNotEmpty() -> add(buildJsonObject {
                    put("role", "assistant")
                    put("content", assistantContent(m))
                })
                m.role == "tool" -> {
                    val results = buildList {
                        while (i < messages.size && messages[i].role == "tool") { add(messages[i]); i++ }
                    }
                    i--
                    add(buildJsonObject {
                        put("role", "user")
                        put("content", buildJsonArray {
                            results.forEach { t ->
                                add(buildJsonObject {
                                    put("type", "tool_result")
                                    put("tool_use_id", t.toolCallId ?: "")
                                    put("content", t.texts.joinToString("\n"))
                                })
                            }
                        })
                    })
                }
                else -> add(textMessage(m))
            }
            i++
        }
    }

    /**
     * assistant 消息的 content 数组，**按 [PromptMessage.blockOrder] 原样回放块序列**。
     * 实现见 [claudeAssistantContent]（块序保真是 Claude 最硬的约束，逻辑单独成文件便于读与测）。
     */
    private fun assistantContent(m: PromptMessage): JsonArray = claudeAssistantContent(m)

    /** Claude 纯文本/图片消息（user/assistant，单文本走字符串 content，否则 content 数组）。 */
    private fun textMessage(m: PromptMessage): JsonObject = buildJsonObject {
        put("role", m.role)
        val images = encodeImages(m)
        val natives = m.nativeBlocks.filter { it.protocol == ProviderType.Claude }
        // 有专有块时必须走数组形态（字符串 content 装不下块），且按原序回放——官方不得重排。
        if (images.isEmpty() && natives.isEmpty() && m.texts.size == 1) {
            put("content", m.texts[0])
        } else {
            put("content", buildJsonArray {
                // assistant 且带块/多文本：走统一的原序回放；user 消息（无块）沿用正文在前、图片在后
                if (natives.isEmpty()) {
                    m.texts.forEach { text ->
                        add(buildJsonObject { put("type", "text"); put("text", text) })
                    }
                } else {
                    addAll(assistantContent(m))
                }
                images.forEach { img ->
                    add(buildJsonObject {
                        put("type", "image")
                        put("source", buildJsonObject {
                            put("type", "base64")
                            put("media_type", img.mime)
                            put("data", img.base64)
                        })
                    })
                }
            })
        }
    }

    /**
     * 记录内容块**原始顺序**（官方：最新 assistant 消息内 thinking 块的序列须与生成时一致，不得重排）。
     * `content_block_start` 是协议里块边界的权威声明，其 `index` 即块在 content 数组里的位次，
     * 故按 index 记录（重复 start 覆盖、到达乱序也能还原真实位次）。
     */
    override fun accumulateBlockOrder(payload: String, order: MutableMap<Int, BlockKind>) {
        val obj = runCatching { streamJson.parseToJsonElement(payload) }.getOrNull()?.jsonObjectOrNull ?: return
        if (obj["type"]?.jsonPrimitiveOrNull?.contentOrNull != "content_block_start") return
        val index = obj["index"]?.jsonPrimitiveOrNull?.intOrNull ?: return
        val block = obj["content_block"]?.jsonObjectOrNull ?: return
        when (block["type"]?.jsonPrimitiveOrNull?.contentOrNull) {
            "thinking", "redacted_thinking" -> order[index] = BlockKind.NATIVE
            "tool_use" -> order[index] = BlockKind.TOOL
            "text" -> order[index] = BlockKind.TEXT
        }
    }

    /** `content_block_start`(tool_use 给 id/name) + `content_block_delta`(input_json_delta 拼 arguments)。 */
    override fun accumulateToolCalls(payload: String, acc: MutableMap<Int, ToolCallAcc>) {
        val obj = runCatching { streamJson.parseToJsonElement(payload) }.getOrNull()?.jsonObjectOrNull ?: return
        val index = obj["index"]?.jsonPrimitiveOrNull?.intOrNull ?: return
        when (obj["type"]?.jsonPrimitiveOrNull?.contentOrNull) {
            "content_block_start" -> {
                val block = obj["content_block"]?.jsonObjectOrNull ?: return
                if (block["type"]?.jsonPrimitiveOrNull?.contentOrNull != "tool_use") return
                val slot = acc.getOrPut(index) { ToolCallAcc() }
                block["id"]?.jsonPrimitiveOrNull?.contentOrNull?.let { slot.id = it }
                // 空名不覆盖（保险：标准流 name 在此一次性到达，异常流不应冲掉已收到的值）
                block["name"]?.jsonPrimitiveOrNull?.contentOrNull?.takeIf { it.isNotEmpty() }?.let { slot.name = it }
            }
            "content_block_delta" -> {
                val delta = obj["delta"]?.jsonObjectOrNull ?: return
                if (delta["type"]?.jsonPrimitiveOrNull?.contentOrNull != "input_json_delta") return
                val slot = acc.getOrPut(index) { ToolCallAcc() }
                delta["partial_json"]?.jsonPrimitiveOrNull?.contentOrNull?.let { slot.arguments.append(it) }
            }
        }
    }

    /**
     * Claude **thinking 块**三段式累积：`content_block_start`(type=thinking) 起块 →
     * `thinking_delta` 拼思考文本 → `signature_delta` 给加密签名 → 流尾由主干封成 [NativeBlock] 回传。
     *
     * 为什么要存签名：工具回环内 assistant 的 thinking 块必须**原样**回传，重建或丢弃即 400
     * （官方 `thinking` or `redacted_thinking` blocks in the latest assistant message cannot be modified）。
     * `redacted_thinking`（加密思考，内容不可见）同样收下——它也是必须回传的块类型，漏了同样 400。
     */
    override fun accumulateNativeBlocks(payload: String, acc: MutableMap<Int, NativeBlockAcc>) {
        val obj = runCatching { streamJson.parseToJsonElement(payload) }.getOrNull()?.jsonObjectOrNull ?: return
        val index = obj["index"]?.jsonPrimitiveOrNull?.intOrNull ?: return
        when (obj["type"]?.jsonPrimitiveOrNull?.contentOrNull) {
            "content_block_start" -> {
                val block = obj["content_block"]?.jsonObjectOrNull ?: return
                val type = block["type"]?.jsonPrimitiveOrNull?.contentOrNull ?: return
                if (type != "thinking" && type != "redacted_thinking") return
                val slot = acc.getOrPut(index) { NativeBlockAcc() }
                slot.type = type
                // redacted_thinking 的密文在 start 事件里一次性给全（thinking 走 thinking_delta 流式拼）
                block["data"]?.jsonPrimitiveOrNull?.contentOrNull?.let { slot.signature = it }
                block["thinking"]?.jsonPrimitiveOrNull?.contentOrNull?.let { slot.text.append(it) }
                block["signature"]?.jsonPrimitiveOrNull?.contentOrNull?.let { slot.signature = it }
            }
            "content_block_delta" -> {
                val delta = obj["delta"]?.jsonObjectOrNull ?: return
                // ⚠ 先判类型再 getOrPut：文本块的 text_delta 也会带 index，
                // 若先 getOrPut 就会给每个正文块建一个 type=null 的空槽（虽被 claudeNativeBlockOf 过滤掉、
                // 行为无害，但白建对象且污染索引表）。只在确实是思考类 delta 时才落槽。
                val dt = delta["type"]?.jsonPrimitiveOrNull?.contentOrNull
                if (dt != "thinking_delta" && dt != "signature_delta") return
                val slot = acc.getOrPut(index) { NativeBlockAcc() }
                when (dt) {
                    "thinking_delta" -> delta["thinking"]?.jsonPrimitiveOrNull?.contentOrNull?.let { slot.text.append(it) }
                    "signature_delta" -> delta["signature"]?.jsonPrimitiveOrNull?.contentOrNull?.let { slot.signature = it }
                }
            }
        }
    }

    /** content_block_delta → text_delta/thinking_delta；message_stop → 结束；error → 失败。 */
    override fun parseDelta(payload: String): List<ChatStreamEvent> {
        val obj = runCatching { streamJson.parseToJsonElement(payload) }.getOrNull()?.jsonObjectOrNull ?: return emptyList()
        return when (obj["type"]?.jsonPrimitiveOrNull?.contentOrNull) {
            "content_block_delta" -> {
                val delta = obj["delta"]?.jsonObjectOrNull ?: return emptyList()
                when (delta["type"]?.jsonPrimitiveOrNull?.contentOrNull) {
                    "text_delta" -> delta["text"]?.jsonPrimitiveOrNull?.contentOrNull
                        ?.let { listOf(ChatStreamEvent.TextDelta(it)) } ?: emptyList()
                    "thinking_delta" -> delta["thinking"]?.jsonPrimitiveOrNull?.contentOrNull
                        ?.let { listOf(ChatStreamEvent.ThinkingDelta(it)) } ?: emptyList()
                    else -> emptyList()
                }
            }
            "message_stop" -> listOf(ChatStreamEvent.Done())
            "error" -> listOf(
                ChatStreamEvent.Failed(
                    obj["error"]?.jsonObjectOrNull?.get("message")?.jsonPrimitiveOrNull?.contentOrNull ?: "Claude 流式错误",
                ),
            )
            else -> emptyList()
        }
    }

    /** usage 只在 message_delta 事件里携带。 */
    override fun parseUsage(payload: String): TokenUsage? {
        val obj = runCatching { streamJson.parseToJsonElement(payload) }.getOrNull()?.jsonObjectOrNull ?: return null
        if (obj["type"]?.jsonPrimitiveOrNull?.contentOrNull != "message_delta") return null
        val u = obj["usage"]?.jsonObjectOrNull ?: return null
        return TokenUsage(
            promptTokens = u["input_tokens"]?.jsonPrimitiveOrNull?.intOrNull ?: 0,
            completionTokens = u["output_tokens"]?.jsonPrimitiveOrNull?.intOrNull ?: 0,
            cachedTokens = (u["cache_read_input_tokens"]?.jsonPrimitiveOrNull?.intOrNull ?: 0) +
                (u["cache_creation_input_tokens"]?.jsonPrimitiveOrNull?.intOrNull ?: 0),
        )
    }
}
