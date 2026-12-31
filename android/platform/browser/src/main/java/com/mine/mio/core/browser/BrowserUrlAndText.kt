package com.mine.mio.core.browser

import com.mine.mio.core.tools.local.webgrab.WebGrabUrl
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.net.URI
import java.net.URLEncoder
import java.util.concurrent.atomic.AtomicReference
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

const val DEFAULT_BROWSER_ID = "default"
const val BROWSER_WAIT_MIN_MS = 50L
const val BROWSER_WAIT_MAX_MS = 15_000L
const val BROWSER_WAIT_DEFAULT_MS_DELAY = 1_000L
const val BROWSER_WAIT_DEFAULT_CONDITION_MS = 5_000L

val VALID_BROWSER_WAIT_CONDITIONS = setOf(
    "text_appear",
    "text_disappear",
    "selector_appear",
    "selector_disappear",
    "url_contains",
    "ms",
)

const val DESKTOP_CHROME_UA =
    "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

fun browserUrl(raw: String): String? = WebGrabUrl.normalize(raw)?.takeIf { isWebAddress(it) }

/**
 * 解析新建标签页 / 启动会话的可选 URL：
 * - `null`、空串、纯空白或大小写不敏感的 `about:blank` 一律视为空白标签页（返回 `""`）；
 * - 其余非空输入必须通过 `browserUrl` 校验为合法 `http(s)://` 网址，否则返回 `null`（拒收 `javascript:`/`file:` 等危险协议）。
 */
fun resolveNewTabUrl(rawUrl: String?): String? {
    val trimmed = rawUrl?.trim().orEmpty()
    if (trimmed.isEmpty() || trimmed.equals("about:blank", ignoreCase = true)) return ""
    return browserUrl(trimmed)
}

/**
 * 严格解析 `browser_wait` 的 `timeout_ms`（全端统一 50..15000ms）：
 * - `condition == "ms"`：省略或 `null` 默认 1000ms；显式 `0`/负数/`< 50`/`> 15000`/64 位溢出/非整数一律报错；
 * - 条件等待（`text_appear`/`url_contains` 等）：省略、`null` 或显式 `0` 默认 5000ms；负数/`1..49`/`> 15000`/非整数一律报错。
 */
fun parseStrictBrowserWaitTimeoutMs(condition: String, raw: JsonElement?): Result<Long> {
    val defaultMs = if (condition == "ms") BROWSER_WAIT_DEFAULT_MS_DELAY else BROWSER_WAIT_DEFAULT_CONDITION_MS
    if (raw == null || raw is JsonNull) return Result.success(defaultMs)
    val prim = raw as? JsonPrimitive
        ?: return Result.failure(IllegalArgumentException("timeout_ms 必须是 50..15000 范围内的整数毫秒（当前值：$raw）。"))
    if (prim.isString) {
        return Result.failure(IllegalArgumentException("timeout_ms 必须是 50..15000 范围内的整数毫秒（当前值：${prim.content}）。"))
    }
    val rawContent = prim.content.trim()
    if (rawContent == "true" || rawContent == "false") {
        return Result.failure(IllegalArgumentException("timeout_ms 必须是 50..15000 范围内的整数毫秒（当前值：$rawContent）。"))
    }
    val bigInt = rawContent.toBigIntegerOrNull()
        ?: return Result.failure(IllegalArgumentException("timeout_ms 必须是 50..15000 范围内的整数毫秒（当前值：$rawContent）。"))
    if (condition != "ms" && bigInt == BigInteger.ZERO) {
        return Result.success(BROWSER_WAIT_DEFAULT_CONDITION_MS)
    }
    val minBi = BigInteger.valueOf(BROWSER_WAIT_MIN_MS)
    val maxBi = BigInteger.valueOf(BROWSER_WAIT_MAX_MS)
    if (bigInt < minBi || bigInt > maxBi) {
        return Result.failure(
            IllegalArgumentException(
                "timeout_ms 超出合法范围 50..15000（当前值：${bigInt}ms），请传入 50 到 15000 之间的整数毫秒。",
            ),
        )
    }
    return Result.success(bigInt.toLong())
}

fun isWebAddress(raw: String): Boolean {
    val uri = runCatching { URI(raw) }.getOrNull() ?: return false
    return uri.scheme?.lowercase() in setOf("http", "https") &&
        !uri.host.isNullOrBlank() &&
        uri.userInfo == null
}

