package com.mine.mio.core.websandbox

import android.net.Uri
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import androidx.webkit.WebResourceErrorCompat
import androidx.webkit.WebViewClientCompat
import com.mine.mio.core.model.log.MineLog
import java.io.ByteArrayInputStream

// 外网请求策略：默认 AllowAllExternal 开放公网标准 http/https 子资源渲染（Three.js / ECharts / 外链媒体等），
// 同时在入口硬拦截回环、链路本地/云元数据 IMDS 与 RFC1918/CGNAT/ULA 内网主机（保留 198.18.0.0/15 TUN Fake-IP）；
// 安全隔离由独立 MioSandbox Profile、禁本地文件访问、无通用原生桥与主帧手势外链确认承担。
// 如需严格限制（如插件独立页或声明了 CSP 白名单的 MCP Apps），使用 Offline 或 AllowHttpsHosts。
sealed interface SandboxNetworkPolicy {
    data object Offline : SandboxNetworkPolicy
    data object AllowAllExternal : SandboxNetworkPolicy
    data class AllowHttpsHosts(val hosts: Set<String>) : SandboxNetworkPolicy

    fun allowsExternal(scheme: String?, host: String?): Boolean = when (this) {
        Offline -> false
        AllowAllExternal -> !host.isNullOrBlank() &&
            (scheme.equals("https", ignoreCase = true) || scheme.equals("http", ignoreCase = true)) &&
            !isBlockedSandboxExternalHost(host)
        is AllowHttpsHosts -> {
            val target = normalizeSandboxHost(host)
            scheme.equals("https", ignoreCase = true) &&
                target.isNotEmpty() &&
                !isBlockedSandboxExternalHost(target) &&
                hosts.any { normalizeSandboxHost(it) == target }
        }
    }
}

// 通用沙箱 WebViewClient：虚拟域拦截 + 外网策略门控 + 同源导航放行 + 主帧手势外链外抛 + 崩溃回调。
class SandboxWebViewClient(
    private val virtualHosts: Set<String>,
    private val interceptRequest: (WebResourceRequest) -> WebResourceResponse? = { null },
    private val networkPolicy: SandboxNetworkPolicy = SandboxNetworkPolicy.AllowAllExternal,
    private val openExternal: (Uri) -> Unit = {},
    private val pageFinished: (String) -> Unit = {},
    private val pageError: (String) -> Unit = {},
    private val processGone: (WebView) -> Boolean = { true },
    private val logTag: String = "SandboxClient",
) : WebViewClientCompat() {

    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
        // Chromium 回调栈内抛异常会直接击穿进程，兜底拦截降级为空响应（Fail-Closed，绝不放行原始网络）。
        return runCatching {
            val url = request.url
            evaluateIntercept(url?.scheme, url?.host) { interceptRequest(request) }
        }.onFailure {
            MineLog.w(logTag, "沙箱请求拦截异常（降级空响应）：${it.message}")
        }.getOrElse {
            emptySandboxResponse()
        }
    }

    internal fun evaluateIntercept(
        scheme: String?,
        host: String?,
        customResponse: () -> WebResourceResponse?,
    ): WebResourceResponse? = runCatching {
        customResponse()?.let { return@runCatching it }
        val normalizedScheme = scheme?.lowercase()
        if (normalizedScheme == "http" || normalizedScheme == "https") {
            return@runCatching if (networkPolicy.allowsExternal(normalizedScheme, host)) null else emptySandboxResponse()
        }
        null
    }.onFailure {
        MineLog.w(logTag, "沙箱请求拦截异常（降级空响应）：${it.message}")
    }.getOrElse {
        emptySandboxResponse()
    }

    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
        val url = request.url
        return evaluateNavigationOverride(
            scheme = url?.scheme,
            host = url?.host,
            rawUrl = url?.toString().orEmpty(),
            isForMainFrame = request.isForMainFrame,
            hasGesture = request.hasGesture(),
            onOpenExternal = { url?.let(openExternal) },
        )
    }

    internal fun evaluateNavigationOverride(
        scheme: String?,
        host: String?,
        rawUrl: String,
        isForMainFrame: Boolean,
        hasGesture: Boolean,
        onOpenExternal: () -> Unit,
    ): Boolean {
        val normalizedScheme = scheme?.lowercase()
        if (normalizedScheme == "https" && !host.isNullOrBlank() &&
            virtualHosts.any { it.equals(host, ignoreCase = true) }
        ) {
            return false
        }
        if (normalizedScheme == "about") {
            return !(rawUrl.equals("about:blank", ignoreCase = true) ||
                rawUrl.equals("about:srcdoc", ignoreCase = true))
        }
        if (normalizedScheme == "data" || normalizedScheme == "javascript" ||
            normalizedScheme == "file" || normalizedScheme == "content"
        ) {
            return true
        }
        if (normalizedScheme == "http" || normalizedScheme == "https") {
            if (isForMainFrame && hasGesture) {
                onOpenExternal()
            }
        }
        return true
    }

    override fun onPageFinished(view: WebView, url: String) = pageFinished(url)

    override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceErrorCompat) {
        if (request.isForMainFrame) pageError(error.description.toString().ifBlank { "load-error" })
    }

    override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean =
        processGone(view)
}

