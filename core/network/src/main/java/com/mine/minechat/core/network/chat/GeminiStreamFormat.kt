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

/** `"finishReason":"…"` 出现即本轮语义结束（STOP/MAX_TOKENS/SAFETY…）；正文里转义的同名字样（`\"finishReason\":`）不命中。 */
private val FinishReasonPattern = Regex("\"finishReason\"\\s*:\\s*\"")

/**
 * 签名兜底占位值（官方 FAQ 给出的「跳过校验」魔法串，另一个等价值是 `context_engineering_is_the_way_to_go`）。
 * 用途：Gemini 3 下某个**必须**带签名的 functionCall 却没收到真签名时顶上——**留空必 400，占位值只损失推理连续性、不阻断请求**。
 * 参照 SillyTavern `src/prompt-converters.js:574`（`skipSignatureMagic`，其默认开关 `gemini.thoughtSignatures=true`）。
 */
private const val SkipSignatureValidator = "skip_thought_signature_validator"

/** TODO(debug) 取证辅助（结案后删）：尾换行计数 + 换行转义。 */
private fun trailingNl(s: String): Int {
    var n = 0
    for (i in s.indices.reversed()) {
        val c = s[i]
        if (c == '\n') n++ else if (c == ' ' || c == '\t' || c == '\r') continue else break
    }
    return n
}

/** TODO(debug) 取证辅助（结案后删）：可见化换行/制表，便于肉眼核对原文。 */
private fun esc(s: String): String = s
    .replace("\\", "\\\\").replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t")

/** 是否 Gemini 3 系（签名**强制**校验只对 3 系生效；2.5 系签名可选，故不注入占位值）。 */
private val Gemini3Pattern = Regex("gemini-3", RegexOption.IGNORE_CASE)

/**
 * Gemini 原生格式：POST {base}{path}/{model}:streamGenerateContent?alt=sse（path 默认 /models；流自然结束）。
 * system → systemInstruction；assistant 映射为 model；tools → functionDeclarations；采样进 generationConfig（对齐 MR Gemini streamText）。
 */
internal object GeminiStreamFormat : ChatStreamFormat {

    override fun buildRequest(request: ChatStreamRequest): Request = Request.Builder()
        // 模型名进路径段 + `?alt=sse` 是**协议开关**（不是基址/路径两段），故不走 Endpoint.url()，
        // 只复用 Endpoint 的 baseUrl/path 口径拼在前面——能力专有拼法留在能力侧。
        .url("${Endpoint.baseUrl(request.provider)}${Endpoint.path(request.provider)}/${request.modelId}:streamGenerateContent?alt=sse")
        .apply { Auth.headers(request.provider).forEach { (k, v) -> addHeader(k, v) } }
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
                        // Gemini 3 强制校验：**每个 step 的首个** functionCall part 必须带签名，漏了即 400
                        // （并行时签名只属首个 FC，故占位值也只补首个——不越界伪造后续 FC 的签名）。
                        // 真签名缺失时顶占位值：宁可损失推理连续性，不可让请求直接失败。
                        val needsFallback = Gemini3Pattern.containsMatchIn(request.modelId) &&
                            message.toolCalls.first().thoughtSignature == null
                        put("parts", buildJsonArray {
                            // 模型同轮说过的正文按原序回填在 FC 之前（原先被静默丢弃 = 丢信息）
                            message.texts.forEach { add(buildJsonObject { put("text", it) }) }
                            message.toolCalls.forEachIndexed { index, tc ->
                                add(buildJsonObject {
                                    put("functionCall", buildJsonObject {
                                        put("name", tc.name)
                                        put("args", tc.arguments)
                                    })
                                    // Gemini 3 强制：签名须原样回到**它当初所在的那个 part**（并行时只有第一个带）
                                    when {
                                        tc.thoughtSignature != null -> put("thoughtSignature", tc.thoughtSignature)
                                        needsFallback && index == 0 -> put("thoughtSignature", SkipSignatureValidator)
                                    }
                                })
                            }
                        })
                    })
                    message.role == "tool" -> add(buildJsonObject {
                        // **role 必须是 "user"**：Gemini 只认
                        // SYSTEM/USER/MODEL 等，写 "function" 直接 400 —
                        // 「Role 'function' is not supported. Please use a valid role: SYSTEM, ..., USER, MODEL, USER.」
                        put("role", "user")
                        put("parts", buildJsonArray {
                            add(buildJsonObject {
                                put("functionResponse", buildJsonObject {
                                    // **name 必须是函数名**（真机实证：空名即
                                    // `function_response.name: Name cannot be empty.` 400）。
                                    // 不能拿 toolCallId 充数——那是 call_43493 这类调用 id，不是函数名。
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

    /**
     * `candidates[0].content.parts[].functionCall` 完整到达（无 id，用 name 作关联键）。
     *
     * **thoughtSignature 同步收下**：签名与 `functionCall` 同级挂在 part 上，Gemini 3 对**当前 turn 内**
     * 每个 functionCall 强制校验，漏传即 400（`... is missing a thought_signature`）。并行调用时**只有第一个** FC part
     * 带签名，其余为 null；顺序多步则每步各带一个。
     *
     * 官方另提示流式下签名可能落在**空 text 部件**里（与 FC 不同部件）。故两遍扫描：
     * ① 先摘出「无 FC 部件」捎带的孤儿签名；② 再建 FC 槽位（部件内联签名直接归属）。
     * 孤儿签名只在本 chunk **没有任何内联签名**时才回填给首个缺签名的调用——否则并行场景会把本该只属于
     * 第一个 FC 的签名错配给第二个（官方明确「后续并行 FC 不带签名」）。
     */
    override fun accumulateToolCalls(payload: String, acc: MutableMap<Int, ToolCallAcc>) {
        val obj = runCatching { streamJson.parseToJsonElement(payload) }.getOrNull()?.jsonObjectOrNull ?: return
        val parts = obj["candidates"]?.jsonArrayOrNull?.firstOrNull()?.jsonObjectOrNull
            ?.get("content")?.jsonObjectOrNull?.get("parts")?.jsonArrayOrNull ?: return
        // ① 孤儿签名：出现在不含 functionCall 的部件上（官方：流式下可能在空 text 部件里）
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
                    !thoughtText.isNullOrEmpty() -> {
                        // TODO(debug) 复现取证（结案后删）：Gemini 思考增量原文——用户报「展开后文本末尾
                        // 凭空多两行空白」且 OpenAI 正常 ⇒ 首要嫌疑是 Gemini 把换行/空 part 也当 thought 发。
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
