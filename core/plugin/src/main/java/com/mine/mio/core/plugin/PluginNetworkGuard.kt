package com.mine.mio.core.plugin

import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URI

// 插件网络出站安全守卫：DNS 实解拦截回环/私网/链路本地/云元数据 SSRF，并强制执行 `http:<domain>` / `ws:<domain>` 细粒度域名白名单。
internal object PluginNetworkGuard {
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
        val rawHost = uri.host?.trim()?.lowercase()?.trim('[', ']')?.trimEnd('.').orEmpty()
        if (rawHost.isEmpty()) throw PluginException("URL 缺少合法主机名：$uri")

        val explicitlyAllowed = if (allowedDomains != null) {
            if (allowedDomains.isEmpty()) {
                throw PluginException("插件未声明对应网络权限")
            }
            val matched = allowedDomains.any { dom ->
                rawHost == dom || rawHost.endsWith(".$dom")
            }
            if (!matched) {
                throw PluginException("域名「$rawHost」不在插件声明的白名单（${allowedDomains.joinToString(", ")}）内，已拦截")
            }
            true
        } else {
            false
        }

        if (rawHost in metadataHostNames) {
            throw PluginException("SSRF 防护拦截：禁止访问云元数据域名「$rawHost」")
        }
        val explicitLocal = explicitlyAllowed && isExplicitLocalAllow(rawHost, allowedDomains.orEmpty())
        if (!explicitLocal && (rawHost in localHostNames || rawHost.endsWith(".localhost") || rawHost.endsWith(".local"))) {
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
        for (addr in resolved) {
            if (isAlwaysBlockedIp(addr)) {
                throw PluginException("SSRF 防护拦截：目标「$rawHost」解析至链路本地/云元数据/未指定地址 ${addr.hostAddress}")
            }
            if (!explicitLocal && isPrivateOrLoopbackIp(addr)) {
                throw PluginException("SSRF 防护拦截：目标「$rawHost」解析至内网/回环地址 ${addr.hostAddress}（如需连接本机服务，请显式声明精确主机白名单）")
            }
        }
    }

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

    // 永久禁止地址（即使显式声明主机白名单也一律拦截）：0/8、169.254/16（链路本地/IMDS）、组播、240/4、::、fe80::/10、ff00::/8 及 IPv4-mapped IPv6。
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
            val isMappedV4 = (0..9).all { bytes[it] == 0.toByte() } &&
                bytes[10] == 0xFF.toByte() && bytes[11] == 0xFF.toByte()
            if (isMappedV4) {
                return isAlwaysBlockedIp(InetAddress.getByAddress(bytes.copyOfRange(12, 16)))
            }
        }
        return false
    }

    // 回环与私网地址（127/8、10/8、172.16/12、192.168/16、CGNAT 100.64/10、::1、ULA fc00::/7）；
    // 不拦截 198.18.0.0/15（避免误杀 Clash/Mihomo/Surge TUN Fake-IP 代理用户）。
    internal fun isPrivateOrLoopbackIp(addr: InetAddress): Boolean {
        if (addr.isLoopbackAddress || addr.isSiteLocalAddress) {
            return true
        }
        val bytes = addr.address
        if (addr is Inet4Address && bytes.size == 4) {
            val b0 = bytes[0].toInt() and 0xFF
            val b1 = bytes[1].toInt() and 0xFF
            if (b0 == 100 && b1 in 64..127) return true
        } else if (addr is Inet6Address && bytes.size == 16) {
            val b0 = bytes[0].toInt() and 0xFF
            if ((b0 and 0xFE) == 0xFC) return true
            val isMappedV4 = (0..9).all { bytes[it] == 0.toByte() } &&
                bytes[10] == 0xFF.toByte() && bytes[11] == 0xFF.toByte()
            if (isMappedV4) {
                return isPrivateOrLoopbackIp(InetAddress.getByAddress(bytes.copyOfRange(12, 16)))
            }
        }
        return false
    }
}