fun memoryHtmlResponse(source: String?): WebResourceResponse =
    WebResourceResponse("text/html", "utf-8", ByteArrayInputStream((source ?: "").toByteArray()))

fun emptySandboxResponse(): WebResourceResponse =
    WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))

// 修正 MIME 并补 CORS 头（3 参构造避免 6 参构造状态码异常；跨虚拟域字体/模块资产必需）。
fun withMimeAndCors(mime: String, response: WebResourceResponse?): WebResourceResponse? {
    if (response == null) return null
    return WebResourceResponse(mime, response.encoding, response.data).apply {
        responseHeaders = mapOf("Access-Control-Allow-Origin" to "*")
    }
}

private val SANDBOX_METADATA_HOSTS = setOf(
    "metadata.google.internal",
    "metadata.goog",
    "instance-data",
)

private val SANDBOX_LOCAL_HOSTS = setOf(
    "localhost",
    "localhost.localdomain",
    "ip6-localhost",
    "ip6-loopback",
)

private fun normalizeSandboxHost(rawHost: String?): String =
    rawHost?.trim()?.lowercase()?.trim('[', ']')?.trimEnd('.').orEmpty()

// 拦截回环、链路本地/云元数据 IMDS 与私网 RFC1918/CGNAT/ULA 地址；保留 198.18.0.0/15 TUN Fake-IP 与公网地址。
internal fun isBlockedSandboxExternalHost(rawHost: String?): Boolean {
    val host = normalizeSandboxHost(rawHost)
    if (host.isEmpty() || host.contains("..") || host.any(Char::isWhitespace)) return true
    if (host in SANDBOX_METADATA_HOSTS ||
        host in SANDBOX_LOCAL_HOSTS ||
        host.endsWith(".localhost") ||
        host.endsWith(".local")
    ) {
        return true
    }
    if (host.contains(':')) {
        val bare = host.substringBefore('%')
        val bytes = parseIpv6LiteralBytes(bare) ?: return true
        return isBlockedIpv6Bytes(bytes)
    }
    val v4 = parseIpv4LiteralBytes(host)
    if (v4 != null) {
        return v4.isEmpty() || isBlockedIpv4Bytes(v4)
    }
    return false
}

