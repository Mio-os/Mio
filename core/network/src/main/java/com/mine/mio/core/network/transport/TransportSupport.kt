package com.mine.mio.core.network.transport

import com.mine.mio.core.model.AuthStyle
import com.mine.mio.core.model.DialectProfile
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.ProviderType
import com.mine.mio.core.model.requestBaseUrl
import com.mine.mio.core.model.requestEndpoint
import com.mine.mio.core.model.requestPath
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// 传输层三件套唯一收口：鉴权头（Auth）、端点解析（Endpoint）、非 2xx 中文错误映射（HttpFailure）。

internal object Auth {

    // Anthropic API 版本号：唯一权威，不要在能力里写字面量
    const val ANTHROPIC_VERSION = "2023-06-01"

    // 按已解析 DialectProfile 返回鉴权头（1:1 对齐 Rust headers_for_profile）；密钥一律 trim
    fun headersForProfile(provider: Provider, profile: DialectProfile): Map<String, String> {
        val key = provider.apiKey.trim()
        val version = profile.anthropicVersion?.trim()?.takeIf { it.isNotEmpty() }
        return buildMap {
            when (profile.authStyle) {
                AuthStyle.Bearer -> put("Authorization", "Bearer $key")
                AuthStyle.XApiKey -> put("x-api-key", key)
                AuthStyle.GoogApiKey -> put("x-goog-api-key", key)
            }
            if (version != null || provider.type == ProviderType.Claude) {
                put("anthropic-version", version ?: ANTHROPIC_VERSION)
            }
        }
    }

    // 按协议默认方言返回鉴权头（OpenAI 系 Bearer / Anthropic x-api-key / Google x-goog-api-key）；密钥一律 trim
    fun headers(provider: Provider): Map<String, String> =
        headersForProfile(provider, DialectProfile.defaultFor(provider.type))
}

internal object Endpoint {

    // 基址：配置优先、类型默认兜底，去尾斜杠（防拼出 // 被 404）
    fun baseUrl(provider: Provider): String = provider.requestBaseUrl()

    // 端点路径：配置优先、类型默认兜底，规范前导斜杠（空路径返回空串）
    fun path(provider: Provider): String = provider.requestPath()

    // 常用组合：{baseUrl}{path}
    fun url(provider: Provider): String = provider.requestEndpoint()
}

internal object HttpFailure {

    private const val MAX_DETAIL_CHARS = 240
    private val lenientJson = Json { ignoreUnknownKeys = true }

    // 状态码 → 用户可读文案；未知码回退「请求失败（码）」
    fun message(code: Int): String = when (code) {
        400 -> "请求被拒绝（400）：请求参数不符合服务端要求"
        401 -> "认证失败（401）：API 密钥无效或已过期，请检查提供商设置"
        403 -> "无访问权限（403）：密钥被拒绝或无权访问该模型"
        404 -> "接口不存在（404）：请检查基础地址与模型 ID"
        429 -> "触发限流（429）：请求过频或余额不足，请稍后重试"
        in 500..599 -> "服务端错误（$code）：服务暂时不可用，请稍后重试"
        else -> "请求失败（$code）"
    }

    // 统一格式化非 2xx HTTP 错误（与 Rust `mio_llm::format_http_error` 1:1 对齐，绝不裸露原始 JSON 或 HTML）
    fun format(code: Int, body: String?): String {
        val base = message(code)
        val detail = extractErrorDetail(body)
        return if (detail != null) "$base：$detail" else base
    }

