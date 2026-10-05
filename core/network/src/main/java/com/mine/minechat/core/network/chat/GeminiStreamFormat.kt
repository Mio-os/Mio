package com.mine.minechat.core.network.chat

import com.mine.minechat.core.model.ChatStreamEvent
import com.mine.minechat.core.model.ChatStreamRequest
import com.mine.minechat.core.model.TokenUsage
import com.mine.minechat.core.network.util.deepMerge
import com.mine.minechat.core.network.util.jsonArrayOrNull
import com.mine.minechat.core.network.util.jsonObjectOrNull
import com.mine.minechat.core.network.util.jsonPrimitiveOrNull
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** `"finishReason":"…"` 出现即本轮语义结束（STOP/MAX_TOKENS/SAFETY…）；正文里转义的同名字样（`\"finishReason\":`）不命中。 */
private val FinishReasonPattern = Regex("\"finishReason\"\\s*:\\s*\"")

/**
 * Gemini 原生格式：POST {base}{path}/{model}:streamGenerateContent?alt=sse（path 默认 /models；流自然结束）。
 * system → systemInstruction；assistant 映射为 model；tools → functionDeclarations；采样进 generationConfig（对齐 MR Gemini streamText）。
 */
internal object GeminiStreamFormat : ChatStreamFormat {

    override fun buildRequest(request: ChatStreamRequest): Request = Request.Builder()
        .url("${streamBaseUrl(request.provider)}${streamPath(request.provider)}/${request.modelId}:streamGenerateContent?alt=sse")
        .addHeader("x-goog-api-key", request.provider.apiKey.trim())
        .addHeader("Content-Type", "application/json")
        .post(body(request).toRequestBody(jsonMediaType()))
        .build()

    /** system → systemInstruction；assistant 映射为 model；tools → functionDeclarations；工具调用/结果转 functionCall/functionResponse 部件；采样进 generationConfig。 */
    private fun body(request: ChatStreamRequest): String = buildJsonObject {
        val system = request.messages.asSequence().filter { it.role == "system" }.joinToString("\n") { it.texts.joinToString("\n") }
        if (system.isNotEmpty()) {
            put("systemInstruction", buildJsonObject {
                put("parts", buildJsonArray { add(buildJsonObject { put("text", system) }) })
            })
        }
        if (request.tools.isNotEmpty()) {
            put("tools", buildJsonArray {
                add(buildJsonObject {
                    put("functionDeclarations", buildJsonArray {
                        request.tools.forEach { tool ->
                            add(buildJsonObject {
                                put("name", tool.name)
                                put("description", tool.description)
                                put("parameters", tool.inputSchema)
                            })
                        }
                    })
                })
            })
        }
        put("contents", buildJsonArray {
            request.messages.filter { it.role != "system" }.forEach { message ->
                when {
                    message.toolCalls.isNotEmpty() -> add(buildJsonObject {
                        put("role", "model")
                        put("parts", buildJsonArray {
                            message.toolCalls.forEach { tc ->
                                add(buildJsonObject {
                                    put("functionCall", buildJsonObject {
                                        put("name", tc.name)
                                        put("args", tc.arguments)
                                    })
                                })
                            }
                        })
                    })
                    message.role == "tool" -> add(buildJsonObject {
                        put("role", "function")
                        put("parts", buildJsonArray {
                            add(buildJsonObject {
                                put("functionResponse", buildJsonObject {
                                    put("name", message.toolCallId ?: "")
                                    put("response", buildJsonObject { put("result", message.texts.joinToString("\n")) })
                                })
                            })
                        })
                    })
                    else -> add(buildJsonObject {
                        put("role", if (message.role == "assistant") "model" else "user")
                        put("parts", buildJsonArray {
                            message.texts.forEach { text ->
                                add(buildJsonObject { put("text", text) })
                            }
                            encodeImages(message).forEach { img ->
                                add(buildJsonObject {
                                    put("inlineData", buildJsonObject {
                                        put("mimeType", img.mime)
                                        put("data", img.base64)
                                    })
                                })
                            }
                        })
                    })
                }
            }
        })
        put("generationConfig", buildJsonObject {
            request.maxTokens?.let { put("maxOutputTokens", it) }
            request.temperature?.let { put("temperature", it) }
            request.topP?.let { put("topP", it) }
        })
    }.deepMerge(request.extraBody).toString()

