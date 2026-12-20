package com.mine.mio.core.tools.local.webgrab

import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URI

// WebGrab SSRF 防护：DNS 实解拦截回环/私网/链路本地/云元数据/CGNAT/ULA 地址，防止模型或 302 重定向探测内网服务。
object WebGrabSsrfGuard {
    private val metadataHosts = setOf(
        "metadata.google.internal",
        "metadata.goog",
        "instance-data",
    )

    private val localHosts = setOf(
        "localhost",
        "localhost.localdomain",
    )

    internal fun isMetadataHost(host: String): Boolean = host in metadataHosts

    internal fun isLocalHostName(host: String): Boolean =
        host in localHosts || host.endsWith(".localhost") || host.endsWith(".local")

    // 返回 null 表示通过；返回非空中文错误说明表示被 SSRF 守卫拒绝（解析失败默认 fail-closed）。
    fun checkUrl(rawUrl: String): String? = checkUrl(rawUrl, InetAddress::getAllByName)

    // 纯词法 + 字面量 IP 校验（零 DNS 阻塞，可在 Android 主线程 shouldOverrideUrlLoading 中安全调用）。
    // 域名解析与 DNS 重绑定仍由后台 I/O 线程的 checkUrl / shouldInterceptRequest 兜底拦截。
    fun checkUrlLexical(rawUrl: String): String? {
        val parsed = parseAndValidateLexical(rawUrl)
        return when (parsed) {
            is LexicalCheck.Blocked -> parsed.reason
            is LexicalCheck.Ok -> null
        }
    }

    internal fun checkUrl(rawUrl: String, resolver: (String) -> Array<InetAddress>): String? {
        val host = when (val lexical = parseAndValidateLexical(rawUrl)) {
            is LexicalCheck.Blocked -> return lexical.reason
            is LexicalCheck.Ok -> lexical.host
        }
        val addrs = try {
            resolver(host)
        } catch (e: Throwable) {
            return "SSRF 防护拦截：域名解析失败，已默认拒绝（$host：${e.message ?: e.javaClass.simpleName}）"
        }
        if (addrs.isEmpty()) {
            return "SSRF 防护拦截：域名「$host」未解析出有效地址"
        }
        for (addr in addrs) {
            if (isBlockedAddress(addr)) {
                return "SSRF 防护拦截：禁止抓取内网/回环/元数据地址（$host → ${addr.hostAddress}）"
            }
        }
        return null
    }

    private sealed interface LexicalCheck {
        data class Ok(val host: String) : LexicalCheck
        data class Blocked(val reason: String) : LexicalCheck
    }

    private fun parseAndValidateLexical(rawUrl: String): LexicalCheck {
        val uri = try {
            URI(rawUrl)
        } catch (_: Throwable) {
            return LexicalCheck.Blocked("非法 URL：$rawUrl")
        }
        val scheme = uri.scheme?.lowercase().orEmpty()
        if (scheme != "http" && scheme != "https") {
            return LexicalCheck.Blocked("仅允许 http/https 协议，已拒绝：$scheme")
        }
        if (!uri.rawUserInfo.isNullOrEmpty()) {
            return LexicalCheck.Blocked("SSRF 防护拦截：禁止 URL 携带 userinfo 凭据")
        }
        val host = uri.host?.trim()?.lowercase()?.trim('[', ']')?.trimEnd('.').orEmpty()
        if (host.isEmpty()) return LexicalCheck.Blocked("URL 缺少合法主机名：$rawUrl")
        if (host.contains('%')) {
            return LexicalCheck.Blocked("SSRF 防护拦截：禁止包含 IPv6 区域标识（%）：$host")
        }
        if (isMetadataHost(host) || isLocalHostName(host)) {
            return LexicalCheck.Blocked("SSRF 防护拦截：禁止抓取本地或保留域名「$host」")
        }
        val literalIp = parseNumericIpLiteral(host)
        if (literalIp != null && isBlockedAddress(literalIp)) {
            return LexicalCheck.Blocked("SSRF 防护拦截：禁止抓取内网/回环/元数据地址（$host → ${literalIp.hostAddress}）")
        }
        return LexicalCheck.Ok(host)
    }

    private fun parseNumericIpLiteral(host: String): InetAddress? {
        // 纯十进制或 0x 十六进制整数 IPv4 形式（如 2130706433 / 0x7f000001）
        if (host.startsWith("0x") && host.length > 2 && host.substring(2).all { it in '0'..'9' || it in 'a'..'f' }) {
            val v = host.substring(2).toLongOrNull(16) ?: return null
            if (v in 0L..0xFFFF_FFFFL) return ipv4FromUInt(v)
        }
        if (host.all { it in '0'..'9' }) {
            val v = host.toLongOrNull(10) ?: return null
            if (v in 0L..0xFFFF_FFFFL) return ipv4FromUInt(v)
        }
        parseDottedIpv4(host)?.let { return InetAddress.getByAddress(it) }
        if (host.contains(':')) {
            parseIpv6Bytes(host)?.let { return InetAddress.getByAddress(it) }
        }
        return null
    }