// 返回 null 表示非 IPv4 字面量（普通域名）；返回空数组表示畸形数字 IP（Fail-Closed）；否则返回 4 字节 IPv4。
private fun parseIpv4LiteralBytes(host: String): ByteArray? {
    val parts = host.split('.')
    if (parts.isEmpty() || parts.size > 4) return null
    val values = LongArray(parts.size)
    for (i in parts.indices) {
        val parsed = parseIpv4Component(parts[i]) ?: return null
        values[i] = parsed
    }
    if (values.any { it < 0L }) return ByteArray(0)
    val packed: Long = when (values.size) {
        1 -> {
            if (values[0] > 0xFFFFFFFFL) return ByteArray(0)
            values[0]
        }
        2 -> {
            if (values[0] > 0xFFL || values[1] > 0xFFFFFFL) return ByteArray(0)
            (values[0] shl 24) or values[1]
        }
        3 -> {
            if (values[0] > 0xFFL || values[1] > 0xFFL || values[2] > 0xFFFFL) return ByteArray(0)
            (values[0] shl 24) or (values[1] shl 16) or values[2]
        }
        else -> {
            if (values.any { it > 0xFFL }) return ByteArray(0)
            (values[0] shl 24) or (values[1] shl 16) or (values[2] shl 8) or values[3]
        }
    }
    return byteArrayOf(
        ((packed ushr 24) and 0xFFL).toByte(),
        ((packed ushr 16) and 0xFFL).toByte(),
        ((packed ushr 8) and 0xFFL).toByte(),
        (packed and 0xFFL).toByte(),
    )
}

private fun parseIpv4Component(part: String): Long? {
    if (part.isEmpty()) return null
    return when {
        part.startsWith("0x") -> {
            val hex = part.substring(2)
            if (hex.isEmpty() || hex.any { it !in '0'..'9' && it !in 'a'..'f' }) return null
            if (hex.length > 8) -1L else hex.toLongOrNull(16) ?: -1L
        }
        part.length > 1 && part[0] == '0' && part.all { it in '0'..'9' } -> {
            if (part.any { it !in '0'..'7' }) -1L else part.toLongOrNull(8) ?: -1L
        }
        part.all { it in '0'..'9' } -> {
            if (part.length > 10) -1L else part.toLongOrNull(10) ?: -1L
        }
        else -> null
    }
}

private fun isBlockedIpv4Bytes(bytes: ByteArray): Boolean {
    if (bytes.size != 4) return true
    val b0 = bytes[0].toInt() and 0xFF
    val b1 = bytes[1].toInt() and 0xFF
    return when {
        b0 == 0 -> true // 0.0.0.0/8
        b0 == 10 -> true // 10.0.0.0/8 RFC1918
        b0 == 100 && b1 in 64..127 -> true // 100.64.0.0/10 CGNAT
        b0 == 127 -> true // 127.0.0.0/8 loopback
        b0 == 169 && b1 == 254 -> true // 169.254.0.0/16 link-local / IMDS
        b0 == 172 && b1 in 16..31 -> true // 172.16.0.0/12 RFC1918
        b0 == 192 && b1 == 168 -> true // 192.168.0.0/16 RFC1918
        b0 >= 224 -> true // multicast 224/4 + reserved/broadcast 240/4
        else -> false // preserves public IPv4 & 198.18.0.0/15 TUN Fake-IP
    }
}

private fun parseIpv6LiteralBytes(bare: String): ByteArray? {
    if (bare.isEmpty() || bare.any { it !in '0'..'9' && it !in 'a'..'f' && it != ':' && it != '.' }) return null
    val expanded = if (bare.contains('.')) {
        val lastColon = bare.lastIndexOf(':')
        if (lastColon < 0) return null
        val v4 = parseStrictDecimalIpv4(bare.substring(lastColon + 1)) ?: return null
        val hi = ((v4[0].toInt() and 0xFF) shl 8) or (v4[1].toInt() and 0xFF)
        val lo = ((v4[2].toInt() and 0xFF) shl 8) or (v4[3].toInt() and 0xFF)
        "${bare.substring(0, lastColon + 1)}${hi.toString(16)}:${lo.toString(16)}"
    } else {
        bare
    }
    val doubleColonIdx = expanded.indexOf("::")
    val groups: List<Int> = if (doubleColonIdx >= 0) {
        if (expanded.indexOf("::", doubleColonIdx + 2) >= 0) return null
        val leftPart = expanded.substring(0, doubleColonIdx)
        val rightPart = expanded.substring(doubleColonIdx + 2)
        val left = if (leftPart.isEmpty()) emptyList() else parseHexGroups(leftPart) ?: return null
        val right = if (rightPart.isEmpty()) emptyList() else parseHexGroups(rightPart) ?: return null
        val missing = 8 - left.size - right.size
        if (missing < 1) return null
        left + List(missing) { 0 } + right
    } else {
        val all = parseHexGroups(expanded) ?: return null
        if (all.size != 8) return null
        all
    }
    val out = ByteArray(16)
    for (i in 0 until 8) {
        out[i * 2] = ((groups[i] ushr 8) and 0xFF).toByte()
        out[i * 2 + 1] = (groups[i] and 0xFF).toByte()
    }
    return out
}