fun samePageUrl(a: String?, b: String?): Boolean {
    if (a == null || b == null) return false
    if (a == b) return true
    return normalizeComparableUrl(a) == normalizeComparableUrl(b)
}

private fun normalizeComparableUrl(raw: String): String {
    val schemeEnd = raw.indexOf("://")
    if (schemeEnd < 0) return raw
    val rest = raw.substring(schemeEnd + 3)
    val slash = rest.indexOf('/')
    val q = rest.indexOf('?')
    val h = rest.indexOf('#')
    if (slash < 0 && q < 0 && h < 0) return "$raw/"
    return raw
}

fun resolveAddressInput(raw: String): String? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return null
    val lower = trimmed.lowercase()
    if (lower.startsWith("http://") || lower.startsWith("https://")) return trimmed
    val noSpace = !trimmed.any(Char::isWhitespace)
    val looksLikeHost = noSpace && (
        trimmed.contains('.') ||
            lower == "localhost" ||
            lower.startsWith("localhost:") ||
            lower.startsWith("localhost/")
        ) && !lower.contains("://")
    if (looksLikeHost) {
        val scheme = if (
            lower.startsWith("localhost") ||
            lower.startsWith("127.") ||
            lower.startsWith("192.168.") ||
            lower.startsWith("10.")
        ) {
            "http://"
        } else {
            "https://"
        }
        return scheme + trimmed
    }
    val encoded = URLEncoder.encode(trimmed, "UTF-8")
    return "https://www.google.com/search?q=$encoded"
}

fun stripWebViewUa(ua: String): String =
    ua.replace("; wv)", ")").replace("; wv;", ";").replace("Version/4.0 ", "")

fun normalizeThousandCoord(value: Int): Float = value.coerceIn(0, 1000) / 1000f

fun jsStringLiteral(value: String): String = buildString(value.length + 2) {
    append('"')
    for (ch in value) {
        when (ch) {
            '\\' -> append("\\\\")
            '"' -> append("\\\"")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            '\u2028' -> append("\\u2028")
            '\u2029' -> append("\\u2029")
            else -> append(ch)
        }
    }
    append('"')
}

fun browserErrorPayload(status: String): JsonObject = buildJsonObject {
    put("status", status)
    put("browser_id", DEFAULT_BROWSER_ID)
}

fun JsonObject.string(key: String): String? =
    (get(key) as? JsonPrimitive)?.contentOrNull

fun JsonObject.boolean(key: String): Boolean? =
    (get(key) as? JsonPrimitive)?.booleanOrNull

fun JsonObject.intValue(key: String): Int? =
    (get(key) as? JsonPrimitive)?.intOrNull

private val WHOLE_PAGE_SELECTORS = setOf("null", "none", "undefined", "*", "body", "html", "document")

fun sanitizeReadSelector(raw: String?): String? {
    val trimmed = raw?.trim().orEmpty()
    if (trimmed.isEmpty()) return null
    return if (trimmed.lowercase() in WHOLE_PAGE_SELECTORS) null else trimmed
}

fun observeContentCommand(arguments: JsonObject) = buildJsonObject {
    put("op", "observe")
    (arguments["text_offset"] as? JsonPrimitive)?.intOrNull?.let { put("textOffset", it.coerceAtLeast(0)) }
    putJsonObject("content") {
        for (key in listOf("table_index", "row_offset", "column_offset", "cell_offset", "json_offset")) {
            (arguments[key] as? JsonPrimitive)?.intOrNull?.let { put(key, it.coerceAtLeast(0)) }
        }
    }
}

/**
 * 浏览器隔离世界注入脚本包（Android WebView classpath 单源）。
 */
object BrowserScriptBundle {
    private val coreCache = AtomicReference<String?>(null)

    fun loadCoreScript(): String {
        coreCache.get()?.let { return it }
        val combined = listOf("browser/browser-frames.js", "browser/browser-content.js", "browser/browser-use.js")
            .joinToString("\n") { readResource(it) }
        coreCache.set(combined)
        return combined
    }

    private fun readResource(path: String): String {
        val stream = BrowserScriptBundle::class.java.classLoader?.getResourceAsStream(path)
            ?: error("classpath 缺少浏览器脚本资源：$path")
        return stream.use { input ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(8192)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                out.write(buf, 0, n)
            }
            out.toString("UTF-8")
        }
    }
}