    private fun ipv4FromUInt(v: Long): InetAddress = InetAddress.getByAddress(
        byteArrayOf(
            ((v ushr 24) and 0xFF).toByte(),
            ((v ushr 16) and 0xFF).toByte(),
            ((v ushr 8) and 0xFF).toByte(),
            (v and 0xFF).toByte(),
        ),
    )

    private fun parseDottedIpv4(s: String): ByteArray? {
        val parts = s.split('.')
        if (parts.size != 4) return null
        val out = ByteArray(4)
        for (i in 0 until 4) {
            val p = parts[i]
            if (p.isEmpty() || p.length > 4) return null
            val v = when {
                p.startsWith("0x") -> p.substring(2).toIntOrNull(16)
                p.length > 1 && p[0] == '0' && p.all { it in '0'..'7' } -> p.toIntOrNull(8)
                p.all { it in '0'..'9' } -> p.toIntOrNull(10)
                else -> null
            } ?: return null
            if (v !in 0..255) return null
            out[i] = v.toByte()
        }
        return out
    }

    private fun parseIpv6Bytes(raw: String): ByteArray? {
        val halves = raw.split("::")
        if (halves.size > 2) return null
        fun parseGroups(segment: String): List<Int>? {
            if (segment.isEmpty()) return emptyList()
            val tokens = segment.split(':')
            val groups = ArrayList<Int>(tokens.size + 1)
            for ((idx, tok) in tokens.withIndex()) {
                if (tok.contains('.')) {
                    if (idx != tokens.lastIndex) return null
                    val v4 = parseDottedIpv4(tok) ?: return null
                    groups.add(((v4[0].toInt() and 0xFF) shl 8) or (v4[1].toInt() and 0xFF))
                    groups.add(((v4[2].toInt() and 0xFF) shl 8) or (v4[3].toInt() and 0xFF))
                } else {
                    if (tok.isEmpty() || tok.length > 4 || !tok.all { it in '0'..'9' || it in 'a'..'f' }) return null
                    groups.add(tok.toInt(16))
                }
            }
            return groups
        }
        val left = parseGroups(halves[0]) ?: return null
        val groups: List<Int> = if (halves.size == 1) {
            if (left.size != 8) return null
            left
        } else {
            val right = parseGroups(halves[1]) ?: return null
            val missing = 8 - left.size - right.size
            if (missing < 1) return null
            left + List(missing) { 0 } + right
        }
        val bytes = ByteArray(16)
        for (i in 0 until 8) {
            bytes[i * 2] = ((groups[i] ushr 8) and 0xFF).toByte()
            bytes[i * 2 + 1] = (groups[i] and 0xFF).toByte()
        }
        return bytes
    }

    // 永久禁止地址（即使同源 OAuth 也一律拦截）：0.0.0.0/8、169.254.0.0/16（IMDS/链路本地）、组播、240.0.0.0/4、::、fe80::/10、ff00::/8、本地 NAT64 64:ff9b:1::/48 及内嵌 IPv4。
    internal fun isAlwaysBlockedAddress(addr: InetAddress): Boolean {
        if (addr.isAnyLocalAddress || addr.isLinkLocalAddress || addr.isMulticastAddress) {
            return true
        }
        val bytes = addr.address
        if (addr is Inet4Address && bytes.size == 4) {
            val b0 = bytes[0].toInt() and 0xFF
            val b1 = bytes[1].toInt() and 0xFF
            return b0 == 0 || (b0 == 169 && b1 == 254) || b0 >= 224
        }
        if (addr is Inet6Address && bytes.size == 16) {
            val b0 = bytes[0].toInt() and 0xFF
            val b1 = bytes[1].toInt() and 0xFF
            if ((b0 == 0xFE && (b1 and 0xC0) == 0x80) || b0 == 0xFF) return true
            if (isNat64LocalUsePrefix(bytes)) return true
            val embeddedV4 = extractEmbeddedIpv4(bytes)
            if (embeddedV4 != null) return isAlwaysBlockedAddress(embeddedV4)
        }
        return false
    }

