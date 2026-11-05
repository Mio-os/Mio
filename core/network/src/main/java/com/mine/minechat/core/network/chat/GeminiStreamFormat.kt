package com.mine.minechat.core.network.chat

import com.mine.minechat.core.model.ChatStreamEvent
import com.mine.minechat.core.model.ChatStreamRequest
import com.mine.minechat.core.model.TokenUsage
import com.mine.minechat.core.network.transport.Auth
import com.mine.minechat.core.network.transport.Endpoint
import com.mine.minechat.core.network.util.deepMerge
import com.mine.minechat.core.network.util.withoutReservedKeys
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

// "finishReason":"…" 出现即本轮语义结束；正文里转义的同名字样不命中
private val FinishReasonPattern = Regex("\"finishReason\"\\s*:\\s*\"")

// 签名兜底占位值：Gemini 3 必带签名的 functionCall 缺真签名时顶上，避免 400
private const val SkipSignatureValidator = "skip_thought_signature_validator"

// TODO(debug) 取证辅助（结案后删）：尾换行计数
private fun trailingNl(s: String): Int {
    var n = 0
    for (i in s.indices.reversed()) {
        val c = s[i]
        if (c == '\n') n++ else if (c == ' ' || c == '\t' || c == '\r') continue else break
    }
    return n
}

// TODO(debug) 取证辅助（结案后删）：可见化换行/制表
private fun esc(s: String): String = s
    .replace("\\", "\\\\").replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t")

// 是否 Gemini 3 系（签名强制校验只对 3 系生效）
private val Gemini3Pattern = Regex("gemini-3", RegexOption.IGNORE_CASE)

// Gemini 原生格式：POST {base}{path}/{model}:streamGenerateContent?alt=sse（流自然结束）
internal object GeminiStreamFormat : ChatStreamFormat {

    override fun buildRequest(request: ChatStreamRequest): Request = Request.Builder()
        // 模型名进路径段 + ?alt=sse 是协议开关，能力专有拼法留在能力侧
        .url("${Endpoint.baseUrl(request.provider)}${Endpoint.path(request.provider)}/${request.modelId}:streamGenerateContent?alt=sse")
        .apply { Auth.headers(request.provider).forEach { (k, v) -> addHeader(k, v) } }
        .addHeader("Content-Type", "application/json")
        .post(body(request).toRequestBody(jsonMediaType()))
        .build()