private fun parseStrictDecimalIpv4(raw: String): ByteArray? {
    val parts = raw.split('.')
    if (parts.size != 4) return null
    val out = ByteArray(4)
    for (i in 0 until 4) {
        val p = parts[i]
        if (p.isEmpty() || p.length > 3 || p.any { it !in '0'..'9' }) return null
        val v = p.toIntOrNull() ?: return null
        if (v !in 0..255) return null
        out[i] = v.toByte()
    }
    return out
}

private fun parseHexGroups(part: String): List<Int>? {
    val tokens = part.split(':')
    val out = ArrayList<Int>(tokens.size)
    for (token in tokens) {
        if (token.isEmpty() || token.length > 4 || token.any { it !in '0'..'9' && it !in 'a'..'f' }) return null
        val v = token.toIntOrNull(16) ?: return null
        out.add(v)
    }
    return out
}

private fun isBlockedIpv6Bytes(bytes: ByteArray): Boolean {
    if (bytes.size != 16) return true
    val allZero = bytes.all { it == 0.toByte() }
    if (allZero) return true // ::
    val isLoopback = (0..14).all { bytes[it] == 0.toByte() } && bytes[15] == 1.toByte()
    if (isLoopback) return true // ::1
    val b0 = bytes[0].toInt() and 0xFF
    val b1 = bytes[1].toInt() and 0xFF
    if (b0 == 0xFE && (b1 and 0xC0) == 0x80) return true // fe80::/10 link-local
    if (b0 == 0xFE && (b1 and 0xC0) == 0xC0) return true // fec0::/10 site-local
    if ((b0 and 0xFE) == 0xFC) return true // fc00::/7 ULA
    if (b0 == 0xFF) return true // ff00::/8 multicast
    val isMappedV4 = (0..9).all { bytes[it] == 0.toByte() } &&
        bytes[10] == 0xFF.toByte() && bytes[11] == 0xFF.toByte()
    if (isMappedV4) return isBlockedIpv4Bytes(bytes.copyOfRange(12, 16))
    val isCompatV4 = (0..11).all { bytes[it] == 0.toByte() }
    if (isCompatV4) return isBlockedIpv4Bytes(bytes.copyOfRange(12, 16))
    val b2 = bytes[2].toInt() and 0xFF
    val b3 = bytes[3].toInt() and 0xFF
    val b4 = bytes[4].toInt() and 0xFF
    val b5 = bytes[5].toInt() and 0xFF
    // RFC 6052 well-known NAT64 prefix 64:ff9b::/96 -> inspect embedded IPv4
    val isNat64WellKnown = b0 == 0x00 && b1 == 0x64 && b2 == 0xFF && b3 == 0x9B &&
        (4..11).all { bytes[it] == 0.toByte() }
    if (isNat64WellKnown) return isBlockedIpv4Bytes(bytes.copyOfRange(12, 16))
    // RFC 8215 local-use NAT64 prefix 64:ff9b:1::/48 -> private/local translation, always block
    if (b0 == 0x00 && b1 == 0x64 && b2 == 0xFF && b3 == 0x9B && b4 == 0x00 && b5 == 0x01) {
        return true
    }
    // RFC 3056 6to4 prefix 2002::/16 -> inspect embedded IPv4 in bytes[2..5]
    if (b0 == 0x20 && b1 == 0x02) {
        return isBlockedIpv4Bytes(bytes.copyOfRange(2, 6))
    }
    return false
}