    // 完整 SSRF 拦截（保留 198.18.0.0/15 TUN Fake-IP）：叠加回环、RFC1918 私网、CGNAT 100.64/10、ULA fc00::/7、本地 NAT64 64:ff9b:1::/48 与 IPv4-mapped/compatible IPv6。
    internal fun isBlockedAddress(addr: InetAddress): Boolean {
        if (isAlwaysBlockedAddress(addr)) return true
        if (addr.isLoopbackAddress || addr.isSiteLocalAddress) return true
        val bytes = addr.address
        if (addr is Inet4Address && bytes.size == 4) {
            val b0 = bytes[0].toInt() and 0xFF
            val b1 = bytes[1].toInt() and 0xFF
            // 显式放行 198.18.0.0/15，避免误杀 Clash/Mihomo/Surge TUN Fake-IP 代理用户
            if (b0 == 198 && (b1 == 18 || b1 == 19)) return false
            return b0 == 127 || b0 == 10 ||
                (b0 == 172 && b1 in 16..31) ||
                (b0 == 192 && b1 == 168) ||
                (b0 == 100 && b1 in 64..127)
        }
        if (addr is Inet6Address && bytes.size == 16) {
            val b0 = bytes[0].toInt() and 0xFF
            val b1 = bytes[1].toInt() and 0xFF
            if ((b0 and 0xFE) == 0xFC) return true
            if (b0 == 0xFE && (b1 and 0xC0) == 0xC0) return true
            val embeddedV4 = extractEmbeddedIpv4(bytes)
            if (embeddedV4 != null) return isBlockedAddress(embeddedV4)
        }
        return false
    }

    // RFC 8215 reserves the entire 64:ff9b:1::/48 prefix for local-use IPv4/IPv6 translation (including non-/96 RFC 6052 layouts).
    private fun isNat64LocalUsePrefix(bytes: ByteArray): Boolean =
        bytes[0] == 0x00.toByte() && bytes[1] == 0x64.toByte() &&
            bytes[2] == 0xFF.toByte() && bytes[3] == 0x9B.toByte() &&
            bytes[4] == 0x00.toByte() && bytes[5] == 0x01.toByte()

    private fun extractEmbeddedIpv4(bytes: ByteArray): InetAddress? {
        val isMappedV4 = (0..9).all { bytes[it] == 0.toByte() } &&
            bytes[10] == 0xFF.toByte() && bytes[11] == 0xFF.toByte()
        val isCompatV4 = (0..11).all { bytes[it] == 0.toByte() } &&
            !(bytes[12] == 0.toByte() && bytes[13] == 0.toByte() && bytes[14] == 0.toByte() &&
                (bytes[15] == 0.toByte() || bytes[15] == 1.toByte()))
        val isNat64WellKnown = bytes[0] == 0x00.toByte() && bytes[1] == 0x64.toByte() &&
            bytes[2] == 0xFF.toByte() && bytes[3] == 0x9B.toByte() &&
            (4..11).all { bytes[it] == 0.toByte() }
        if (isMappedV4 || isCompatV4 || isNat64WellKnown) {
            return InetAddress.getByAddress(bytes.copyOfRange(12, 16))
        }
        // RFC 3056 6to4 prefix: 2002::/16 (embedded IPv4 occupies bytes 2..5)
        if (bytes[0] == 0x20.toByte() && bytes[1] == 0x02.toByte()) {
            return InetAddress.getByAddress(bytes.copyOfRange(2, 6))
        }
        return null
    }
}

// 地址规范化：只放行 http/https，其余协议一律拒绝（进 WebView 前的唯一地址闸门）。
object WebGrabUrl {

    // 规范化：无协议补 https://；已有非 http 协议 / 空白 → null（调用方转可读错误）。
    fun normalize(raw: String): String? {
        val t = raw.trim()
        if (t.isEmpty()) return null
        val withScheme = when {
            t.startsWith("http://", true) || t.startsWith("https://", true) -> t
            t.contains("://") -> return null
            // 形如 `javascript:…` / `data:…`：冒号前缀但不是 http(s)
            t.substringBefore('/').contains(':') -> return null
            else -> "https://$t"
        }
        val scheme = withScheme.substringBefore("://").lowercase()
        val rest = withScheme.substringAfter("://")
        if (rest.isBlank()) return null
        // 协议统一小写，不让大小写变成两条缓存键
        return "$scheme://$rest"
    }
}

// evaluateJavascript 回执的 JSON 字符串字面量解包：把 `\n`/`\u4e2d` 还原成真实字符。
object WebGrabJsUnescape {