    // 组装 Gemini 请求体（system→systemInstruction、tools→functionDeclarations、采样→generationConfig）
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
                        // Gemini 3 强制：每 step 首个 functionCall 必带签名，缺真签名时顶占位值
                        val needsFallback = Gemini3Pattern.containsMatchIn(request.modelId) &&
                            message.toolCalls.first().thoughtSignature == null
                        put("parts", buildJsonArray {
                            // 模型同轮正文按原序回填在 FC 之前
                            message.texts.forEach { add(buildJsonObject { put("text", it) }) }
                            message.toolCalls.forEachIndexed { index, tc ->
                                add(buildJsonObject {
                                    put("functionCall", buildJsonObject {
                                        put("name", tc.name)
                                        put("args", tc.arguments)
                                    })
                                    // 签名须原样回到它当初所在的 part（并行时只有第一个带）
                                    when {
                                        tc.thoughtSignature != null -> put("thoughtSignature", tc.thoughtSignature)
                                        needsFallback && index == 0 -> put("thoughtSignature", SkipSignatureValidator)
                                    }
                                })
                            }
                        })
                    })
                    message.role == "tool" -> add(buildJsonObject {
                        // role 必须是 "user"（Gemini 不认 "function"）
                        put("role", "user")
                        put("parts", buildJsonArray {
                            add(buildJsonObject {
                                put("functionResponse", buildJsonObject {
                                    // name 必须是函数名（不能拿 toolCallId 充数）
                                    put("name", message.toolName ?: "")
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
    }.deepMerge(request.extraBody?.withoutReservedKeys()).toString()

    // 收 functionCall（无 id，用 name 关联）并同步收 thoughtSignature；签名可能在空 text 部件里，两遍扫描防错配
    override fun accumulateToolCalls(payload: String, acc: MutableMap<Int, ToolCallAcc>) {
        val obj = runCatching { streamJson.parseToJsonElement(payload) }.getOrNull()?.jsonObjectOrNull ?: return
        val parts = obj["candidates"]?.jsonArrayOrNull?.firstOrNull()?.jsonObjectOrNull
            ?.get("content")?.jsonObjectOrNull?.get("parts")?.jsonArrayOrNull ?: return
        // ① 孤儿签名：出现在不含 functionCall 的部件上
        var orphanSignature: String? = null
        for (part in parts) {
            val p = part.jsonObjectOrNull ?: continue
            if (p["functionCall"]?.jsonObjectOrNull != null) continue
            p["thoughtSignature"]?.jsonPrimitiveOrNull?.contentOrNull?.let { orphanSignature = it }
        }
        // ② FC 槽位：部件内联签名就地归属（并行时只有第一个带）
        var inlineSignatureSeen = false
        for (part in parts) {
            val p = part.jsonObjectOrNull ?: continue
            val fc = p["functionCall"]?.jsonObjectOrNull ?: continue
            val name = fc["name"]?.jsonPrimitiveOrNull?.contentOrNull ?: continue
            val slot = acc.getOrPut(acc.size) { ToolCallAcc() }
            slot.id = name
            slot.name = name
            slot.arguments.append(fc["args"]?.jsonObjectOrNull?.toString() ?: "{}")
            p["thoughtSignature"]?.jsonPrimitiveOrNull?.contentOrNull?.let {
                slot.thoughtSignature = it
                inlineSignatureSeen = true
            }
        }
        if (orphanSignature != null && !inlineSignatureSeen) {
            acc.values.firstOrNull { it.name != null && it.thoughtSignature == null }
                ?.let { it.thoughtSignature = orphanSignature }
        }
    }

    // candidates[0].content.parts[] 的 text / thought；promptFeedback.blockReason 判失败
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
                // thought 为字符串（Gemini 3 原生思考）；thought 为布尔 true 时 text 本身是思考（Gemini 2.5）
                val thoughtText = thought?.takeIf { it.booleanOrNull == null }?.contentOrNull
                val thoughtFlag = thought?.booleanOrNull == true
                when {
                    !thoughtText.isNullOrEmpty() -> {
                        // TODO(debug) 复现取证（结案后删）：Gemini 思考增量原文
                        com.mine.minechat.core.model.log.MineLog.w(
                            "ThinkProbe",
                            "Gemini思考增量 len=${thoughtText.length} 尾换行=${trailingNl(thoughtText)} 原文=[${esc(thoughtText)}]",
                        )
                        add(ChatStreamEvent.ThinkingDelta(thoughtText))
                    }
                    text == null -> Unit
                    thoughtFlag -> {
                        com.mine.minechat.core.model.log.MineLog.w(
                            "ThinkProbe",
                            "Gemini思考(布尔) len=${text.length} 尾换行=${trailingNl(text)} 原文=[${esc(text)}]",
                        )
                        add(ChatStreamEvent.ThinkingDelta(text))
                    }
                    else -> add(ChatStreamEvent.TextDelta(text))
                }
            }
        }
    }

    // usageMetadata 直接挂在 chunk 顶层
    override fun parseUsage(payload: String): TokenUsage? {
        val obj = runCatching { streamJson.parseToJsonElement(payload) }.getOrNull()?.jsonObjectOrNull ?: return null
        val u = obj["usageMetadata"]?.jsonObjectOrNull ?: return null
        return TokenUsage(
            promptTokens = u["promptTokenCount"]?.jsonPrimitiveOrNull?.intOrNull ?: 0,
            completionTokens = u["candidatesTokenCount"]?.jsonPrimitiveOrNull?.intOrNull ?: 0,
            cachedTokens = u["cachedContentTokenCount"]?.jsonPrimitiveOrNull?.intOrNull ?: 0,
        )
    }

    // candidates[].finishReason 非空 = 本轮语义结束（Gemini 从不发 [DONE]）
    override fun marksStreamEnd(payload: String): Boolean = FinishReasonPattern.containsMatchIn(payload)
}
