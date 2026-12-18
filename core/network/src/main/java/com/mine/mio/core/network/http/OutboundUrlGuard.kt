package com.mine.mio.core.network.http

import okhttp3.HttpUrl
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress

// 共享出站下载 URL SSRF 防护：拦截回环/私网/链路本地/IMDS/CGNAT/ULA/IPv4-mapped IPv6，
// 放行 198.18.0.0/15（Clash/Mihomo/Surge TUN Fake-IP），并支持用户显式配置的本地服务同源豁免（IMDS/链路本地永久拦截）。
internal object OutboundUrlGuard {

    private val metadataHostNames = setOf(
        "metadata.google.internal",
        "metadata.goog",
        "instance-data",
    )

    private val localHostNames = setOf(
        "localhost",
        "localhost.localdomain",
    )

    fun isSameOrigin(url: HttpUrl, allowedOrigin: HttpUrl?): Boolean {
        if (allowedOrigin == null) return false
        return url.scheme == allowedOrigin.scheme &&
            normalizeHost(url.host) == normalizeHost(allowedOrigin.host) &&
            url.port == allowedOrigin.port
    }

    // 返回 null 表示通过；返回非空中文说明表示被 SSRF 守卫拦截。
    fun checkUrl(
        url: HttpUrl,
        allowedOrigin: HttpUrl? = null,
        resolver: (String) -> Array<InetAddress> = InetAddress::getAllByName,
    ): String? {
        if (url.scheme != "http" && url.scheme != "https") {
            return "SSRF 防护拦截：仅允许 http/https 协议（${url.scheme}）"
        }
        val rawHost = normalizeHost(url.host)
        if (rawHost.isEmpty()) return "SSRF 防护拦截：URL 缺少合法主机名"

        if (rawHost in metadataHostNames) {
            return "SSRF 防护拦截：禁止访问云元数据域名「$rawHost」"
        }

        val exemptLocal = isSameOrigin(url, allowedOrigin)
        if (!exemptLocal && (rawHost in localHostNames || rawHost.endsWith(".localhost") || rawHost.endsWith(".local"))) {
            return "SSRF 防护拦截：禁止访问本地或保留域名「$rawHost」"
        }

        val resolved = try {
            resolver(rawHost)
        } catch (_: Throwable) {
            if (looksLikeIpLiteral(rawHost)) {
                return "SSRF 防护拦截：无法解析 IP 地址「$rawHost」"
            }
            return null
        }

        for (addr in resolved) {
            if (isAlwaysBlockedIp(addr)) {
                return "SSRF 防护拦截：禁止访问链路本地/云元数据/未指定地址（$rawHost → ${addr.hostAddress}）"
            }
            if (!exemptLocal && isPrivateOrLoopbackIp(addr)) {
                return "SSRF 防护拦截：禁止访问内网/回环地址（$rawHost → ${addr.hostAddress}）"
            }
        }
        return null
    }

    // 永久禁止地址（即使同源豁免也一律拦截）：0/8、169.254/16（链路本地/IMDS）、组播、240/4、::、fe80::/10、ff00::/8 及 IPv4-mapped IPv6。
    internal fun isAlwaysBlockedIp(addr: InetAddress): Boolean {
        if (addr.isAnyLocalAddress || addr.isLinkLocalAddress || addr.isMulticastAddress) {
            return true
        }
        val bytes = addr.address
        if (addr is Inet4Address && bytes.size == 4) {
            val b0 = bytes[0].toInt() and 0xFF
            val b1 = bytes[1].toInt() and 0xFF
            if (b0 == 0 || (b0 == 169 && b1 == 254) || b0 >= 240) return true
        } else if (addr is Inet6Address && bytes.size == 16) {
            val b0 = bytes[0].toInt() and 0xFF
            val b1 = bytes[1].toInt() and 0xFF
            if (b0 == 0xFE && (b1 and 0xC0) == 0x80) return true
            unwrapIpv4Mapped(bytes)?.let { return isAlwaysBlockedIp(it) }
        }
        return false
    }

    // 回环与私网地址（127/8、10/8、172.16/12、192.168/16、CGNAT 100.64/10、::1、ULA fc00::/7 及 IPv4-mapped IPv6）；
    // 明确保留 198.18.0.0/15（避免误杀 Clash/Mihomo/Surge TUN Fake-IP 代理用户）。
    internal fun isPrivateOrLoopbackIp(addr: InetAddress): Boolean {
        if (addr.isLoopbackAddress || addr.isSiteLocalAddress) {
            return true
        }
        val bytes = addr.address
        if (addr is Inet4Address && bytes.size == 4) {
            val b0 = bytes[0].toInt() and 0xFF
            val b1 = bytes[1].toInt() and 0xFF
            if (b0 == 127) return true
            if (b0 == 10) return true
            if (b0 == 172 && b1 in 16..31) return true
            if (b0 == 192 && b1 == 168) return true
            if (b0 == 100 && b1 in 64..127) return true
        } else if (addr is Inet6Address && bytes.size == 16) {
            val b0 = bytes[0].toInt() and 0xFF
            if ((b0 and 0xFE) == 0xFC) return true
            unwrapIpv4Mapped(bytes)?.let { return isPrivateOrLoopbackIp(it) }
        }
        return false
    }

    private fun unwrapIpv4Mapped(bytes: ByteArray): InetAddress? {
        val isMappedV4 = (0..9).all { bytes[it] == 0.toByte() } &&
            bytes[10] == 0xFF.toByte() && bytes[11] == 0xFF.toByte()
        return if (isMappedV4) InetAddress.getByAddress(bytes.copyOfRange(12, 16)) else null
    }

    private fun normalizeHost(host: String): String =
        host.trim().lowercase().trim('[', ']').trimEnd('.')

    private fun looksLikeIpLiteral(host: String): Boolean =
        host.all { it.isDigit() || it == '.' } || host.contains(':')
}