    // 解包：非字符串字面量原样返回（null / 数字 / 异常回执都能安全通过）。
    fun decode(json: String): String {
        if (json.length < 2 || json[0] != '"') return json
        val sb = StringBuilder(json.length)
        var i = 1
        val end = json.length - 1
        while (i < end) {
            val c = json[i]
            if (c == '\\' && i + 1 < end) {
                when (val e = json[i + 1]) {
                    'n' -> sb.append('\n')
                    'r' -> sb.append('\r')
                    't' -> sb.append('\t')
                    'b' -> sb.append('\b')
                    'f' -> sb.append('\u000C')
                    'u' -> {
                        val hex = if (i + 5 < end) json.substring(i + 2, i + 6) else null
                        val code = hex?.toIntOrNull(16)
                        if (code != null) {
                            sb.append(code.toChar())
                            i += 4
                        } else {
                            sb.append("\\u")
                        }
                    }
                    '"' -> sb.append('"')
                    '\\' -> sb.append('\\')
                    '/' -> sb.append('/')
                    else -> sb.append(e)
                }
                i += 2
            } else {
                sb.append(c)
                i++
            }
        }
        return sb.toString()
    }
}

// 请求头与站点拒绝状态的纯逻辑：真实 UA（只剥 `; wv`）+ Referer/Accept-Language + 拒绝态识别。
object WebGrabHeaders {

    // 默认接受语言（中文站点 + 英文兜底）。
    const val ACCEPT_LANGUAGE = "zh-CN,zh;q=0.9,en;q=0.8"

    // 剥掉系统真实 UA 里的 `; wv` WebView 标记；版本号保留真实值（伪造会与 client hints 矛盾）。
    fun normalizeUserAgent(defaultUa: String): String {
        val ua = defaultUa.trim()
        if (ua.isEmpty()) return ua
        return ua.replace("; wv)", ")").replace("; wv ", " ").trim()
    }

    // 站点根（scheme://host[:port]/），用于预热与 Referer；解析不出返回 null。
    fun originOf(url: String): String? {
        val scheme = when {
            url.startsWith("https://", true) -> "https"
            url.startsWith("http://", true) -> "http"
            else -> return null
        }
        val rest = url.substringAfter("://")
        val hostPort = rest.substringBefore('/').substringBefore('?').substringBefore('#')
        if (hostPort.isBlank()) return null
        return "$scheme://$hostPort/"
    }

    // 目标页请求头：带 Referer（站点根）与 Accept-Language。
    fun headersFor(targetUrl: String): Map<String, String> {
        val headers = linkedMapOf("Accept-Language" to ACCEPT_LANGUAGE)
        originOf(targetUrl)?.let { headers["Referer"] = it }
        return headers
    }

    // 预热用头：只带语言，不带 Referer（模拟地址栏首次进入）。
    fun warmUpHeaders(): Map<String, String> = linkedMapOf("Accept-Language" to ACCEPT_LANGUAGE)

    // 是否属于「站点拒绝」而非正常页面：429/403/503 拿到的都是错误页。
    fun isRejected(status: Int): Boolean = status == 429 || status == 403 || status == 503

    // 是否值得「预热后重试」：只对拒绝态重试，404/500 重试无意义。
    fun shouldWarmUpRetry(status: Int): Boolean = isRejected(status)

    // 拒绝态的可读说明（给模型看，能转述成「不是正文」）。
    fun rejectionHint(status: Int): String = when (status) {
        429 -> "HTTP 429 请求过多：站点限流拦截了这次访问"
        403 -> "HTTP 403 拒绝访问：站点的反爬策略拦住了这次访问"
        503 -> "HTTP 503 服务不可用：站点前置防护（盾墙/人机校验）拦住了这次访问"
        else -> "HTTP $status：站点没有返回正常页面"
    }
}

// 反爬重试决策：被拒（429/403/503）时先访一次站点根拿 cookie 再取目标页；只重试一次、只对拒绝态重试。
class WebGrabRetryPolicy(private val url: String) {

    var mainFrameStatus: Int = 0
        private set

    var warmingUp: Boolean = false
        private set

    var warmUpRetried: Boolean = false
        private set

    fun onMainFrameStatus(status: Int) {
        mainFrameStatus = status
    }

    fun decide(): Action = when {
        mainFrameStatus == 0 || !WebGrabHeaders.isRejected(mainFrameStatus) -> Action.Proceed
        warmUpRetried || !WebGrabHeaders.shouldWarmUpRetry(mainFrameStatus) ->
            Action.Fail(WebGrabHeaders.rejectionHint(mainFrameStatus))
        else -> {
            val origin = WebGrabHeaders.originOf(url)
            if (origin == null) {
                Action.Fail(WebGrabHeaders.rejectionHint(mainFrameStatus))
            } else {
                warmUpRetried = true
                warmingUp = true
                mainFrameStatus = 0
                Action.WarmUpRetry(origin)
            }
        }
    }

    fun onWarmUpFinished() {
        warmingUp = false
        mainFrameStatus = 0
    }

    sealed interface Action {
        data object Proceed : Action
        data class WarmUpRetry(val origin: String) : Action
        data class Fail(val message: String) : Action
    }
}
