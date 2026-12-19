package com.mine.mio.core.plugin

import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URI

// 插件网络出站安全守卫：DNS 实解拦截回环/私网/链路本地/云元数据 SSRF，并强制执行 `http:<domain>` / `ws:<domain>` 细粒度域名白名单。
object PluginNetworkGuard {
    // 返回值语义：null = 授予通配公网权限（如裸 `http`）；非空 Set = 仅允许清单内域名；空 Set = 无权限。
    fun allowedDomainsFor(permissions: Collection<String>, baseKey: String): Set<String>? {
        val cleanBase = baseKey.trim().lowercase()
        val scoped = linkedSetOf<String>()
        for (raw in permissions) {
            val p = raw.trim().lowercase()
            if (p == cleanBase) return null
            if (p.startsWith("$cleanBase:")) {
                val dom = p.substringAfter(':').trim().trimStart('.').trimEnd('.')
                if (dom.isNotEmpty()) scoped += dom
            }
        }
        return scoped
    }

    fun validateTarget(
        uri: URI,
        allowedSchemes: Set<String>,
        allowedDomains: Set<String>? = null,
    ) {
        val scheme = uri.scheme?.lowercase().orEmpty()
        if (scheme !in allowedSchemes) {
            throw PluginException("桥只允许 ${allowedSchemes.joinToString("/")}，拒绝：${scheme.ifEmpty { "无协议" }}")
        }
        val rawHost = normalizeHost(uri.host)
        if (rawHost.isEmpty()) throw PluginException("URL 缺少合法主机名：$uri")

        val explicitlyAllowed = checkDomainAllowlist(rawHost, allowedDomains)
        if (rawHost in metadataHostNames) {
            throw PluginException("SSRF 防护拦截：禁止访问云元数据域名「$rawHost」")
        }
        val explicitLocal = explicitlyAllowed && isExplicitLocalAllow(rawHost, allowedDomains.orEmpty())
        if (!explicitLocal && isLocalHostName(rawHost)) {
            throw PluginException("SSRF 防护拦截：禁止访问本地/保留域名「$rawHost」")
        }
        val resolved = try {
            InetAddress.getAllByName(rawHost)
        } catch (_: Throwable) {
            // 仅字面量 IP 解析失败时拒绝；普通外网域名在离线单测中允许交给注入的 mock PluginHttpClient 处理
            if (looksLikeIpLiteral(rawHost)) {
                throw PluginException("无法解析 IP 地址：$rawHost")
            }
            return
        }
        validateResolvedAddresses(rawHost, resolved.asList(), allowedDomains)
    }

    // 供 OkHttp 自定义 Dns 拦截 DNS 重绑定（TOCTOU）复用，保持与 validateTarget 100% 同源语义。
    fun validateResolvedAddresses(
        hostname: String,
        addresses: List<InetAddress>,
        allowedDomains: Set<String>? = null,
    ) {
        val rawHost = normalizeHost(hostname)
        if (rawHost.isEmpty()) throw PluginException("域名为空")
        val explicitlyAllowed = checkDomainAllowlist(rawHost, allowedDomains)
        if (rawHost in metadataHostNames) {
            throw PluginException("SSRF 防护拦截：禁止访问云元数据域名「$rawHost」")
        }
        val explicitLocal = explicitlyAllowed && isExplicitLocalAllow(rawHost, allowedDomains.orEmpty())
        if (!explicitLocal && isLocalHostName(rawHost)) {
            throw PluginException("SSRF 防护拦截：禁止访问本地/保留域名「$rawHost」")
        }
        if (addresses.isEmpty()) {
            throw PluginException("SSRF 防护拦截：目标「$rawHost」未解析出有效地址")
        }
        for (addr in addresses) {
            if (isAlwaysBlockedIp(addr)) {
                throw PluginException("SSRF 防护拦截：目标「$rawHost」解析至链路本地/云元数据/未指定地址 ${addr.hostAddress}")
            }
            if (!explicitLocal && isPrivateOrLoopbackIp(addr)) {
                throw PluginException("SSRF 防护拦截：目标「$rawHost」解析至内网/回环地址 ${addr.hostAddress}（如需连接本机服务，请显式声明精确主机白名单）")
            }
        }
    }

    private fun checkDomainAllowlist(rawHost: String, allowedDomains: Set<String>?): Boolean {
        if (allowedDomains == null) return false
        if (allowedDomains.isEmpty()) {
            throw PluginException("插件未声明对应网络权限")
        }
        val matched = allowedDomains.any { dom ->
            rawHost == dom || rawHost.endsWith(".$dom")
        }
        if (!matched) {
            throw PluginException("域名「$rawHost」不在插件声明的白名单（${allowedDomains.joinToString(", ")}）内，已拦截")
        }
        return true
    }

    private fun normalizeHost(host: String?): String =
        host?.trim()?.lowercase()?.trim('[', ']')?.trimEnd('.').orEmpty()

    internal fun isMetadataHostName(host: String): Boolean = host in metadataHostNames

    internal fun isLocalHostName(host: String): Boolean =
        host in localHostNames || host.endsWith(".localhost") || host.endsWith(".local")

    private val metadataHostNames = setOf(
        "metadata.google.internal",
        "metadata.goog",
        "instance-data",
    )

    private val localHostNames = setOf(
        "localhost",
        "localhost.localdomain",
    )

    private fun isExplicitLocalAllow(host: String, allowedDomains: Set<String>): Boolean =
        allowedDomains.any { dom -> dom == host }

    private fun looksLikeIpLiteral(host: String): Boolean =
        host.all { it.isDigit() || it == '.' } || host.contains(':')

    // 永久禁止地址（即使显式声明主机白名单也一律拦截）：0/8、169.254/16（链路本地/IMDS）、组播、240/4、::、fe80::/10、ff00::/8、本地 NAT64 64:ff9b:1::/48 及内嵌 IPv4。
    internal fun isAlwaysBlockedIp(addr: InetAddress): Boolean {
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
            if (embeddedV4 != null) return isAlwaysBlockedIp(embeddedV4)
        }
        return false
    }

    // 回环与私网地址（127/8、10/8、172.16/12、192.168/16、CGNAT 100.64/10、::1、ULA fc00::/7、本地 NAT64 64:ff9b:1::/48）；
    // 不拦截 198.18.0.0/15（避免误杀 Clash/Mihomo/Surge TUN Fake-IP 代理用户）。
    internal fun isPrivateOrLoopbackIp(addr: InetAddress): Boolean {
        if (addr.isLoopbackAddress || addr.isSiteLocalAddress) {
            return true
        }
        val bytes = addr.address
        if (addr is Inet4Address && bytes.size == 4) {
            val b0 = bytes[0].toInt() and 0xFF
            val b1 = bytes[1].toInt() and 0xFF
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
            if (isNat64LocalUsePrefix(bytes)) return true
            val embeddedV4 = extractEmbeddedIpv4(bytes)
            if (embeddedV4 != null) return isPrivateOrLoopbackIp(embeddedV4)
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