    /** `candidates[0].content.parts[].functionCall` 完整到达（无 id，用 name 作关联键）。 */
    override fun accumulateToolCalls(payload: String, acc: MutableMap<Int, ToolCallAcc>) {
        val obj = runCatching { streamJson.parseToJsonElement(payload) }.getOrNull()?.jsonObjectOrNull ?: return
        val parts = obj["candidates"]?.jsonArrayOrNull?.firstOrNull()?.jsonObjectOrNull
            ?.get("content")?.jsonObjectOrNull?.get("parts")?.jsonArrayOrNull ?: return
        for (part in parts) {
            val fc = part.jsonObjectOrNull?.get("functionCall")?.jsonObjectOrNull ?: continue
            val name = fc["name"]?.jsonPrimitiveOrNull?.contentOrNull ?: continue
            val slot = acc.getOrPut(acc.size) { ToolCallAcc() }
            slot.id = name
            slot.name = name
            slot.arguments.append(fc["args"]?.jsonObjectOrNull?.toString() ?: "{}")
        }
    }

    /** candidates[0].content.parts[] 的 text / thought；promptFeedback.blockReason 判失败。 */
    override fun parseDelta(payload: String): List<ChatStreamEvent> {
        val obj = runCatching { streamJson.parseToJsonElement(payload) }.getOrNull()?.jsonObjectOrNull ?: return emptyList()
        val blockReason = obj["promptFeedback"]?.jsonObjectOrNull?.get("blockReason")?.jsonPrimitiveOrNull?.contentOrNull
        if (blockReason != null) return listOf(ChatStreamEvent.Failed("内容被拦截：$blockReason"))
        val candidates = obj["candidates"]?.jsonArrayOrNull ?: return emptyList()
        if (candidates.isEmpty()) return emptyList()
        val content = candidates.first().jsonObjectOrNull?.get("content")?.jsonObjectOrNull ?: return emptyList()
        val parts = content["parts"]?.jsonArrayOrNull ?: return emptyList()
        return buildList {
            for (part in parts) {
                val p = part.jsonObjectOrNull
                if (p == null) continue
                val text = p["text"]?.jsonPrimitiveOrNull?.contentOrNull
                val thought = p["thought"]?.jsonPrimitiveOrNull
                // thought 为字符串（Gemini 3 原生思考）；thought 为布尔 true 时，text 本身是思考（Gemini 2.5）。
                val thoughtText = thought?.takeIf { it.booleanOrNull == null }?.contentOrNull
                val thoughtFlag = thought?.booleanOrNull == true
                when {
                    !thoughtText.isNullOrEmpty() -> add(ChatStreamEvent.ThinkingDelta(thoughtText))
                    text == null -> Unit
                    thoughtFlag -> add(ChatStreamEvent.ThinkingDelta(text))
                    else -> add(ChatStreamEvent.TextDelta(text))
                }
            }
        }
    }

    /** usageMetadata 直接挂在 chunk 顶层。 */
    override fun parseUsage(payload: String): TokenUsage? {
        val obj = runCatching { streamJson.parseToJsonElement(payload) }.getOrNull()?.jsonObjectOrNull ?: return null
        val u = obj["usageMetadata"]?.jsonObjectOrNull ?: return null
        return TokenUsage(
            promptTokens = u["promptTokenCount"]?.jsonPrimitiveOrNull?.intOrNull ?: 0,
            completionTokens = u["candidatesTokenCount"]?.jsonPrimitiveOrNull?.intOrNull ?: 0,
            cachedTokens = u["cachedContentTokenCount"]?.jsonPrimitiveOrNull?.intOrNull ?: 0,
        )
    }

    /**
     * `candidates[].finishReason` 非空 = 本轮语义结束（Gemini 从不发 `[DONE]`，此前主干对「正常结束」与「半路 EOF」
     * 完全无从区分 → 截断被静默当成功落库）。同样用字符串匹配，不为热点路径再加一次 JSON 解析。
     */
    override fun marksStreamEnd(payload: String): Boolean = FinishReasonPattern.containsMatchIn(payload)
}
