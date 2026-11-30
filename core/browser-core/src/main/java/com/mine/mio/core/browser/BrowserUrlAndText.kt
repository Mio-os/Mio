package com.mine.mio.core.browser

import com.mine.mio.core.tools.local.webgrab.WebGrabUrl
import java.io.ByteArrayOutputStream
import java.net.URI
import java.net.URLEncoder
import java.util.concurrent.atomic.AtomicReference
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

const val DEFAULT_BROWSER_ID = "default"

const val DESKTOP_CHROME_UA =
    "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

fun browserUrl(raw: String): String? = WebGrabUrl.normalize(raw)?.takeIf { isWebAddress(it) }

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

/**
 * 浏览器隔离世界注入脚本包（classpath 单源，Android WebView 与 Desktop/Linux CDP 共用）。
 */
object BrowserScriptBundle {
    private val coreCache = AtomicReference<String?>(null)

    private const val CDP_SHIM_JS = """
(function() {
  if (!globalThis.mineBrowser && typeof globalThis.__mioCdpSend === 'function') {
    var bridge = {
      onmessage: null,
      postMessage: function(data) { globalThis.__mioCdpSend(String(data)); }
    };
    globalThis.mineBrowser = bridge;
    globalThis.__mioCdpRecv = function(data) {
      if (typeof bridge.onmessage === 'function') bridge.onmessage({ data: data });
    };
  }
})();
"""

    fun loadCoreScript(): String {
        coreCache.get()?.let { return it }
        val combined = listOf("browser/browser-frames.js", "browser/browser-content.js", "browser/browser-use.js")
            .joinToString("\n") { readResource(it) }
        coreCache.set(combined)
        return combined
    }

    fun loadCdpScript(): String = CDP_SHIM_JS + "\n" + loadCoreScript()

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