    // 从上游非 2xx 响应体提纯人类可读单行错误摘要（≤ 240 字符，超长带 `…`）；
    // HTML/XML 页面、缺少可读字符串字段的 JSON 对象/数组、以及截断 JSON 一律返回 null。
    fun extractErrorDetail(body: String?): String? {
        val trimmed = body?.trim().orEmpty()
        if (trimmed.isEmpty() || looksLikeMarkup(trimmed)) return null
        if (trimmed == "null" || trimmed == "true" || trimmed == "false" || JSON_NUMBER_RE.matches(trimmed)) {
            return null
        }

        if (trimmed.startsWith('{') || trimmed.startsWith('[') || trimmed.startsWith('"')) {
            val parsed = runCatching { lenientJson.parseToJsonElement(trimmed) }.getOrNull()
            if (parsed != null) {
                return when (parsed) {
                    is JsonObject -> extractFromJsonObject(parsed)
                    is JsonArray -> extractFromJsonArray(parsed)
                    is JsonPrimitive -> {
                        if (!parsed.isString) return null
                        val s = parsed.content.trim()
                        if (s.isEmpty() || looksLikeMarkup(s) || looksLikeTruncatedJson(s)) null
                        else sanitizeSingleLine(s)
                    }
                }
            }
            if (looksLikeTruncatedJson(trimmed)) return null
        }

        return sanitizeSingleLine(trimmed)
    }

    private fun extractFromJsonObject(obj: JsonObject): String? {
        val nestedErr = obj["error"] as? JsonObject
        val firstDetail = (obj["detail"] as? JsonArray)?.firstOrNull() as? JsonObject
        val candidates = listOf(
            nestedErr?.strField("message"),
            nestedErr?.strField("detail"),
            nestedErr?.strField("msg"),
            nestedErr?.strField("error_description"),
            obj.strField("message"),
            obj.strField("detail"),
            firstDetail?.strField("msg"),
            obj.strField("error_description"),
            obj.strField("error_msg"),
            obj.strField("msg"),
            obj.strField("error"),
        )
        for (raw in candidates) {
            if (raw != null && !looksLikeMarkup(raw) && !looksLikeTruncatedJson(raw)) {
                sanitizeSingleLine(raw)?.let { return it }
            }
        }
        return null
    }

    private fun extractFromJsonArray(arr: JsonArray): String? {
        val first = arr.firstOrNull() as? JsonObject ?: return null
        return extractFromJsonObject(first)
    }

    private fun JsonObject.strField(key: String): String? {
        val prim = this[key] as? JsonPrimitive ?: return null
        if (!prim.isString) return null
        return prim.content.trim().takeIf { it.isNotEmpty() }
    }

    private fun looksLikeMarkup(trimmed: String): Boolean {
        if (!trimmed.startsWith('<')) return false
        val lower = trimmed.take(32).lowercase()
        if (lower.startsWith("<?xml")) return true
        if (lower.startsWith("<!doctype")) {
            val rest = lower.removePrefix("<!doctype")
            if (rest.isNotEmpty() && rest[0].isWhitespace() && rest.trimStart().startsWith("html")) {
                return true
            }
        }
        return MARKUP_TAGS.any { tag ->
            if (!lower.startsWith(tag)) return@any false
            val rest = lower.removePrefix(tag)
            rest.isEmpty() || rest[0] == '>' || rest[0] == '/' || rest[0].isWhitespace()
        }
    }

    private fun looksLikeTruncatedJson(trimmed: String): Boolean {
        if (trimmed.startsWith('{')) {
            val inner = trimmed.drop(1).trimStart()
            return inner.isEmpty() || inner.startsWith('"') || inner.startsWith('}')
        }
        if (trimmed.startsWith('[')) {
            val inner = trimmed.drop(1).trimStart()
            if (inner.startsWith('{')) {
                val objInner = inner.drop(1).trimStart()
                return objInner.isEmpty() || objInner.startsWith('"') || objInner.startsWith('}')
            }
            return inner.isEmpty() || inner.startsWith(']')
        }
        return false
    }

    private fun sanitizeSingleLine(text: String): String? {
        val single = text.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .joinToString(" ")
        if (single.isEmpty()) return null
        return if (single.length <= MAX_DETAIL_CHARS) single else "${single.take(MAX_DETAIL_CHARS)}…"
    }

    private val MARKUP_TAGS = listOf("<html", "<head", "<body", "<div", "<p", "<h1", "<title")
    private val JSON_NUMBER_RE = Regex("^-?\\d+(?:\\.\\d+)?(?:[eE][+-]?\\d+)?$")
}
