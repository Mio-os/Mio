package com.mine.minechat.core.network.vercel

import com.mine.minechat.core.domain.tool.VercelGatewayResult
import com.mine.minechat.core.domain.tool.VercelGatewayResult.Failure
import com.mine.minechat.core.network.debug.PrivateErrorBody
import com.mine.minechat.core.network.util.jsonObjectOrNull
import com.mine.minechat.core.network.util.jsonPrimitiveOrNull
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

internal enum class DeepSeekGatewayTool(val nameOnGateway: String, val input: String, val instruction: String) {
    SEARCH("deepseek_search", "query", "Search using the provided query. Summarize the findings and include genuine source URLs from the search results."),
    FETCH("deepseek_fetch", "url", "Read the provided URL and summarize the relevant page content. Preserve the source URL."),
    ;

    val toolType: String get() = "vercel:$nameOnGateway"
}

internal fun gatewayRequest(key: String, tool: DeepSeekGatewayTool, value: String): Request {
    val payload = buildJsonObject {
        put("model", "alibaba/qwen3.7-flash")
        put("reasoning", buildJsonObject { put("effort", "none") })
        put("messages", buildJsonArray {
            add(buildJsonObject {
                put("role", "user")
                put("content", "${tool.instruction}\n${tool.input}: $value")
            })
        })
        put("tools", buildJsonArray {
            add(buildJsonObject {
                put("type", tool.toolType)
                put("config", buildJsonObject {
                    put(tool.input, value)
                    if (tool == DeepSeekGatewayTool.SEARCH) put("count", 5)
                })
            })
        })
        put("tool_choice", "required")
        put("max_tokens", 2048)
    }
    return Request.Builder()
        .url("https://ai-gateway.vercel.sh/v1/chat/completions")
        .header("Authorization", "Bearer $key")
        .tag(PrivateErrorBody::class.java, PrivateErrorBody)
        .post(payload.toString().toRequestBody("application/json".toMediaType()))
        .build()
}

internal fun parseGatewayResponse(payload: String, tool: DeepSeekGatewayTool): VercelGatewayResult {
    val root = try {
        Json.parseToJsonElement(payload).jsonObjectOrNull
    } catch (_: SerializationException) {
        null
    } ?: return Failure.INVALID_RESPONSE
    if (root["error"] != null) return Failure.UPSTREAM
    val choice = (root["choices"] as? JsonArray)?.firstOrNull()?.jsonObjectOrNull
    val message = choice?.obj("message") ?: return Failure.INVALID_RESPONSE
    val calls = message.obj("provider_metadata")?.obj("gateway")?.get("gatewayToolCalls")
    val counts = calls?.jsonObjectOrNull
    // The request declares a single server tool, so an aggregate count also identifies that tool.
    val count = calls?.jsonPrimitiveOrNull?.intOrNull
        ?: counts?.get(tool.nameOnGateway)?.jsonPrimitiveOrNull?.intOrNull
        ?: counts?.get(tool.toolType)?.jsonPrimitiveOrNull?.intOrNull
    if (count == null || count <= 0) return Failure.UNCONFIRMED_EXECUTION

    val text = message["content"]?.jsonPrimitiveOrNull?.takeIf { it.isString }?.contentOrNull?.trim().orEmpty()
    if (text.isEmpty()) return Failure.INVALID_RESPONSE
    return VercelGatewayResult.Success(text, sourceUrls(message))
}

internal fun gatewayHttpFailure(status: Int): Failure = when (status) {
    401 -> Failure.AUTHENTICATION
    403 -> Failure.ACCESS
    402 -> Failure.BUDGET
    429 -> Failure.RATE_LIMIT
    else -> Failure.UPSTREAM
}

private fun sourceUrls(message: JsonObject): List<String> = (message["annotations"] as? JsonArray).orEmpty()
    .mapNotNull { annotation ->
        val value = annotation.jsonObjectOrNull ?: return@mapNotNull null
        if (value["type"]?.jsonPrimitiveOrNull?.contentOrNull != "url_citation") return@mapNotNull null
        value.obj("url_citation")?.get("url")?.jsonPrimitiveOrNull?.contentOrNull
            ?.toHttpUrlOrNull()?.takeIf { it.username.isEmpty() && it.password.isEmpty() }?.toString()
    }.distinct()

private fun JsonObject.obj(key: String): JsonObject? = get(key)?.jsonObjectOrNull
